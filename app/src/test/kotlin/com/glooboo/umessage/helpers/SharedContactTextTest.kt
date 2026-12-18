package com.glooboo.umessage.helpers

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SharedContactTextTest {

    private fun parse(vararg cards: String) = parseVCards(cards.joinToString("").byteInputStream())

    private fun card(name: String, tel: String = "", email: String = ""): String = buildString {
        append("BEGIN:VCARD\r\nVERSION:3.0\r\n")
        append("FN:").append(name).append("\r\n")
        if (tel.isNotEmpty()) append("TEL:").append(tel).append("\r\n")
        if (email.isNotEmpty()) append("EMAIL:").append(email).append("\r\n")
        append("END:VCARD\r\n")
    }

    @Test
    fun oneContactWithTwoNumbers() {
        val cards = parse(
            "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Ali\r\nTEL:+15550001234\r\nTEL:+15550001235\r\nEND:VCARD\r\n",
        )

        assertThat(SharedContactText.format(cards)).isEqualTo("Ali\n+15550001234\n+15550001235")
    }

    @Test
    fun numberAsTelUriInV40Card() {
        val cards = parse(
            "BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Ali\r\nTEL;VALUE=uri:tel:+15550001234\r\nEND:VCARD\r\n",
        )

        assertThat(SharedContactText.format(cards)).isEqualTo("Ali\n+15550001234")
    }

    @Test
    fun emailOnly() {
        val cards = parse(card("Ali", email = "a@example.com"))

        assertThat(SharedContactText.format(cards)).isEqualTo("Ali\na@example.com")
    }

    @Test
    fun numbersEmailsAndCompanyAreAllKept() {
        val cards = parse(
            "BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Ali\r\nORG:Acme;Sales\r\nTEL:+15550001234\r\n" +
                "EMAIL:a@example.com\r\nADR:;;1 Main St;;;;\r\nNOTE:private\r\nEND:VCARD\r\n",
        )

        assertThat(SharedContactText.format(cards)).isEqualTo("Ali\nAcme\n+15550001234\na@example.com")
    }

    @Test
    fun companyWithoutNumberOrEmailGivesNull() {
        val cards = parse("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Ali\r\nORG:Acme\r\nEND:VCARD\r\n")

        assertThat(SharedContactText.format(cards)).isNull()
    }

    @Test
    fun persianNameIsKept() {
        val cards = parse(card("کاربر نمونه", tel = "+15550001234"))

        assertThat(SharedContactText.format(cards)).isEqualTo("کاربر نمونه\n+15550001234")
    }

    @Test
    fun twoContactsAreJoined() {
        val cards = parse(
            card("Ali", tel = "+15550001234"),
            card("Sara", tel = "+15550001235"),
        )

        assertThat(SharedContactText.format(cards)).isEqualTo("Ali\n+15550001234\nSara\n+15550001235")
    }

    @Test
    fun tenContactsAreOkAndElevenGiveNull() {
        val ten = Array(10) { card("Person$it", tel = "+15550001234") }
        val eleven = Array(11) { card("Person$it", tel = "+15550001234") }

        assertThat(SharedContactText.format(parse(*ten))).isNotNull()
        assertThat(SharedContactText.format(parse(*eleven))).isNull()
    }

    @Test
    fun emptyListGivesNull() {
        assertThat(SharedContactText.format(emptyList())).isNull()
    }

    @Test
    fun contactWithNothingToSendIsSkipped() {
        val cards = parse(card("Empty"), card("Ali", tel = "+15550001234"))

        assertThat(SharedContactText.format(cards)).isEqualTo("Ali\n+15550001234")
    }

    @Test
    fun readLimitedAtLimitAndOneByteOver() {
        val data = "abc".toByteArray()

        assertThat(SharedContactText.readLimited(data.inputStream(), data.size)).isEqualTo(data)
        assertThat(SharedContactText.readLimited(data.inputStream(), data.size - 1)).isNull()
    }
}
