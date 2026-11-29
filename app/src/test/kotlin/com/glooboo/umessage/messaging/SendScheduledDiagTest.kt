package com.glooboo.umessage.messaging

import android.app.Activity
import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.extensions.getMessagesDB
import com.glooboo.umessage.extensions.messagesDB
import com.glooboo.umessage.helpers.SCHEDULED_MESSAGE_ID
import com.glooboo.umessage.models.Message
import com.glooboo.umessage.receivers.MmsSentReceiver
import com.glooboo.umessage.receivers.RescheduleAlarmsReceiver
import com.glooboo.umessage.receivers.ScheduledMessageReceiver
import com.glooboo.umessage.testing.FakeMessageStore
import com.glooboo.umessage.testing.FakeSmsMmsProvider
import com.glooboo.umessage.testing.ShadowRecordingSmsManager
import com.glooboo.umessage.testing.WatchedBroadcast
import com.glooboo.umessage.testing.joinAppBackgroundThreads
import com.glooboo.umessage.testing.offMainThread
import com.glooboo.umessage.testing.resetSharedMessagesDatabase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.fossify.commons.models.PhoneNumber
import org.fossify.commons.models.SimpleContact
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper

/** Batch E: the send and scheduled lines reach the log with the values the plan names, and no text or number. */
@RunWith(AndroidJUnit4::class)
class SendScheduledDiagTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val day = 24 * 60 * 60_000L

    @Before
    fun setUp() {
        resetSharedMessagesDatabase()
        Diag.installForTest(folder.newFolder())
        ShadowRecordingSmsManager.reset()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        ShadowAlarmManager.reset()
        resetSharedMessagesDatabase()
    }

    private fun report() = Diag.report()

    private fun message(id: Long, dueMillis: Long, type: Int = Telephony.Sms.MESSAGE_TYPE_QUEUED) = Message(
        id = id, body = "Take the pill", type = type, status = Telephony.Sms.STATUS_NONE,
        participants = arrayListOf(
            SimpleContact(
                1, 1, "Sara", "",
                arrayListOf(PhoneNumber("+15550001234", 0, "", "+15550001234")), ArrayList(), ArrayList(),
            )
        ),
        date = (dueMillis / 1000).toInt(), read = false, threadId = id, isMMS = false, attachment = null,
        senderPhoneNumber = "", senderName = "", senderPhotoUri = "", subscriptionId = -1, isScheduled = true,
    )

    private fun fire(messageId: Long) {
        val intent = Intent().putExtra(SCHEDULED_MESSAGE_ID, messageId)
        offMainThread { ScheduledMessageReceiver().handleIntent(app, intent) }
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun aSendLogsItsPartCountAndSource() {
        FakeMessageStore.install()

        app.sendMessageDetailed("a".repeat(161), listOf("+15550001234"), null, emptyList())

        assertThat(report()).contains("SEND kind=SMS source=COMPOSER parts=2 recipients=1")
    }

    @Test
    fun anImmediateSendFailureLogsItsErrorCodeAndClass() {
        FakeMessageStore.install()

        val outcome = app.sendMessageDetailed("Hello", listOf(""), null, emptyList())

        assertThat(outcome.handedOff).isFalse()
        val line = report().lines().single { it.contains(" SEND ") }
        assertThat(line).contains("handedOff=0")
        assertThat(line).contains("errorCode=-1")
        assertThat(line).contains("error=com.glooboo.umessage.messaging.SmsException")
    }

    @Test
    fun aStaleOutboxChangeLogsItsCount() {
        FakeSmsMmsProvider.installSms()
        app.contentResolver.insert(
            Telephony.Sms.CONTENT_URI,
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, "stuck")
                put(Telephony.Sms.BODY, "Call me when you land")
                put(Telephony.Sms.DATE, System.currentTimeMillis() - STALE_OUTBOX_AGE_MILLIS - 1_000L)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
            },
        )

        offMainThread { app.failStaleOutboxMessages() }

        assertThat(report()).contains("STALE_OUTBOX kind=SMS count=1")
    }

    @Test
    fun anExactAlarmIsLoggedAsExact() {
        val exact = app.scheduleMessage(message(5001L, System.currentTimeMillis() + day), warnIfInexact = false)

        assertThat(exact).isTrue()
        assertThat(report()).contains("SCHEDULED stage=BOOKED messageId=5001")
        assertThat(report()).contains("exact=1")
        assertThat(report()).contains(" SNAPSHOT ")
    }

    @Test
    fun anInexactFallbackIsLoggedAsInexact() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        val exact = app.scheduleMessage(message(5002L, System.currentTimeMillis() + day), warnIfInexact = false)

        assertThat(exact).isFalse()
        assertThat(report()).contains("SCHEDULED stage=BOOKED messageId=5002")
        assertThat(report()).contains("exact=0")
        assertThat(report()).contains("reason=INEXACT")
    }

    @Test
    fun aScheduledMessageThatFiresLateLogsItsLateness() {
        FakeSmsMmsProvider.installSms()
        offMainThread { app.messagesDB.insertOrUpdate(message(5003L, System.currentTimeMillis() - 14 * 60_000L)) }

        fire(5003L)

        assertThat(report()).contains("SCHEDULED stage=FIRED messageId=5003")
        assertThat(report()).contains("SCHEDULED stage=SENT_LATE messageId=5003")
    }

    @Test
    fun aRepeatRearmIsLogged() {
        FakeSmsMmsProvider.installSms()
        val due = System.currentTimeMillis() - 30_000L
        offMainThread {
            app.messagesDB.insertOrUpdate(message(5004L, due))
            runBlocking {
                app.getMessagesDB().ScheduledRepeatsDao()
                    .insertOrUpdate(newScheduledRepeat(5004L, RepeatRule.DAILY, RepeatCalendar.GREGORIAN, due))
            }
        }

        fire(5004L)

        assertThat(report()).contains("SCHEDULED stage=REARMED")
        assertThat(report()).contains("reason=REPEAT")
    }

    @Test
    fun aScheduledSendNamesItsSourceAndScheduledId() {
        FakeSmsMmsProvider.installSms()
        offMainThread { app.messagesDB.insertOrUpdate(message(5005L, System.currentTimeMillis() - 30_000L)) }

        fire(5005L)

        assertThat(report()).contains("SEND kind=SMS source=SCHEDULED")
        assertThat(report()).contains("scheduledId=5005")
    }

    @Test
    fun anAlarmIsLoggedBeforeTheReadWithASystemSnapshot() {
        FakeSmsMmsProvider.installSms()
        offMainThread { app.messagesDB.insertOrUpdate(message(5006L, System.currentTimeMillis() - 30_000L)) }
        val receiver = ScheduledMessageReceiver()
        val broadcast = WatchedBroadcast.attachTo(receiver)

        receiver.onReceive(app, Intent().putExtra(SCHEDULED_MESSAGE_ID, 5006L))

        assertThat(broadcast.awaitFinished()).isTrue()
        joinAppBackgroundThreads()
        assertThat(report()).contains("SCHEDULED stage=ALARM_RECEIVED messageId=5006")
        assertThat(report()).contains(" SNAPSHOT ")
        assertThat(report()).contains("deviceIdle=")
    }

    @Test
    fun aHeldMessageAndAGoneMessageHaveDifferentHolds() {
        offMainThread {
            app.messagesDB.insertOrUpdate(
                message(5007L, System.currentTimeMillis() - 30_000L, type = Telephony.Sms.MESSAGE_TYPE_FAILED),
            )
        }

        fire(5007L)
        fire(5008L)

        assertThat(report()).contains("stage=HELD messageId=5007")
        assertThat(report()).contains("hold=HELD")
        assertThat(report()).contains("stage=HELD messageId=5008")
        assertThat(report()).contains("hold=MESSAGE_GONE")
    }

    @Test
    fun aLostClaimAndAClaimFailureHaveDifferentHolds() {
        FakeSmsMmsProvider.installSms()
        offMainThread { app.messagesDB.insertOrUpdate(message(5009L, System.currentTimeMillis() - 30_000L)) }
        offMainThread { ScheduledSendClaims.claim(app, 5009L) }
        try {
            fire(5009L)
        } finally {
            ScheduledSendClaims.release(5009L)
        }

        offMainThread { app.messagesDB.insertOrUpdate(message(5010L, System.currentTimeMillis() - 30_000L)) }
        offMainThread {
            ScheduledMessageReceiver().handleIntent(app, Intent().putExtra(SCHEDULED_MESSAGE_ID, 5010L)) { _, _ ->
                error("claim broke")
            }
        }

        assertThat(report()).contains("hold=CLAIM_LOST")
        assertThat(report()).contains("hold=CLAIM_FAILED")
    }

    @Test
    fun aPackageReplaceHasItsOwnReason() {
        val receiver = RescheduleAlarmsReceiver()
        val broadcast = WatchedBroadcast.attachTo(receiver)

        receiver.onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))

        assertThat(broadcast.awaitFinished()).isTrue()
        assertThat(report()).contains("stage=REARMED")
        assertThat(report()).contains("reason=PACKAGE_REPLACED")
    }

    @Test
    fun aSentReportLogsItsResultCode() {
        MmsSentReceiver().updateAndroidDatabase(app, Intent(), Activity.RESULT_OK)

        assertThat(report()).contains("SEND_REPORT kind=MMS report=SENT")
        assertThat(report()).contains("resultCode=-1")
    }
}
