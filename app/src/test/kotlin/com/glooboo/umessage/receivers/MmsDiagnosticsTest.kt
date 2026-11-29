package com.glooboo.umessage.receivers

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.messaging.MmsDownloadFailure
import com.glooboo.umessage.messaging.MmsDownloadTracker
import com.glooboo.umessage.spam.DecisionReason
import com.glooboo.umessage.spam.FilterDecision
import com.glooboo.umessage.spam.mms.BlockedMmsDownloader
import com.glooboo.umessage.spam.mms.NoticeRow
import com.glooboo.umessage.spam.mms.UnknownNotice
import com.glooboo.umessage.testing.FakeMmsProvider
import com.glooboo.umessage.testing.FakeMmsSpamStore
import com.glooboo.umessage.testing.WatchedBroadcast
import com.google.common.truth.Truth.assertThat
import com.klinker.android.send_message.MmsReceivedReceiver
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Batch D: the MMS receive path writes one diagnostic line per step and never a sender, a content location or a
 * transaction id. No behaviour is asserted here; the existing MMS tests cover that.
 */
@RunWith(AndroidJUnit4::class)
class MmsDiagnosticsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val saved = Uri.parse("content://mms/inbox/42")

    private val location = "http://mmsc.example.com/msg/secret"

    @Before
    fun setUp() {
        Diag.installForTest(folder.newFolder(), now = { NOW })
        MmsPushDownload.clearStarted()
    }

    private fun download(
        duplicate: Boolean = false,
        persist: () -> Uri? = { saved },
    ) = MmsPushDownload(
        isDuplicate = { _, _ -> duplicate },
        persist = { _, _, _, _ -> persist() },
        lookup = { _, _ -> location to "T-SECRET" },
        start = { _, _, _, _, _ -> },
        onStartFailed = { _, _, _, _ -> },
        tracker = MmsDownloadTracker(),
    )

    private fun pushIntent(data: ByteArray = notificationInd("+15550001234", "T-SECRET"), subscriptionId: Int = 1) =
        Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION)
            .setType(MmsPushDownload.MMS_MIME_TYPE)
            .putExtra("data", data)
            .putExtra("subscription", subscriptionId)

    @Test
    fun aPushIsParsedAndItsDownloadRequested() {
        assertThat(download().handle(app, pushIntent())).isTrue()

        val text = Diag.report()
        assertThat(text).contains(" MMS_RECEIVED ")
        assertThat(text).contains("parse=PARSED")
        assertThat(text).contains("stage=DOWNLOAD_REQUESTED")
        assertThat(text).contains("rowId=42")
    }

    @Test
    fun aRepeatedPushLogsTheSkipReason() {
        assertThat(download().handle(app, pushIntent())).isTrue()
        assertThat(download().handle(app, pushIntent())).isTrue()

        val text = Diag.report()
        assertThat(text).contains("stage=DOWNLOAD_SKIPPED")
        assertThat(text).contains("skip=ALREADY_STARTED")
    }

    @Test
    fun aBlockedDownloadResultLogsItsCode() {
        BlockedMmsDownloadReceiver.handle(
            app,
            Intent().putExtra(BlockedMmsDownloader.EXTRA_BLOCKED_ID, -1L),
            Activity.RESULT_CANCELED,
        )

        val text = Diag.report()
        assertThat(text).contains("stage=DOWNLOAD_RESULT")
        assertThat(text).contains("resultCode=0")
    }

    @Test
    fun aFailedDownloadLogsTheNotice() {
        MmsDownloadFailure(
            store = { FakeMmsSpamStore() },
            probe = { _, _ -> null },
            notify = {},
            toast = {},
            finishLibraryDownload = {},
            tracker = MmsDownloadTracker(),
            history = { _, _ -> true },
            log = { _, _, _, _, _ -> },
        ).handle(app, Intent())

        assertThat(Diag.report()).contains("stage=FAILED_NOTICE")
    }

    @Test
    fun aSweepLogsItsCount() {
        val provider = FakeMmsProvider.install()
        val store = FakeMmsSpamStore()
        val sender = "+15550001234"
        val lost = provider.addNotice(
            sender,
            transactionId = "T-old",
            location = "http://mmsc.example.com/msg/old",
            dateSeconds = (NOW - 10 * 60 * 1000L) / 1000,
        )
        store.notices[lost] = NoticeRow(FakeMmsSpamStore.NO_CHAT, sender)

        MmsDownloadFailure(
            store = { store },
            probe = { _, _ -> FilterDecision.Allow(DecisionReason.CONTACT) },
            notify = {},
            toast = {},
            finishLibraryDownload = {},
            tracker = MmsDownloadTracker(),
            history = { _, _ -> true },
            log = { _, _, _, _, _ -> },
            wroteTo = { _, _ -> false },
            unknownNotice = { UnknownNotice { _, _, _, _ -> } },
        ).sweep(app, NOW)

        val text = Diag.report()
        assertThat(text).contains("stage=SWEEP")
        assertThat(text).contains("count=1")
    }

    @Test
    fun resultsLogTheCodeReadBeforeGoAsync() {
        val mms = MmsReceiver()
        val mmsBroadcast = WatchedBroadcast.attachTo(mms, resultCode = 7)
        val intent = Intent(app, MmsReceiver::class.java)
            .putExtra(MmsReceivedReceiver.EXTRA_FILE_PATH, File(app.cacheDir, "missing.dat").path)
            .putExtra(MmsReceivedReceiver.SUBSCRIPTION_ID, 1)
        mms.onReceive(app, intent)
        assertThat(mmsBroadcast.awaitFinished()).isTrue()

        val blocked = BlockedMmsDownloadReceiver()
        val blockedBroadcast = WatchedBroadcast.attachTo(blocked, resultCode = 7)
        blocked.onReceive(app, Intent().putExtra(BlockedMmsDownloader.EXTRA_BLOCKED_ID, -1L))
        assertThat(blockedBroadcast.awaitFinished()).isTrue()

        val failed = Diag.report().lines().single {
            it.contains("stage=FAILED_NOTICE") && field(it, "resultCode") == "7"
        }
        assertThat(field(failed, "resultCode")).isEqualTo("7")
        val result = Diag.report().lines().single { it.contains("stage=DOWNLOAD_RESULT") }
        assertThat(field(result, "resultCode")).isEqualTo("7")
    }

    @Test
    fun aSweepWithNothingLostLogsNoSweepLine() {
        FakeMmsProvider.install()

        MmsDownloadFailure(
            store = { FakeMmsSpamStore() },
            probe = { _, _ -> FilterDecision.Allow(DecisionReason.CONTACT) },
            notify = {},
            toast = {},
            finishLibraryDownload = {},
            tracker = MmsDownloadTracker(),
            history = { _, _ -> true },
            log = { _, _, _, _, _ -> },
            wroteTo = { _, _ -> false },
            unknownNotice = { UnknownNotice { _, _, _, _ -> } },
        ).sweep(app, NOW)

        assertThat(Diag.report()).doesNotContain("stage=SWEEP")
    }

    @Test
    fun theSenderTagIsNullWhenLoggingIsOff() {
        Diag.setEnabled(false)

        assertThat(mmsSenderTag("+15550001234")).isNull()
    }

    @Test
    fun theLogHoldsNoUrlOrTransactionId() {
        download().handle(app, pushIntent(notificationInd("+15550001234", "T-SECRET")))

        val text = Diag.report()
        assertThat(text).doesNotContain("mmsc.example.com")
        assertThat(text).doesNotContain("T-SECRET")
        assertThat(text).doesNotContain("+15550001234")
    }

    private fun field(line: String, key: String): String? =
        line.split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')

    /** A hand-built WSP m-notification-ind, as the carrier sends it in a WAP push. */
    private fun notificationInd(from: String, transactionId: String): ByteArray {
        val o = ByteArrayOutputStream()
        fun bytes(vararg b: Int) = b.forEach { o.write(it) }
        fun text(s: String) {
            o.write(s.toByteArray(Charsets.ISO_8859_1)); o.write(0)
        }
        bytes(0x8C, 0x82)
        bytes(0x98); text(transactionId)
        bytes(0x8D, 0x90)
        val enc = from.toByteArray(Charsets.ISO_8859_1)
        bytes(0x89, enc.size + 2, 0x80); o.write(enc); o.write(0)
        bytes(0x8A, 0x80)
        bytes(0x8E, 0x02, 0x04, 0x00)
        bytes(0x88, 0x04, 0x81, 0x02, 0xFF, 0xFF)
        bytes(0x83); text(location)
        return o.toByteArray()
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
    }
}
