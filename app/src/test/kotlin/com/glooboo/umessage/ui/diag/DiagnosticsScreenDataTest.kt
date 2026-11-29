package com.glooboo.umessage.ui.diag

import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagAttachment
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.DiagProcessPhase
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Batch B: the screen's switch and Clear act on the real log and attachment. */
class DiagnosticsScreenDataTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun offStopsNewLinesAndClearEmptiesTheLogAndTheAttachment() {
        val dir: File = folder.newFolder()
        Diag.installForTest(dir)
        Diag.log(DiagEvent.ProcessEvent(DiagProcessPhase.START, 1))
        val first = DiagScreenData.load()
        assertThat(first.enabled).isTrue()
        assertThat(first.text).contains("PROCESS")

        assertThat(DiagScreenData.setEnabled(false)).isTrue()
        Diag.log(DiagEvent.ProcessEvent(DiagProcessPhase.FOREGROUND, 2))
        val off = DiagScreenData.load()
        assertThat(off.enabled).isFalse()
        assertThat(off.text).isEqualTo(first.text)

        assertThat(DiagScreenData.setEnabled(true)).isTrue()
        assertThat(DiagAttachment.add("attached message")).isTrue()
        assertThat(DiagScreenData.load().hasAttachment).isTrue()

        assertThat(DiagScreenData.removeAttachment()).isTrue()
        assertThat(DiagScreenData.load().hasAttachment).isFalse()
        assertThat(DiagAttachment.get()).isNull()

        assertThat(DiagScreenData.clear()).isTrue()
        val cleared = DiagScreenData.load()
        assertThat(cleared.text).isEmpty()
        assertThat(cleared.hasAttachment).isFalse()
    }
}
