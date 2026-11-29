@file:Suppress("MagicNumber")

package com.glooboo.umessage.diag

import java.io.File

/**
 * The one place a message body may be kept, in its own slot beside the log. [mask] replaces every decimal, letter or
 * other number code point (Nd, Nl, No) with `#`, which covers ASCII, Persian, Arabic, full width and supplementary
 * digits. The caller passes already masked or explicitly approved text. Nothing else is stored: no sender, no ids and
 * no time of the message. An attachment expires after seven days, and Clear removes it.
 */
object DiagAttachment {
    private val lock = Any()
    private const val FILE_NAME = "attachment.txt"
    private const val RETENTION_DAYS = 7L
    private const val RETENTION_MS = RETENTION_DAYS * 24 * 60 * 60 * 1000
    private const val MAX_CHARS = 10_000

    @Volatile private var dir: File? = null
    @Volatile private var clock: () -> Long = System::currentTimeMillis

    internal fun install(directory: File, now: () -> Long = System::currentTimeMillis) = synchronized(lock) {
        dir = directory
        clock = now
    }

    /** Stores at most [MAX_CHARS] characters. False when there is no slot or the write failed. */
    fun add(text: String): Boolean = synchronized(lock) {
        runCatching {
            val directory = dir ?: return false
            directory.mkdirs()
            val file = File(directory, FILE_NAME)
            file.writeText(limitLength(text))
            file.setLastModified(clock())
            true
        }.getOrDefault(false)
    }

    /** Deletes an expired attachment at start, without reading it. Never throws. */
    internal fun expire(): Boolean = synchronized(lock) {
        runCatching {
            val directory = dir ?: return false
            val file = File(directory, FILE_NAME)
            if (!file.isFile) return true
            if (clock() - file.lastModified() > RETENTION_MS) file.delete()
            true
        }.getOrDefault(false)
    }

    fun get(): String? = synchronized(lock) {
        runCatching {
            val directory = dir ?: return null
            val file = File(directory, FILE_NAME)
            if (!file.isFile) return null
            if (clock() - file.lastModified() > RETENTION_MS) {
                file.delete()
                return null
            }
            file.readText()
        }.getOrNull()
    }

    fun remove(): Boolean = synchronized(lock) {
        runCatching {
            val directory = dir ?: return false
            val file = File(directory, FILE_NAME)
            !file.exists() || file.delete()
        }.getOrDefault(false)
    }

    /** Caps [text] at [MAX_CHARS] without cutting a surrogate pair; the preview uses the same limit. */
    internal fun limitLength(text: String): String {
        if (text.length <= MAX_CHARS) return text
        var end = MAX_CHARS
        if (end > 0 && java.lang.Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end)
    }

    fun mask(text: String): String {
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val type = java.lang.Character.getType(codePoint)
            if (type == java.lang.Character.DECIMAL_DIGIT_NUMBER.toInt() ||
                type == java.lang.Character.LETTER_NUMBER.toInt() ||
                type == java.lang.Character.OTHER_NUMBER.toInt()
            ) {
                out.append('#')
            } else {
                out.appendCodePoint(codePoint)
            }
            index += java.lang.Character.charCount(codePoint)
        }
        return out.toString()
    }

    internal fun resetForTest() = synchronized(lock) {
        dir = null
        clock = System::currentTimeMillis
    }
}
