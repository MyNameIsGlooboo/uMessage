package com.glooboo.umessage.diag

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.glooboo.umessage.receivers.SmsReceiver
import com.glooboo.umessage.spam.BlockedMessage
import com.glooboo.umessage.spam.DecisionReason
import com.glooboo.umessage.spam.FilterDecision
import com.glooboo.umessage.spam.IncomingMessage
import com.glooboo.umessage.spam.ListKind
import com.glooboo.umessage.spam.RuleType
import com.glooboo.umessage.spam.SpamRule
import com.glooboo.umessage.spam.UMessage
import com.glooboo.umessage.spam.data.DefaultSpamRepository
import com.glooboo.umessage.spam.data.IncomingSmsProcessor
import com.glooboo.umessage.spam.data.PendingSmsEntity
import com.glooboo.umessage.spam.data.PendingSmsPolicy
import com.glooboo.umessage.spam.data.PendingSmsQueue
import com.glooboo.umessage.spam.data.SpamDatabase
import com.glooboo.umessage.spam.data.SpamPlatform
import com.glooboo.umessage.spam.data.SpamRuleEntity
import com.glooboo.umessage.spam.data.SpamSettingsStore
import com.glooboo.umessage.spam.engine.ContactChecker
import com.glooboo.umessage.spam.engine.DefaultSpamFilter
import com.glooboo.umessage.spam.engine.NumberNormalizer
import com.glooboo.umessage.spam.engine.SpamEngine
import com.glooboo.umessage.testing.FakeTelephonyProvider
import com.glooboo.umessage.testing.SmsPdus
import com.glooboo.umessage.testing.SpamTestWiring
import com.google.common.truth.Truth.assertThat
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Batch C: the receive, pending, spam and OTP lines. They hold numbers, flags and fixed names only; the sender is a
 * local tag and never the address or the text.
 */
