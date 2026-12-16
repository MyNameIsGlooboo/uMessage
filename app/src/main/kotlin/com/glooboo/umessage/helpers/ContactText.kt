package com.glooboo.umessage.helpers

/** A contact as plain SMS text: the name, then one number per line (emails only when it has no number). */
object ContactText {
    private const val MAX_NAME_LENGTH = 60
    private const val KEPT_SIGNS = "+*#,;"

    fun format(name: String, numbers: List<String>, emails: List<String>): String? {
        val cleanedNumbers = numbers.map { cleanNumber(it) }.filter { it.isNotEmpty() }.distinct()
        val cleanedEmails = emails.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val cleanedName = limitName(collapseWhitespace(name))
        val nameAsNumber = if (isNumberOnly(cleanedName)) cleanNumber(cleanedName) else null
        val dropName = cleanedName.isEmpty() ||
            (nameAsNumber != null && nameAsNumber in cleanedNumbers) ||
            (cleanedEmails.size == 1 && cleanedName == cleanedEmails[0])

        val recipients = if (cleanedNumbers.isNotEmpty()) cleanedNumbers else cleanedEmails
        if (recipients.isEmpty()) return null

        val lines = ArrayList<String>(recipients.size + 1)
        if (!dropName) lines.add(cleanedName)
        lines.addAll(recipients)
        return lines.joinToString("\n")
    }

    fun cleanNumber(raw: String): String {
        if (raw.any { Character.isLetter(it) }) return collapseWhitespace(raw)
        val out = StringBuilder(raw.length)
        for (c in raw) {
            val digit = c.digitToIntOrNull()
            when {
                digit != null -> out.append(digit)
                c in KEPT_SIGNS -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun collapseWhitespace(value: String): String {
        val out = StringBuilder(value.length)
        var pendingSpace = false
        var i = 0
        while (i < value.length) {
            val cp = value.codePointAt(i)
            i += Character.charCount(cp)
            if (isSpace(cp)) {
                if (out.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    out.append(' ')
                    pendingSpace = false
                }
                out.appendCodePoint(cp)
            }
        }
        return out.toString()
    }

    private fun isSpace(cp: Int): Boolean =
        Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp)

    private fun limitName(value: String): String {
        if (value.length <= MAX_NAME_LENGTH) return value
        var end = MAX_NAME_LENGTH
        if (Character.isHighSurrogate(value[end - 1])) end--
        return value.substring(0, end).trimEnd()
    }

    private fun isNumberOnly(value: String): Boolean {
        if (value.isEmpty()) return false
        var hasDigit = false
        for (c in value) {
            if (Character.isLetter(c)) return false
            if (c.isDigit()) hasDigit = true
        }
        return hasDigit
    }
}
