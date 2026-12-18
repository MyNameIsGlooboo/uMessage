package com.glooboo.umessage.helpers

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ContactTextTest {

    @Test
    fun namePlusOneNumber() {
        assertThat(ContactText.format("Ali", listOf("+15550001234"), emptyList()))
            .isEqualTo("Ali\n+15550001234")
    }

    @Test
    fun severalNumbersInOrder() {
        val result = ContactText.format("Ali", listOf("+15550001234", "+15550001235", "+15550001236"), emptyList())

        assertThat(result).isEqualTo("Ali\n+15550001234\n+15550001235\n+15550001236")
    }

    @Test
    fun duplicatesAfterCleaning() {
        val numbers = listOf("+1 (555) 000-1234", "+15550001234", " +15550001234 ")
        assertThat(ContactText.format("Ali", numbers, emptyList())).isEqualTo("Ali\n+15550001234")
    }

    @Test
    fun persianAndArabicIndicDigitsBecomeAsciiWithPlusKept() {
        assertThat(ContactText.cleanNumber("+۱۵۵۵۰۰۰۱۲۳۴")).isEqualTo("+15550001234")
        assertThat(ContactText.cleanNumber("+١٥٥٥٠٠٠١٢٣٤")).isEqualTo("+15550001234")
    }

    @Test
    fun spacesDashesBracketsAndBidiMarksAreStripped() {
        assertThat(ContactText.cleanNumber(" +1 (555) 000-1234\u200E\u200F")).isEqualTo("+15550001234")
    }

    @Test
    fun persianNameIsUnchangedAndNoMarksAreAdded() {
        val result = ContactText.format("علی رضایی", listOf("+15550001234"), emptyList())

        assertThat(result).isEqualTo("علی رضایی\n+15550001234")
        assertThat(result).doesNotContain("\u200F")
    }

    @Test
    fun longMultiLineNameIsAtMostSixtyOnOneLine() {
        val name = "a".repeat(40) + "\n   " + "b".repeat(40)
        val result = ContactText.format(name, listOf("+15550001234"), emptyList())

        assertThat(result).isEqualTo("a".repeat(40) + " " + "b".repeat(19) + "\n+15550001234")
    }

    @Test
    fun emojiAtTheSixtyLimitIsNotCutInHalf() {
        val name = "a".repeat(59) + "\uD83D\uDE00" + "b"
        val result = ContactText.format(name, listOf("+15550001234"), emptyList())

        assertThat(result).isEqualTo("a".repeat(59) + "\n+15550001234")
    }

    @Test
    fun emailsFollowTheNumbers() {
        val emails = listOf(" ali@example.com ", "ali@example.com", "ali2@example.com")
        assertThat(ContactText.format("Ali", emptyList(), emails))
            .isEqualTo("Ali\nali@example.com\nali2@example.com")
        assertThat(ContactText.format("Ali", listOf("+15550001234"), emails))
            .isEqualTo("Ali\n+15550001234\nali@example.com\nali2@example.com")
    }

    @Test
    fun companyFollowsTheName() {
        assertThat(ContactText.format("Ali", listOf("+15550001234"), listOf("a@example.com"), " Acme  Ltd "))
            .isEqualTo("Ali\nAcme Ltd\n+15550001234\na@example.com")
    }

    @Test
    fun companyEqualToNameIsShownOnce() {
        assertThat(ContactText.format("Acme", listOf("+15550001234"), emptyList(), "Acme"))
            .isEqualTo("Acme\n+15550001234")
    }

    @Test
    fun blankNameWithCompanyGivesCompanyFirst() {
        assertThat(ContactText.format(" ", listOf("+15550001234"), emptyList(), "Acme"))
            .isEqualTo("Acme\n+15550001234")
    }

    @Test
    fun nameEqualToOneOfSeveralEmailsIsDropped() {
        assertThat(ContactText.format("b@example.com", emptyList(), listOf("a@example.com", "b@example.com")))
            .isEqualTo("a@example.com\nb@example.com")
    }

    @Test
    fun companyAloneIsNotEnoughToSend() {
        assertThat(ContactText.format("Ali", emptyList(), emptyList(), "Acme")).isNull()
    }

    @Test
    fun nothingUsableGivesNull() {
        assertThat(ContactText.format("Ali", emptyList(), emptyList())).isNull()
        assertThat(ContactText.format("Ali", listOf(" ", "-"), listOf("  "))).isNull()
    }

    @Test
    fun blankNameOrNameEqualToNumberGivesNumbersOnly() {
        assertThat(ContactText.format("  \n ", listOf("+15550001234"), emptyList()))
            .isEqualTo("+15550001234")
        assertThat(ContactText.format("+1 (555) 000-1234", listOf("+15550001234"), emptyList()))
            .isEqualTo("+15550001234")
    }

    @Test
    fun vanityNumberIsKept() {
        assertThat(ContactText.cleanNumber("1-800-FLOWERS")).isEqualTo("1-800-FLOWERS")
        assertThat(ContactText.format("Store", listOf("1-800-FLOWERS"), emptyList()))
            .isEqualTo("Store\n1-800-FLOWERS")
    }
}
