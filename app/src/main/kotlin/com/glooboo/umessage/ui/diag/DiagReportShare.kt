package com.glooboo.umessage.ui.diag

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.glooboo.umessage.R
import com.glooboo.umessage.helpers.CacheCleanup
import com.glooboo.umessage.helpers.SharedCacheFiles
import java.io.File
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * Shares and saves the diagnostic report. The report is written to its own file in the cache folder the FileProvider
 * already shares; older reports are removed first, and the file goes after the share sheet opened. The text is the
 * caller's single snapshot, so the shared, saved and shown report are always the same bytes.
 */
internal object DiagReportShare {
    const val MIME = "text/plain"

    /** The name the save picker starts with; it is not translated. */
    const val SAVE_NAME = "uMessage-report.txt"

    /** Writes [text] to a new report file, removing this feature's earlier files only. */
    fun writeCache(context: Context, text: String, now: Long = System.currentTimeMillis()): File {
        val dir = File(context.cacheDir, SharedCacheFiles.DIR).apply { mkdirs() }
        SharedCacheFiles.deleteOwn(dir, SharedCacheFiles::isDiagReport, now, maxAgeMs = 0L)
        val file = File(dir, SharedCacheFiles.diagReportName(now))
        file.writeText(text)
        return file
    }

    /** Opens the share sheet for [text], then deletes the cache copy like the other shares do. */
    fun share(context: Context, text: String) {
        val file = writeCache(context, text)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(MIME)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.diag_share_subject))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(
            Intent.createChooser(send, context.getString(R.string.diag_share_chooser))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        CacheCleanup.deleteAfterShare(file)
    }

    /** Removes earlier reports from the cache; called when the screen opens. */
    fun deleteOldReports(context: Context) {
        val dir = File(context.cacheDir, SharedCacheFiles.DIR)
        runCatching {
            SharedCacheFiles.deleteOwn(
                dir, SharedCacheFiles::isDiagReport, System.currentTimeMillis(), maxAgeMs = 0L,
            )
        }
    }

    /**
     * Deletes this feature's cache copies after the share-copy lifetime, so clearing the log or removing the attached
     * message does not cut off an app that is still reading a report it was just given.
     */
    fun scheduleDeleteReports(context: Context) {
        val dir = File(context.cacheDir, SharedCacheFiles.DIR)
        runCatching {
            dir.listFiles { file -> file.isFile && SharedCacheFiles.isDiagReport(file.name) }
                ?.forEach { CacheCleanup.deleteAfterShare(it) }
        }
    }

    /** Writes exactly [text] where the save picker sent the user. False when the file could not be opened. */
    fun save(context: Context, uri: Uri, text: String): Boolean = runCatching {
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: return@runCatching false
        writeReport(out, text)
        true
    }.getOrDefault(false)

    /** The save writes these exact bytes: the one snapshot the screen shows and shares. */
    fun writeReport(out: OutputStream, text: String) {
        out.use { it.write(text.toByteArray(StandardCharsets.UTF_8)) }
    }
}
