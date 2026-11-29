package com.glooboo.umessage.ui.diag

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.glooboo.umessage.ui.theme.UMessageTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Batch H: attaching one message to the report. Nothing is stored without Add, and digits are masked first. */
@RunWith(AndroidJUnit4::class)
class AttachMessageDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private var stored: String? = null

    private fun show(body: String = "hello 1234", replacing: Boolean = false) {
        compose.setContent {
            UMessageTheme(darkTheme = false, dynamicColor = false, syncWindow = false) {
                AttachMessageDialog(body = body, replacing = replacing, onAdd = { stored = it }, onDismiss = {})
            }
        }
    }

    @Test
    fun onlyOneMessageWithTextOutsideTheRecycleBinIsOffered() {
        assertThat(attachEntryOffered(single = true, hasText = true, isRecycleBin = false)).isTrue()
        assertThat(attachEntryOffered(single = false, hasText = true, isRecycleBin = false)).isFalse()
        assertThat(attachEntryOffered(single = true, hasText = false, isRecycleBin = false)).isFalse()
        assertThat(attachEntryOffered(single = true, hasText = true, isRecycleBin = true)).isFalse()
    }

    @Test
    fun digitsAreMaskedInThePreviewByDefault() {
        show()
        compose.onNodeWithText("hello ####").assertIsDisplayed()
    }

    @Test
    fun showDigitsUnmasksThePreview() {
        show()
        compose.onNodeWithText("Show digits").performClick()
        compose.onNodeWithText("hello 1234").assertIsDisplayed()
    }

    @Test
    fun cancelStoresNothing() {
        show()
        compose.onNodeWithText("Cancel").performClick()
        assertThat(stored).isNull()
    }

    @Test
    fun addStoresTheMaskedBodyAloneWithoutASender() {
        show(body = "hello 1234")
        compose.onNodeWithText("Add").performClick()
        assertThat(stored).isEqualTo("hello ####")
    }

    @Test
    fun addAsksBeforeReplacingAnAttachedMessage() {
        show(replacing = true)
        compose.onNodeWithText("Add").performClick()
        assertThat(stored).isNull()
        compose.onNodeWithText("Replace the attached message?").assertIsDisplayed()
        compose.onNodeWithText("Replace").performClick()
        assertThat(stored).isEqualTo("hello ####")
    }
}
