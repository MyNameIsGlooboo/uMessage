@file:Suppress("MagicNumber", "CyclomaticComplexMethod", "ComplexMethod")

package com.glooboo.umessage.diag

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.File

internal data class DiagExitRecord(
    val at: Long,
    val reason: DiagExitReason,
    val status: Int,
    val importance: Int,
)

/**
 * Remembers the newest exit time that was already recorded, so a start that sees the same history again writes nothing
 * twice. The file is not the log, so Clear does not touch it.
 */
internal class DiagExitWatermark(private val file: File) {
    private val lock = Any()

    fun newSince(records: List<DiagExitRecord>): List<DiagExitRecord> = synchronized(lock) {
        runCatching {
            val seen = read()
            val fresh = records.filter { it.at > seen }.sortedBy { it.at }
            if (fresh.isNotEmpty()) write(fresh.maxOf { it.at })
            fresh
        }.getOrDefault(emptyList())
    }

    private fun read(): Long = runCatching {
        if (!file.isFile) return 0L
        file.readText().trim().toLongOrNull() ?: 0L
    }.getOrDefault(0L)

    private fun write(value: Long) = runCatching {
        file.parentFile?.mkdirs()
        file.writeText(value.toString())
    }
}

/**
 * API 30+ exit history: the reason, status, importance and time only. The description and the trace stream are never
 * read. The watermark makes a repeated look at the same history a no-op.
 */
object DiagExitReasons {
    private const val MAX_REASONS = 10

    fun record(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching { recordApi30(context) }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun recordApi30(context: Context) {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return
        val records = manager.getHistoricalProcessExitReasons(context.packageName, 0, MAX_REASONS).mapNotNull { info ->
            runCatching {
                DiagExitRecord(
                    at = info.timestamp,
                    reason = mapReason(info.reason),
                    status = info.status,
                    importance = info.importance,
                )
            }.getOrNull()
        }
        val watermark = Diag.exitWatermark ?: return
        watermark.newSince(records).forEach { record ->
            Diag.log(DiagEvent.ExitEvent(record.reason, record.status, record.importance, record.at))
        }
    }

    internal fun mapReason(reason: Int): DiagExitReason = when (reason) {
        ApplicationExitInfo.REASON_ANR -> DiagExitReason.ANR
        ApplicationExitInfo.REASON_CRASH -> DiagExitReason.CRASH
        ApplicationExitInfo.REASON_CRASH_NATIVE -> DiagExitReason.CRASH_NATIVE
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> DiagExitReason.DEPENDENCY_DIED
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> DiagExitReason.EXCESSIVE_RESOURCE_USAGE
        ApplicationExitInfo.REASON_EXIT_SELF -> DiagExitReason.EXIT_SELF
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> DiagExitReason.INITIALIZATION_FAILURE
        ApplicationExitInfo.REASON_LOW_MEMORY -> DiagExitReason.LOW_MEMORY
        ApplicationExitInfo.REASON_FREEZER -> DiagExitReason.FREEZER
        ApplicationExitInfo.REASON_OTHER -> DiagExitReason.OTHER
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> DiagExitReason.PERMISSION_CHANGE
        ApplicationExitInfo.REASON_SIGNALED -> DiagExitReason.SIGNALED
        ApplicationExitInfo.REASON_UNKNOWN -> DiagExitReason.UNKNOWN
        ApplicationExitInfo.REASON_USER_REQUESTED -> DiagExitReason.USER_REQUESTED
        ApplicationExitInfo.REASON_USER_STOPPED -> DiagExitReason.USER_STOPPED
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> DiagExitReason.PACKAGE_STATE_CHANGE
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> DiagExitReason.PACKAGE_UPDATED
        else -> DiagExitReason.UNKNOWN
    }
}
