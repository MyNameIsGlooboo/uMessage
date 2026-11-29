package com.glooboo.umessage.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.glooboo.umessage.R
import com.glooboo.umessage.backup.DriveHandoff
import com.glooboo.umessage.backup.SafeOutput
import com.glooboo.umessage.activities.SettingsActivity
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagBackupKind
import com.glooboo.umessage.diag.DiagBackupStage
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.SlowOp
import com.glooboo.umessage.export.ExportScope
import com.glooboo.umessage.extensions.getConversationIds
import com.glooboo.umessage.extensions.getNameFromAddress
import com.glooboo.umessage.helpers.BackupCrypto
import com.glooboo.umessage.helpers.BackupJob
import com.glooboo.umessage.helpers.BackupJob.Kind
import com.glooboo.umessage.helpers.BackupSummaryText
import com.glooboo.umessage.helpers.ExportFormat
import com.glooboo.umessage.helpers.MessagesImporter
import com.glooboo.umessage.helpers.MessagesReader
import com.glooboo.umessage.models.ExportSummary
import com.glooboo.umessage.models.ImportSummary
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Runs a backup or restore as a foreground service, so it keeps going when the user leaves the app, with its
 * progress in a notification that also has a Stop button. The result is published through [BackupJob] for the
 * dialog and posted as a notification, so it is seen even when the dialog was closed.
 */
class BackupService : Service() {

