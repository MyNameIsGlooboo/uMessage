@file:Suppress("MagicNumber", "TooManyFunctions")

package com.glooboo.umessage.diag

import java.io.File
import java.io.FileOutputStream

/**
 * Two segments of at most 512 KB, appended line by line through one lock. There is no in-memory copy: every event is
 * one write. Rotation keeps the total under 1 MB; old lines are dropped at start, at every rotation and on read.
 * Pruning writes a temporary file and renames it over the segment, so a failed rewrite never leaves a half file.
 * Every IO is wrapped: a locked, full or unwritable directory drops the event instead of throwing.
 */
internal class DiagStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val current = File(dir, CURRENT_NAME)
    private val previous = File(dir, PREVIOUS_NAME)

    internal fun append(line: String) {
        synchronized(lock) {
            runCatching {
                val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
                if (bytes.size > SEGMENT_BYTES) return
                if (!dir.isDirectory && !dir.mkdirs()) return
                if (current.length() + bytes.size > SEGMENT_BYTES) {
                    rotateLocked()
                    if (current.length() + bytes.size > SEGMENT_BYTES) return
                }
                FileOutputStream(current, true).use { it.write(bytes) }
            }
        }
    }

    /** All stored lines inside the retention that still match the grammar, oldest first. Never throws. */
    fun read(): List<String> = synchronized(lock) {
        runCatching {
            val cutoff = now() - RETENTION_MS
            (linesOf(previous) + linesOf(current)).filter { line ->
                val time = DiagFormatter.timeOf(line)
                time != null && time >= cutoff && DiagFormatter.isValid(line)
            }
        }.getOrDefault(emptyList())
    }

    /** Drops lines older than the retention and rewrites both segments. Never throws. */
    fun prune() {
        synchronized(lock) {
            runCatching { pruneLocked() }
        }
    }

    fun clear(): Boolean = synchronized(lock) {
        runCatching {
            val currentGone = deleteIfExists(current)
            val previousGone = deleteIfExists(previous)
            val currentTempGone = deleteIfExists(tempOf(current))
            val previousTempGone = deleteIfExists(tempOf(previous))
            currentGone && previousGone && currentTempGone && previousTempGone
        }.getOrDefault(false)
    }

    private fun rotateLocked() {
        runCatching {
            pruneLocked()
            deleteIfExists(previous)
            if (current.isFile) {
                if (!current.renameTo(previous)) {
                    runCatching { current.copyTo(previous, overwrite = true) }
                    deleteIfExists(current)
                }
            }
        }
    }

    private fun pruneLocked() {
        rewriteLocked(previous)
        rewriteLocked(current)
        deleteIfExists(tempOf(previous))
        deleteIfExists(tempOf(current))
    }

    private fun rewriteLocked(file: File) {
        if (!file.isFile) return
        val cutoff = now() - RETENTION_MS
        val kept = linesOf(file).filter { line ->
            val time = DiagFormatter.timeOf(line)
            time != null && time >= cutoff
        }
        if (kept.isEmpty()) {
            deleteIfExists(file)
            return
        }
        val text = kept.joinToString(separator = "\n", postfix = "\n")
        val temp = tempOf(file)
        runCatching {
            temp.writeText(text)
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                deleteIfExists(temp)
            }
        }.onFailure {
            deleteIfExists(temp)
        }
    }

    private fun tempOf(file: File): File = File(file.parentFile, file.name + TEMP_SUFFIX)

    private fun deleteIfExists(file: File): Boolean =
        !file.exists() || runCatching { file.delete() }.getOrDefault(false)

    private fun linesOf(file: File): List<String> = runCatching {
        if (file.isFile) file.readLines() else emptyList()
    }.getOrDefault(emptyList())

    companion object {
        const val SEGMENT_BYTES = 512 * 1024
        const val RETENTION_DAYS = 7
        const val RETENTION_MS = RETENTION_DAYS * 24L * 60 * 60 * 1000
        internal const val CURRENT_NAME = "diag-0.log"
        internal const val PREVIOUS_NAME = "diag-1.log"
        private const val TEMP_SUFFIX = ".tmp"
    }
}
