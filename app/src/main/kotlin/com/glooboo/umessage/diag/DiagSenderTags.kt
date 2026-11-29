@file:Suppress("MagicNumber", "TooManyFunctions")

package com.glooboo.umessage.diag

import android.util.Log
import com.glooboo.umessage.spam.engine.NumberNormalizer
import java.io.File
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 24 bits of HMAC-SHA256 over a sender address, keyed by a random local key. The same sender gives the same tag, and
 * nothing about the address is stored or reported. With the key on the device a number can still be tried, so a tag
 * is a stable pseudonym, not anonymity. Compute tags off the main thread only.
 */
data class SenderTag(val value: Int) {

    /** Six lower-case hex characters. */
    fun hex(): String = (value and MASK).toString(16).padStart(HEX_CHARS, '0')

    companion object {
        const val MASK = 0xFF_FFFF
        const val HEX_CHARS = 6
    }
}

/**
 * The local HMAC key and the tag computation. The key is 32 random bytes in `diagnostics/tag.key`; it is never written
 * to the log, and [rotate] (called by Clear) deletes the old key before writing a new one. A region read off the main
 * thread gives the E.164 form of a national number; without one, ASCII digits and lower-case letters are used.
 */
object DiagSenderTags {
    private const val TAG = "uMessageDiag"
    private const val KEY_BYTES = 32
    private const val KEY_FILE = "tag.key"
    private const val HMAC = "HmacSHA256"

    private val lock = Any()
    @Volatile private var dir: File? = null
    @Volatile private var key: ByteArray? = null

    internal fun install(directory: File) = synchronized(lock) {
        dir = directory
        key = null
    }

    /**
     * The tag of [address], or null when no directory was installed or the key could not be made. Call off the main
     * thread. [region] is an ISO country read off the main thread; when known, national numbers are read as E.164.
     */
    fun tag(address: String, region: String? = null): SenderTag? = runCatching {
        val current = key() ?: return@runCatching null
        tagFor(address, current, region)
    }.getOrNull()

    /** A new key, so every tag differs. False when the old key could not be deleted or the new one written. */
    fun rotate(): Boolean = synchronized(lock) {
        val directory = dir
        if (directory == null) {
            false
        } else {
            val file = File(directory, KEY_FILE)
            val deleted = !file.exists() || runCatching { file.delete() }.getOrDefault(false)
            if (!deleted) {
                Log.w(TAG, "diagnostic tag key could not be deleted")
                false
            } else {
                key = null
                val fresh = randomKey()
                if (writeKey(fresh)) {
                    key = fresh
                    true
                } else {
                    false
                }
            }
        }
    }

    internal fun tagFor(address: String, key: ByteArray, region: String? = null): SenderTag {
        val mac = Mac.getInstance(HMAC)
        mac.init(SecretKeySpec(key, HMAC))
        val digest = mac.doFinal(normalize(address, region).toByteArray(Charsets.UTF_8))
        val value = ((digest[0].toInt() and 0xFF) shl 16) or
            ((digest[1].toInt() and 0xFF) shl 8) or
            (digest[2].toInt() and 0xFF)
        return SenderTag(value)
    }

    /**
     * E.164 when [region] is known and the library can read the number; otherwise ASCII digits, lower-case letters and
     * a leading plus. Non-ASCII digits become ASCII in both paths, so the same number gives one tag.
     */
    internal fun normalize(address: String, region: String? = null): String {
        val parsed = runCatching { NumberNormalizer { region.orEmpty() }.normalize(address) }.getOrDefault("")
        val value = parsed.ifBlank { asciiAddress(address) }
        return value.ifBlank { "-" }.lowercase()
    }

    private fun asciiAddress(address: String): String {
        val out = StringBuilder(address.length)
        for (ch in address) {
            val digit = java.lang.Character.digit(ch, 10)
            when {
                digit in 0..9 -> out.append('0' + digit)
                ch.isLetter() -> out.append(ch.lowercaseChar())
                ch == '+' && out.isEmpty() -> out.append('+')
            }
        }
        return out.toString()
    }

    private fun key(): ByteArray? = synchronized(lock) {
        key?.let { return it }
        val directory = dir ?: return null
        val fresh = readKey(directory) ?: randomKey().also { writeKey(it) }
        key = fresh
        fresh
    }

    private fun readKey(directory: File): ByteArray? = runCatching {
        val file = File(directory, KEY_FILE)
        if (!file.isFile) return null
        val bytes = file.readBytes()
        bytes.takeIf { it.size == KEY_BYTES }
    }.getOrNull()

    private fun writeKey(value: ByteArray): Boolean = runCatching {
        val directory = dir ?: return false
        directory.mkdirs()
        File(directory, KEY_FILE).writeBytes(value)
        true
    }.getOrDefault(false)

    private fun randomKey(): ByteArray = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }

    internal fun resetForTest() = synchronized(lock) {
        dir = null
        key = null
    }
}
