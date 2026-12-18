package com.glooboo.umessage.helpers

import android.content.Context
import android.net.Uri
import com.glooboo.umessage.extensions.isVCardMimeType
import ezvcard.VCard
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Turns a shared vCard file into the same text a picked contact gives, within limits another app cannot exceed. */
object SharedContactText {
    private const val MAX_CONTACTS = 10
    private const val MAX_BYTES = 5_242_880

    fun format(vCards: List<VCard>): String? {
        if (vCards.isEmpty() || vCards.size > MAX_CONTACTS) return null
        val texts = vCards.mapNotNull { vCard ->
            ContactText.format(
                vCard.parseNameFromVCard().orEmpty(),
                vCard.telephoneNumbers.mapNotNull { it.text ?: it.uri?.number },
                vCard.emails.mapNotNull { it.value },
                vCard.organization?.values?.firstOrNull().orEmpty(),
            )
        }
        return if (texts.isEmpty()) null else texts.joinToString("\n")
    }

    /** Reads the whole stream, or gives null as soon as it holds more than [maxBytes]. */
    fun readLimited(input: InputStream, maxBytes: Int): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (output.size() + read > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    /** Reads [uri] when it is a vCard and returns its contacts as text; blocking, null on any failure. */
    fun read(context: Context, uri: Uri): String? = runCatching {
        val mimeType = context.contentResolver.getType(uri)
        if (mimeType == null || !mimeType.isVCardMimeType()) return@runCatching null
        val bytes = context.contentResolver.openInputStream(uri)?.use { readLimited(it, MAX_BYTES) }
            ?: return@runCatching null
        format(parseVCards(ByteArrayInputStream(bytes)))
    }.getOrNull()
}
