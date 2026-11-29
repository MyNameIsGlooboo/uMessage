package com.glooboo.umessage.ui.diag

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.glooboo.umessage.helpers.SharedCacheFiles
import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Batch B: the shared file, the save and the cleanup all use the one report text the screen shows. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class DiagReportShareTest {

    private val context: Context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun theSharedFileHoldsExactlyTheShownLines() {
        val text = "1800000000000 PROCESS phase=START elapsedMs=1\n" +
            "1800000000001 SNAPSHOT sdk=34 appVersionCode=7"

        val file = DiagReportShare.writeCache(context, text, now = 1_800_000_000_000L)

        assertThat(file.readText()).isEqualTo(text)
        assertThat(reportLines(file.readText()).joinToString("\n")).isEqualTo(text)
        assertThat(SharedCacheFiles.isDiagReport(file.name)).isTrue()
    }

    @Test
    fun cleanupAndANewReportRemoveOnlyThisFeaturesFiles() {
        val dir = File(context.cacheDir, SharedCacheFiles.DIR).apply { mkdirs() }
        val conversation = File(dir, SharedCacheFiles.conversationName(1_000, "txt")).apply { writeText("chat") }
        val decision = File(dir, SharedCacheFiles.decisionLogName(1_000)).apply { writeText("decision") }
        val oldReport = File(dir, SharedCacheFiles.diagReportName(1_000)).apply { writeText("old") }

        DiagReportShare.deleteOldReports(context)
        assertThat(oldReport.exists()).isFalse()
        assertThat(conversation.exists()).isTrue()
        assertThat(decision.exists()).isTrue()

        val freshReport = File(dir, SharedCacheFiles.diagReportName(2_000)).apply { writeText("fresh") }
        SharedCacheFiles.deleteOwn(
            dir, SharedCacheFiles::isDiagReport, now = System.currentTimeMillis() + 60_000, maxAgeMs = 0L,
        )
        assertThat(freshReport.exists()).isFalse()
        assertThat(conversation.exists()).isTrue()
        assertThat(decision.exists()).isTrue()
    }

    @Test
    fun savingWritesTheSameBytesAsThePreview() {
        val text = "1800000000000 PROCESS phase=START elapsedMs=1"
        val out = ByteArrayOutputStream()

        DiagReportShare.writeReport(out, text)

        assertThat(out.toByteArray().toString(Charsets.UTF_8)).isEqualTo(text)
    }
}
