@file:Suppress("MagicNumber")

package com.glooboo.umessage.diag

import com.glooboo.umessage.ui.onboarding.OnboardingActivity
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import java.io.File

/** One saved inbox SMS as the receipt audit reads it. */
internal data class DiagSmsRow(val id: Long, val date: Long)

/**
 * Recent inbox SMS rows, newest values included, for the receipt audit. [since] is the oldest time the audit looks at.
 * A typed read: the audit never builds SQL itself. Never throws; an unreadable provider gives an empty list.
 */
internal fun savedSmsRows(context: Context, since: Long): List<DiagSmsRow> = runCatching {
    val rows = ArrayList<DiagSmsRow>()
    val selection = "${Telephony.Sms.TYPE} = ? AND ${Telephony.Sms.DATE} >= ?"
    val args = arrayOf(Telephony.Sms.MESSAGE_TYPE_INBOX.toString(), since.toString())
    context.contentResolver.query(
        Telephony.Sms.CONTENT_URI,
        arrayOf(Telephony.Sms._ID, Telephony.Sms.DATE),
        selection,
        args,
        null,
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
        val dateColumn = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
        while (cursor.moveToNext()) {
            rows += DiagSmsRow(cursor.getLong(idColumn), cursor.getLong(dateColumn))
        }
    }
    rows
}.getOrDefault(emptyList())

/**
 * The time before which saved SMS rows are not audited: set by Clear and by turning logging off or on, and moved by a
 * restore, import or migration. It is a file of its own, so Clear keeps the boundary it just set.
 */
internal class DiagAuditWatermark(private val file: File) {
    private val lock = Any()

    fun get(): Long = synchronized(lock) {
        runCatching {
            if (!file.isFile) return 0L
            file.readText().trim().toLongOrNull() ?: 0L
        }.getOrDefault(0L)
    }

    fun set(value: Long): Boolean = synchronized(lock) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(value.toString())
            true
        }.getOrDefault(false)
    }
}

/**
 * The receipt audit: an inbox SMS row with no saved-receipt line in the log is counted and reported, and nothing is
 * changed. It runs at background start, only as the default SMS app with READ_SMS, and only when the log holds lines.
 * A row is counted when it is newer than all of 24 hours ago, the oldest retained line and the audit boundary (set by
 * Clear, by switching logging off, and after a restore, import or migration), and older than the short grace period in
 * which a just-received text may still be on its way to the store and the log. SMS only: a hint, never proof.
 */
internal object DiagReceiptAudit {
    internal const val WINDOW_MS = 24L * 60 * 60 * 1000
    internal const val GRACE_MS = 2L * 60 * 1000

    /** Reads, compares and logs the gaps. Never throws and never repairs anything. */
    fun run(context: Context) {
        runCatching {
            val app = context.applicationContext
            if (!Diag.isEnabled()) return
            if (!isDefaultSmsApp(app) || !granted(app, Manifest.permission.READ_SMS)) return
            val oldest = Diag.oldestRetainedLineTime() ?: return
            val now = System.currentTimeMillis()
            val since = maxOf(now - WINDOW_MS, oldest, Diag.auditSince())
            val until = now - GRACE_MS
            if (until <= since) return
            val missing = Diag.timed(SlowOp.RECEIPT_AUDIT) {
                gaps(savedSmsRows(app, since), Diag.savedRowIds().toSet(), since, until)
            }
            missing.forEach { Diag.log(DiagEvent.ReceiptAuditEvent(missing.size, it.id, now - it.date)) }
        }
    }

    /** The rows inside [since]..[until] whose id has no saved-receipt line. Pure, so it can be checked directly. */
    internal fun gaps(rows: List<DiagSmsRow>, savedIds: Set<Long>, since: Long, until: Long): List<DiagSmsRow> =
        if (until < since) emptyList() else rows.filter { it.id !in savedIds && it.date in since..until }

    private fun isDefaultSmsApp(context: Context): Boolean =
        runCatching { OnboardingActivity.isDefaultSmsApp(context) }.getOrDefault(false)

    private fun granted(context: Context, permission: String): Boolean = runCatching {
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
}
