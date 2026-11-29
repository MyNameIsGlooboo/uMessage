package com.glooboo.umessage.diag

import android.content.Context
import android.provider.Telephony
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