    /** The run the timeout belongs to; set by the worker and cleared when it ends. */
    @Volatile private var runningKind: Kind? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            logCancel()
            BackupJob.requestCancel()
            if (!BackupJob.isRunning) stopSelf(startId)
            return START_NOT_STICKY
        }
        val uri = intent?.data
        val kind = when (intent?.action) {
            ACTION_IMPORT -> Kind.IMPORT
            ACTION_EXPORT -> Kind.EXPORT
            else -> null
        }
        // Started with startForegroundService: go to the foreground first, whatever happens next (also for an
        // intent that is not understood, which would otherwise end in ForegroundServiceDidNotStartInTimeException).
        createChannel()
        enterForeground(kind ?: Kind.EXPORT)
        if (uri == null || kind == null) {
            if (!BackupJob.isRunning) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        // Taken before anything else can return, so a password never outlives its run.
        val password = BackupJob.takePassword()
        if (!BackupJob.start(this, kind)) {
            // The running job keeps the service. The file the picker just made for this request would stay at 0 bytes.
            if (kind == Kind.EXPORT) deleteQuietly(uri)
            return START_NOT_STICKY
        }
        val sms = intent.getBooleanExtra(EXTRA_SMS, true)
        val mms = intent.getBooleanExtra(EXTRA_MMS, true)
        val export = ExportRequest(
            format = ExportFormat.values().firstOrNull { it.name == intent.getStringExtra(EXTRA_FORMAT) }
                ?: ExportFormat.JSON,
            threadIds = intent.getLongArrayExtra(EXTRA_THREADS)?.toList(),
            skipHidden = intent.getBooleanExtra(EXTRA_SKIP_HIDDEN, false),
            withPassword = intent.getBooleanExtra(EXTRA_PROTECTED, false),
            driveFile = intent.getStringExtra(EXTRA_DRIVE_FILE)?.let { driveFileNamed(it) },
            driveMime = intent.getStringExtra(EXTRA_DRIVE_MIME),
        )
        thread(name = "backup-$kind") {
            runningKind = kind
            Diag.log(DiagEvent.BackupEvent(backupKind(kind), DiagBackupStage.STARTED, 0, 0, null))
            var importThrew = false
            val result = try {
                Diag.timed(SlowOp.BACKUP) {
                    if (kind == Kind.IMPORT) {
                        runImport(uri, sms, mms, password)
                    } else {
                        runExport(uri, sms, mms, export, password.takeIf { export.withPassword })
                    }
                }.also { logOutcome(kind, it) }
            } catch (e: Throwable) { // OutOfMemoryError included: report it instead of dying silently
                if (kind == Kind.IMPORT) importThrew = true
                Diag.log(DiagEvent.BackupEvent(backupKind(kind), DiagBackupStage.FAILED, 0, 0, null), e)
                if (kind == Kind.IMPORT) {
                    BackupJob.State.ImportDone(ImportSummary().apply { invalidFile = true; addReason(e.toString()) })
                } else {
                    discard(uri, export.driveFile)
                    BackupJob.State.ExportDone(ExportSummary(), e.toString())
                }
            }
            val imported = (result as? BackupJob.State.ImportDone)?.summary
            if (importMovedStore(kind, imported, importThrew)) {
                // Rows the restore put in the store have no saved-receipt line: the audit starts after them.
                Diag.markAuditBoundary()
            }
            BackupJob.finish(this, result)
            postResult(result, export)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            runningKind = null
        }
        return START_NOT_STICKY
    }

    /**
     * An import the receipt audit must start after: it added rows, or it was cancelled or threw part way and may have
     * added some. A file that could not be read at all changed nothing.
     */
    private fun importMovedStore(kind: Kind, imported: ImportSummary?, threw: Boolean): Boolean {
        if (kind != Kind.IMPORT) return false
        if (threw) return true
        if (imported == null) return false
        return imported.cancelled || imported.added > 0
    }

    /**
     * Android 15 caps data-sync services (about 6 hours) and crashes the app unless the service stops within a few
     * seconds. Stop at once: ask the worker to finish what it is doing, leave the foreground, tell the user, and let
     * the worker report the partial result when it ends.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Diag.log(DiagEvent.BackupEvent(backupKind(runningKind ?: Kind.EXPORT), DiagBackupStage.TIMEOUT, 0, 0, null))
        BackupJob.requestCancel()
        postTimeout()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun enterForeground(kind: Kind) = ServiceCompat.startForeground(
        this, PROGRESS_ID, progressNotification(kind, 0, null),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    private fun postTimeout() {
        createChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_messenger)
            .setContentTitle(getString(R.string.backup_timeout_title))
            .setContentText(getString(R.string.backup_timeout_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.backup_timeout_text)))
            .setAutoCancel(true)
            .setContentIntent(openSettings())
            .build()
        try {
            notificationManager.notify(TIMEOUT_ID, notification)
        } catch (_: SecurityException) {
            // notifications are off; the dialog shows the result if it is still open
        }
    }

    private fun runImport(uri: Uri, sms: Boolean, mms: Boolean, password: CharArray?): BackupJob.State {
        val size = fileSize(uri)
        val ticker = Ticker()
        val summary = contentResolver.openInputStream(uri)?.use { raw ->
            val buffered = raw.buffered()
            val input = try {
                if (BackupCrypto.isProtected(buffered)) {
                    BackupCrypto.decrypt(buffered, password ?: throw BackupCrypto.WrongPasswordException())
                } else {
                    buffered
                }
            } catch (_: BackupCrypto.WrongPasswordException) {
                return BackupJob.State.ImportDone(ImportSummary().apply { wrongPassword = true })
            } catch (_: BackupCrypto.DamagedFileException) {
                return BackupJob.State.ImportDone(ImportSummary().apply { invalidFile = true })
            } finally {
                password?.fill(' ')
            }
            MessagesImporter(this).import(
                input, MessagesImporter.Options(sms, mms),
                progress = { entries, bytes ->
                    val fraction = if (size > 0) bytes.toFloat() / size else null
                    BackupJob.update(Kind.IMPORT, entries, fraction)
                    if (ticker.due()) {
                        notifyProgress(Kind.IMPORT, entries, fraction)
                        logProgress(DiagBackupKind.MESSAGES_IMPORT, entries, fraction)
                    }
                },
                isCancelled = { BackupJob.cancelRequested },
            )
        } ?: ImportSummary().apply { invalidFile = true }
        return BackupJob.State.ImportDone(summary)
    }

    /** What an export writes: the file [format], the conversations ([threadIds], all when null) and the password. */
    private class ExportRequest(
        val format: ExportFormat,
        val threadIds: List<Long>?,
        /** Q14: a full backup leaves the hidden chats out; decided by the user before the service started. */
        val skipHidden: Boolean,
        val withPassword: Boolean,
        /** Set for "Save to Google Drive": the backup is written to this one cache file instead of the picked uri. */
        val driveFile: File? = null,
        val driveMime: String? = null,
    )

    /** The hand-over file called [name] in its cache folder; only the name counts, so no other path can be named. */
    private fun driveFileNamed(name: String) = File(File(cacheDir, DriveHandoff.DIR), File(name).name)

    /** Writes the backup to the Drive hand-over file when there is one, otherwise to the file the user picked. */
    private fun <T> writeBackup(
        uri: Uri, request: ExportRequest, keep: (T) -> Boolean, produce: (java.io.OutputStream) -> T,
    ): SafeOutput.Result<T> {
        val drive = request.driveFile
        if (drive != null) return SafeOutput.writeFile(drive, keep, produce)
        return SafeOutput.write(this, uri, keep, produce)
    }

    /** Removes what a failed or stopped export left: the Drive hand-over file, or the file the picker created. */
    private fun discard(uri: Uri, drive: File?) {
        if (drive != null) drive.delete() else deleteQuietly(uri)
    }

    /** The chats to export and how many hidden ones a full backup leaves out (Q14). */
    private fun exportScope(request: ExportRequest): Pair<List<Long>, Int> {
        var everyChat = 0
        val ids = ExportScope.idsFor(this, request.threadIds, request.skipHidden) {
            getConversationIds().also { everyChat = it.size }
        }
        return ids to if (request.skipHidden && request.threadIds == null) everyChat - ids.size else 0
    }

    private fun runExport(
        uri: Uri, sms: Boolean, mms: Boolean, request: ExportRequest, password: CharArray?,
    ): BackupJob.State {
        if (request.withPassword && password == null) {
            discard(uri, request.driveFile)
            return BackupJob.State.ExportDone(ExportSummary(), getString(R.string.export_password_lost))
        }
        val ticker = Ticker()
        val (ids, leftOut) = exportScope(request)
        val summary = try {
            // Produced into a temporary file and copied only when it holds a real backup, so the chosen file is never
            // truncated first and left empty when the work fails, is stopped, or finds nothing.
            val result = writeBackup(uri, request, keep = { !it.cancelled && it.total > 0 }) { raw ->
                val output = if (password != null) BackupCrypto.encrypt(raw, password) else raw
                val written = MessagesReader(this).export(
                    output, sms, mms,
                    progress = { messages, done, total ->
                        val fraction = if (total > 0) done.toFloat() / total else null
                        BackupJob.update(Kind.EXPORT, messages, fraction)
                        if (ticker.due()) {
                            notifyProgress(Kind.EXPORT, messages, fraction)
                            logProgress(DiagBackupKind.MESSAGES_EXPORT, messages, fraction)
                        }
                    },
                    isCancelled = { BackupJob.cancelRequested },
                    conversationIds = ids,
                    format = request.format,
                    contactName = ::savedName,
                    wholePhone = request.threadIds == null,
                )
                output.close() // seals the last chunk of a protected file
                written
            }
            result.value.also {
                it.hiddenLeftOut = leftOut
                if (!result.copied) discard(uri, request.driveFile)
            }
        } catch (e: Exception) {
            discard(uri, request.driveFile)
            return BackupJob.State.ExportDone(ExportSummary(), e.message ?: e.javaClass.simpleName)
        } finally {
            password?.fill(' ')
        }
        // Nothing to save is an error the user sees, never a finished backup (and never an empty file).
        if (!summary.cancelled && summary.total == 0) {
            return BackupJob.State.ExportDone(summary, getString(R.string.backup_export_nothing))
        }
        return BackupJob.State.ExportDone(summary)
    }

    /** The saved contact name of [address], or null when there is none or contacts cannot be read. */
    private fun savedName(address: String): String? =
        runCatching { getNameFromAddress(address, null) }.getOrNull()?.takeIf { it != address }

    /** Message export and import are the kinds this service runs; settings backups log in SettingsBackup. */
    private fun backupKind(kind: Kind): DiagBackupKind =
        if (kind == Kind.IMPORT) DiagBackupKind.MESSAGES_IMPORT else DiagBackupKind.MESSAGES_EXPORT

    private fun logProgress(kind: DiagBackupKind, count: Int, fraction: Float?) {
        runCatching {
            val total = if (fraction != null && fraction > 0f) (count / fraction).roundToInt() else 0
            Diag.log(DiagEvent.BackupEvent(kind, DiagBackupStage.PROGRESS, count, total, null))
        }
    }

    private fun logOutcome(kind: Kind, result: BackupJob.State) {
        val backup = backupKind(kind)
        when (result) {
            is BackupJob.State.ImportDone -> {
                val summary = result.summary
                val stage = when {
                    summary.cancelled -> DiagBackupStage.CANCELLED
                    summary.invalidFile || summary.wrongPassword -> DiagBackupStage.FAILED
                    else -> DiagBackupStage.DONE
                }
                Diag.log(DiagEvent.BackupEvent(backup, stage, summary.added, summary.entriesRead, null))
            }
            is BackupJob.State.ExportDone -> {
                val summary = result.summary
                val stage = when {
                    summary.cancelled -> DiagBackupStage.CANCELLED
                    result.error != null || summary.total == 0 -> DiagBackupStage.FAILED
                    else -> DiagBackupStage.DONE
                }
                Diag.log(DiagEvent.BackupEvent(backup, stage, summary.total, summary.total, null))
            }
            else -> Unit
        }
    }

    private fun logCancel() {
        val kind = (BackupJob.state.value as? BackupJob.State.Running)?.kind
        Diag.log(DiagEvent.BackupEvent(backupKind(kind ?: Kind.EXPORT), DiagBackupStage.CANCELLED, 0, 0, null))
    }

    private fun fileSize(uri: Uri): Long = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L
        } ?: -1L
    } catch (_: Exception) {
        -1L
    }

    private fun deleteQuietly(uri: Uri) {
        try {
            DocumentsContract.deleteDocument(contentResolver, uri)
        } catch (_: Exception) {
            // the error is already reported; a second message about the file would only confuse
        }
    }

    // ---- notifications --------------------------------------------------------------------------------------------

    private val notificationManager get() = getSystemService(NotificationManager::class.java)

    private fun createChannel() {
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.backup_channel), NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun openSettings(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, SettingsActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun progressNotification(kind: Kind, count: Int, fraction: Float?): Notification {
        val percent = fraction?.let { (it * 100).toInt() }
        val text = when (kind) {
            Kind.IMPORT -> if (percent != null) {
                resources.getQuantityString(R.plurals.backup_progress_import_percent, count, count, percent)
            } else {
                resources.getQuantityString(R.plurals.backup_progress_import, count, count)
            }

            Kind.EXPORT -> if (percent != null) {
                resources.getQuantityString(R.plurals.backup_progress_export_percent, count, count, percent)
            } else {
                resources.getQuantityString(R.plurals.backup_progress_export, count, count)
            }
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BackupService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_messenger)
            .setContentTitle(getString(if (kind == Kind.IMPORT) R.string.backup_restoring else R.string.backup_exporting))
            .setContentText(text)
            .setProgress(100, percent ?: 0, percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openSettings())
            .addAction(0, getString(R.string.backup_stop), stop)
            .build()
    }

    private fun notifyProgress(kind: Kind, count: Int, fraction: Float?) {
        if (!BackupJob.isRunning) return
        try {
            notificationManager.notify(PROGRESS_ID, progressNotification(kind, count, fraction))
        } catch (_: SecurityException) {
            // notifications are off; the dialog still shows progress
        }
    }

    private fun postResult(result: BackupJob.State, export: ExportRequest) {
        val (title, text) = when (result) {
            is BackupJob.State.ImportDone ->
                BackupSummaryText.importTitle(this, result.summary) to BackupSummaryText.import(this, result.summary)

            is BackupJob.State.ExportDone -> BackupSummaryText.exportTitle(this, result.summary, result.error) to
                BackupSummaryText.export(this, result.summary, result.error)

            else -> return
        }
        // A finished "Save to Google Drive" backup: tapping the notification opens Drive's save screen (the dialog does
        // the same by itself when it is still open), so a backup run in the background is still handed over.
        val drive = export.driveFile?.takeIf { result is BackupJob.State.ExportDone && result.error == null }
            ?.takeIf { DriveHandoff.isReady(it) }
        val body = if (drive != null) text + "\n" + getString(R.string.backup_drive_finish_hint) else text
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_messenger)
            .setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(
                if (drive != null) {
                    DriveHandoff.pendingIntent(this, drive, export.driveMime ?: DEFAULT_MIME)
                } else {
                    openSettings()
                }
            )
            .build()
        try {
            notificationManager.notify(RESULT_ID, notification)
        } catch (_: SecurityException) {
            // notifications are off; the dialog shows the result if it is still open
        }
    }

    /** Limits notification updates to a few a second; the system drops faster ones anyway. */
    private class Ticker {
        private var last = 0L
        fun due(): Boolean {
            val now = SystemClock.elapsedRealtime()
            if (now - last < 500) return false
            last = now
            return true
        }
    }

    companion object {
        private const val ACTION_IMPORT = "com.glooboo.spamless.action.IMPORT_MESSAGES"
        private const val ACTION_EXPORT = "com.glooboo.spamless.action.EXPORT_MESSAGES"
        private const val ACTION_CANCEL = "com.glooboo.spamless.action.CANCEL_BACKUP"
        private const val EXTRA_SMS = "sms"
        private const val EXTRA_MMS = "mms"
        private const val EXTRA_FORMAT = "format"
        private const val EXTRA_THREADS = "threads"
        private const val EXTRA_PROTECTED = "protected"
        private const val EXTRA_SKIP_HIDDEN = "skip_hidden"
        private const val EXTRA_DRIVE_FILE = "drive_file"
        private const val EXTRA_DRIVE_MIME = "drive_mime"
        private const val DEFAULT_MIME = "application/octet-stream"
        private const val CHANNEL_ID = "backup_restore"
        private const val PROGRESS_ID = 0x5B_0001
        private const val RESULT_ID = 0x5B_0002
        private const val TIMEOUT_ID = 0x5B_0003

        /** A protected file needs its password staged in [BackupJob] first; the service takes it from there. */
        fun startImport(context: Context, uri: Uri, sms: Boolean, mms: Boolean) =
            start(context, ACTION_IMPORT, uri, sms, mms)

        /**
         * [threadIds] are the conversations to export, all when null. With [withPassword] the file is sealed with the
         * password staged in [BackupJob]; without one the export fails and says so. With [driveFile] (a file of
         * [DriveHandoff.newFile]) the backup goes to that one cache file, for the hand-over to Google Drive, and [uri]
         * is only its content URI. With [skipHidden] a full backup leaves the hidden chats out (the caller asked the
         * user first, see HiddenBackupPolicy); the service never prompts.
         */
        fun startExport(
            context: Context, uri: Uri, sms: Boolean, mms: Boolean,
            format: ExportFormat = ExportFormat.JSON, threadIds: List<Long>? = null, withPassword: Boolean = false,
            driveFile: File? = null, driveMime: String? = null, skipHidden: Boolean = false,
        ) = start(context, ACTION_EXPORT, uri, sms, mms) {
            if (driveFile != null) {
                putExtra(EXTRA_DRIVE_FILE, driveFile.name)
                putExtra(EXTRA_DRIVE_MIME, driveMime)
            }
            putExtra(EXTRA_FORMAT, format.name)
            putExtra(EXTRA_PROTECTED, withPassword)
            putExtra(EXTRA_SKIP_HIDDEN, skipHidden)
            if (threadIds != null) putExtra(EXTRA_THREADS, threadIds.toLongArray())
        }

        private fun start(
            context: Context, action: String, uri: Uri, sms: Boolean, mms: Boolean, extras: Intent.() -> Unit = {},
        ) {
            val intent = Intent(context, BackupService::class.java)
                .setAction(action)
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                .putExtra(EXTRA_SMS, sms)
                .putExtra(EXTRA_MMS, mms)
                .apply(extras)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
