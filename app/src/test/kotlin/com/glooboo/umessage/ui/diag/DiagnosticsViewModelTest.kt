package com.glooboo.umessage.ui.diag

import com.glooboo.umessage.R
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** A save picker open across an activity recreation keeps its text; after process death the save says it failed. */
class DiagnosticsViewModelTest {

    @Test
    fun anActivityRecreationKeepsThePendingSaveText() {
        val viewModel = DiagnosticsViewModel()
        viewModel.beginSave("report body")

        assertThat(viewModel.takeSaveText()).isEqualTo("report body")
        assertThat(viewModel.takeSaveText()).isNull()
    }

    @Test
    fun aLostTextShowsTheSaveFailedMessage() {
        val fresh = DiagnosticsViewModel()

        assertThat(fresh.takeSaveText()).isNull()
        assertThat(saveResultMessage(saved = false, text = null)).isEqualTo(R.string.diag_save_failed)
        assertThat(saveResultMessage(saved = true, text = "report body")).isEqualTo(R.string.diag_saved)
    }
}
