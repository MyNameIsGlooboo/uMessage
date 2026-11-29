package com.glooboo.umessage.ui.diag

import androidx.lifecycle.ViewModel
import com.glooboo.umessage.R

/**
 * Holds the report text while the save picker is open. A ViewModel, not saved state, keeps it across an activity
 * recreation; after process death it is gone, and the screen says the save failed instead of writing an empty file.
 */
internal class DiagnosticsViewModel : ViewModel() {
    private var pendingSaveText: String? = null

    fun beginSave(text: String) {
        pendingSaveText = text
    }

    /** The text the save result should write, or null when it was lost (process death). */
    fun takeSaveText(): String? {
        val text = pendingSaveText
        pendingSaveText = null
        return text
    }
}

/** The message a save result shows; a lost text (process death) counts as a failure. */
internal fun saveResultMessage(saved: Boolean, text: String?): Int =
    if (saved && text != null) R.string.diag_saved else R.string.diag_save_failed