@RunWith(AndroidJUnit4::class)
class DiagSmsReceiveTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var telephony: FakeTelephonyProvider
    private lateinit var spamDb: SpamDatabase

    @Before
    fun setUp() {
        Diag.installForTest(folder.newFolder())
        telephony = FakeTelephonyProvider.install()
        spamDb = SpamTestWiring.freshSpamDatabase(context)
        SpamTestWiring.resetPendingLeases()
        UMessage.log(context).clear()
        SpamTestWiring.installFilter { FilterDecision.Allow(DecisionReason.NO_MATCH) }
    }

    @After
    fun tearDown() {
        SpamTestWiring.uninstall()
        SpamTestWiring.clearSpamDatabase()
    }

    @Test
    fun aSavedSmsRecordsItsRowIdAndALocalSenderTag() {
        receive("+15550001234", "Hello there")

        val receipt = lines("SMS_RECEIVED").single()
        assertThat(field(receipt, "parts")).isEqualTo("1")
        assertThat(field(receipt, "subscriptionId")).isEqualTo("1")
        assertThat(field(receipt, "save")).isEqualTo("SAVED")
        assertThat(field(receipt, "savedRowId")).isEqualTo(telephony.smsRows().single()["_id"].toString())
        assertThat(field(receipt, "queuedId")!!.toLong()).isGreaterThan(0L)
        assertThat(field(receipt, "sender")).matches("[0-9a-f]{6}")
        assertThat(field(receipt, "retried")).isEqualTo("0")
        assertThat(field(receipt, "lost")).isEqualTo("0")
        assertThat(field(receipt, "powerSave")).isNotNull()
        assertThat(field(receipt, "deviceIdle")).isNotNull()
        assertThat(Diag.report()).doesNotContain("+15550001234")
    }

    @Test
    fun aFailedSaveIsQueuedWithARetry() {
        telephony.failInserts = true

        receive("+15550001234", "Hello there")

        val receipt = lines("SMS_RECEIVED").single()
        assertThat(field(receipt, "save")).isEqualTo("QUEUED")
        assertThat(field(receipt, "retried")).isEqualTo("1")
        assertThat(field(receipt, "lost")).isEqualTo("0")
        assertThat(telephony.smsRows()).isEmpty()
        assertThat(spamDb.spamDao().getPending()).hasSize(1)
    }

    @Test
    fun theSmscLagIsRecordedSignedBeforeTheClamp() {
        val before = System.currentTimeMillis()
        receive("+15550001234", "Hello there")
        val after = System.currentTimeMillis()

        val receipt = lines("SMS_RECEIVED").single()
        assertThat(field(receipt, "smscTimeUsable")).isEqualTo("1")
        val lag = field(receipt, "arrivalMinusSmscMs")!!.toLong()
        assertThat(lag).isAtLeast(before - SMSC_TIME)
        assertThat(lag).isAtMost(after - SMSC_TIME)
    }

    @Test
    fun aReplayedPendingRowRecordsItsStageAndAge() {
        val now = System.currentTimeMillis()
        val row = pendingRow(createdAt = now - PendingSmsPolicy.GRACE_MS)
        val queuedId = spamDb.spamDao().insertPending(row)

        PendingSmsQueue.replay(context, now)

        val replay = lines("SMS_PENDING").first { field(it, "stage") == "REPLAYED" }
        assertThat(field(replay, "queuedId")).isEqualTo(queuedId.toString())
        assertThat(field(replay, "ageMs")!!.toLong()).isAtLeast(PendingSmsPolicy.GRACE_MS)
        assertThat(telephony.smsRows().map { it["body"] }).containsExactly(row.body)
    }

    @Test
    fun aSpamDecisionLineHoldsNoSenderAndNoRuleLabel() {
        val ruleId = installBlockingRule(note = LABEL)

        SpamEngine.judge(context, IncomingMessage(SENDER, "Buy cheap now", 1))

        val line = lines("SPAM_DECISION").first { field(it, "ruleId") == ruleId.toString() }
        assertThat(field(line, "allowed")).isEqualTo("0")
        assertThat(field(line, "reason")).isEqualTo("BLOCK_RULE")
        assertThat(field(line, "source")).isEqualTo("SMS")
        assertThat(Diag.report()).doesNotContain(SENDER)
        assertThat(Diag.report()).doesNotContain(LABEL)
    }

    @Test
    fun theNumericRuleIdIsLogged() {
        val ruleId = installBlockingRule(note = LABEL)

        SpamEngine.judge(context, IncomingMessage(SENDER, "Buy cheap now", 1))

        val line = lines("SPAM_DECISION").first { field(it, "reason") == "BLOCK_RULE" }
        assertThat(field(line, "ruleId")).isEqualTo(ruleId.toString())
    }

    @Test
    fun aCodeIsRecordedAsACode() {
        IncomingSmsProcessor.notifyContextFor(context, entity("Your verification code is 482915"), null)

        val line = lines("OTP").single()
        assertThat(field(line, "found")).isEqualTo("1")
        assertThat(field(line, "kind")).isEqualTo("CODE")
        assertThat(field(line, "rowId")).isEqualTo("0")
        assertThat(field(line, "mms")).isEqualTo("0")
    }

    @Test
    fun aTextWithoutACodeIsRecordedAsNoMatch() {
        IncomingSmsProcessor.notifyContextFor(context, entity("Hello there"), null)

        val line = lines("OTP").single()
        assertThat(field(line, "found")).isEqualTo("0")
        assertThat(field(line, "kind")).isEqualTo("NO_MATCH")
    }

    @Test
    fun aBrokenLogStoreDoesNotChangeDelivery() {
        val notADirectory = folder.newFile("diag-not-a-directory")
        Diag.installForTest(notADirectory)

        receive("+15550001234", "Hello there")

        assertThat(telephony.smsRows().map { it["body"] }).containsExactly("Hello there")
        assertThat(Diag.report()).isEmpty()
    }

    private fun receive(sender: String, body: String) {
        SmsReceiver().handle(context, SmsPdus.deliverIntent(SmsPdus.deliverPdu(sender, body)))
    }

    private fun lines(event: String): List<String> =
        Diag.report().lines().filter { it.split(' ').getOrNull(1) == event }

    private fun field(line: String, key: String): String? =
        line.split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')

    private fun pendingRow(createdAt: Long) = PendingSmsEntity(
        address = SENDER,
        subject = "",
        body = "left behind",
        date = createdAt,
        subscriptionId = 1,
        status = -1,
        createdAt = createdAt,
    )

    private fun entity(body: String) = PendingSmsEntity(
        address = SENDER,
        subject = "",
        body = body,
        date = System.currentTimeMillis(),
        subscriptionId = 1,
        status = -1,
        createdAt = System.currentTimeMillis(),
    )

    private fun installBlockingRule(note: String): Long {
        val platform = object : SpamPlatform {
            override fun notifyBlocked(message: BlockedMessage) = Unit
            override fun deliverRestored(pending: PendingSmsEntity): Long? = null
            override fun deliverRestoredMms(message: BlockedMessage): Long? = null
            override fun removeRestored(id: Long, isMms: Boolean) = false
            override fun deleteMedia(names: Collection<String>) = Unit
            override fun sweepMedia(keep: Set<String>) = Unit
        }
        val repo = DefaultSpamRepository(platform, spamDb, SpamSettingsStore(context), NumberNormalizer { "US" })
        val filter = DefaultSpamFilter(
            rules = repo::currentRules,
            settings = repo::currentSettings,
            contacts = object : ContactChecker {
                override fun isContact(address: String) = false
            },
            normalizer = NumberNormalizer { "US" },
            groups = repo.groupMembership,
        )
        UMessage.filterFactory = { filter }
        UMessage.repositoryFactory = { repo }
        val rule = SpamRule(kind = ListKind.BLOCK, type = RuleType.NUMBER, pattern = SENDER, note = note)
        return spamDb.spamDao().insertRule(SpamRuleEntity.from(rule))
    }

    private companion object {
        const val SENDER = "+15550001234"
        const val LABEL = "label-canary"

        /** The send time of every [SmsPdus.deliverPdu] PDU: 2026-01-01 12:34:56 UTC. */
        val SMSC_TIME: Long = LocalDateTime.of(2026, 1, 1, 12, 34, 56).toInstant(ZoneOffset.UTC).toEpochMilli()
    }
}
