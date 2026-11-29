package com.glooboo.umessage.diag

import com.glooboo.umessage.helpers.NOTIFICATION_CHANNEL_ID
import com.glooboo.umessage.helpers.NotifyDelivery
import com.glooboo.umessage.helpers.NotifyLog
import com.glooboo.umessage.helpers.NotifyResult
import com.glooboo.umessage.spam.ForwardStatus
import com.glooboo.umessage.spam.data.ForwardDelivery
import com.glooboo.umessage.spam.engine.ForwardSkip
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Batch F: the one notification line per outcome, and the forwarding line without target or text. */
class DiagNotifyForwardTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val now = 1_800_000_000_000L

    private fun install() = Diag.installForTest(folder.newFolder()) { now }

    @Test
    fun postedNotificationIsLoggedWithItsChannelKind() {
        install()
        NotifyLog.record("verification_codes", 987_654_321L, NotifyResult.POSTED, delivery = NotifyDelivery(4, true))

        val line = Diag.report()
        assertThat(line).contains(" NOTIFICATION ")
        assertThat(line).contains("result=POSTED")
        assertThat(line).contains("channel=CODE")
        assertThat(line).contains("block=NONE")
        assertThat(line).contains("appEnabled=1")
        assertThat(line).doesNotContain("987654321")
    }

    @Test
    fun aMutedChatsPostSaysSo() {
        install()
        NotifyLog.record(
            "muted_conversations",
            1L,
            NotifyResult.POSTED,
            delivery = NotifyDelivery(2, true),
            block = DiagNotifyBlock.MUTED,
        )

        assertThat(Diag.report()).contains("block=MUTED")
    }

    @Test
    fun appOffIsItsOwnBlockReason() {
        install()
        NotifyLog.record(null, 1L, NotifyResult.FAILED, delivery = NotifyDelivery(4, false))

        val line = Diag.report()
        assertThat(line).contains("block=APP_OFF")
        assertThat(line).contains("appEnabled=0")
    }

    @Test
    fun aBlockedChannelIsItsOwnBlockReason() {
        install()
        NotifyLog.record(
            NOTIFICATION_CHANNEL_ID,
            1L,
            NotifyResult.POSTED,
            delivery = NotifyDelivery(NotifyDelivery.NO_CHANNEL, true),
        )

        val line = Diag.report()
        assertThat(line).contains("channel=DEFAULT")
        assertThat(line).contains("block=CHANNEL_OFF")
    }

    @Test
    fun dndIsAFlagAndItsOwnBlockReason() {
        install()
        NotifyLog.record(null, 1L, NotifyResult.POSTED, delivery = NotifyDelivery(4, true, dnd = true))

        val line = Diag.report()
        assertThat(line).contains("dnd=1")
        assertThat(line).contains("block=DND")
    }

    @Test
    fun aNotificationCarriesTheProviderRowAndMmsFlag() {
        install()
        NotifyLog.record(
            "verification_codes", 1L, NotifyResult.POSTED,
            delivery = NotifyDelivery(4, true), rowId = 42L, isMms = true,
        )

        val line = Diag.report()
        assertThat(line).contains("rowId=42")
        assertThat(line).contains("mms=1")
    }

    @Test
    fun unknownDeliveryOmitsTheAppAndPermissionSwitches() {
        install()
        NotifyLog.record(null, 1L, NotifyResult.POSTED)

        val line = Diag.report()
        assertThat(line).doesNotContain("appEnabled=")
        assertThat(line).doesNotContain("permissionGranted=")
    }

    @Test
    fun aRadioFailureCarriesTheForwardLogRowId() {
        install()
        ForwardDelivery.forwardLog(
            DiagForwardStage.RADIO_FAILED, 0L, ForwardStatus.FAILED, forwardLogId = 9L,
        )

        val line = Diag.report()
        assertThat(line).contains("stage=RADIO_FAILED")
        assertThat(line).contains("forwardLogId=9")
    }

    @Test
    fun aForwardSkipIsLoggedByItsEnum() {
        install()
        ForwardDelivery.forwardLog(
            DiagForwardStage.SKIPPED,
            7L,
            ForwardStatus.SKIPPED,
            skip = ForwardDelivery.skipOf(ForwardSkip.LOOP_SENDER),
        )

        val line = Diag.report()
        assertThat(line).contains(" FORWARD ")
        assertThat(line).contains("stage=SKIPPED")
        assertThat(line).contains("skip=LOOP_SENDER")
        assertThat(line).contains("ruleId=7")
    }

    @Test
    fun aForwardLineCarriesNoTargetOrText() {
        install()
        ForwardDelivery.forwardLog(DiagForwardStage.HANDED_OFF, 3L, ForwardStatus.SENT, attempts = 1)

        val line = Diag.report()
        assertThat(line).contains("stage=HANDED_OFF")
        assertThat(line).contains("attempts=1")
        assertThat(line).doesNotContain("+15550001234")
    }
}
