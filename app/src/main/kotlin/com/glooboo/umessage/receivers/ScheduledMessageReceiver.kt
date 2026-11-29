package com.glooboo.umessage.receivers

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Telephony
import androidx.annotation.VisibleForTesting
import androidx.core.app.AlarmManagerCompat
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.helpers.ensureBackgroundThread
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.DiagScheduledHold
import com.glooboo.umessage.diag.DiagScheduledStage
import com.glooboo.umessage.diag.DiagSendSource
import com.glooboo.umessage.diag.DiagSnapshot
import com.glooboo.umessage.extensions.config
import com.glooboo.umessage.extensions.conversationsDB
import com.glooboo.umessage.extensions.deleteScheduledMessage
import com.glooboo.umessage.extensions.getAddresses
import com.glooboo.umessage.extensions.getThreadId
import com.glooboo.umessage.extensions.messagesDB
import com.glooboo.umessage.extensions.notificationHelper
import com.glooboo.umessage.helpers.SCHEDULED_MESSAGE_ID
import com.glooboo.umessage.helpers.refreshConversations
import com.glooboo.umessage.helpers.refreshMessages
import com.glooboo.umessage.R
import com.glooboo.umessage.messaging.bookNextRepeat
import com.glooboo.umessage.messaging.canReadScheduledAttachments
import com.glooboo.umessage.messaging.unreadableScheduledAttachments
import com.glooboo.umessage.messaging.deleteScheduledRepeat
import com.glooboo.umessage.messaging.deleteScheduledAttachments
import com.glooboo.umessage.messaging.holdDiedScheduledSend
import com.glooboo.umessage.messaging.ScheduledSendClaims
import com.glooboo.umessage.messaging.scheduledAttachmentTracker
import com.glooboo.umessage.messaging.sendMessageDetailed
import com.glooboo.umessage.messaging.withUnsentOnly
import com.glooboo.umessage.models.Message
import kotlin.time.Duration.Companion.minutes

/** How a late send is counted: more than this after the scheduled time. Inexact alarms are often a few minutes off. */
internal const val SCHEDULED_LATE_AFTER_MILLIS = 5 * 60_000L

/** Whole minutes [nowMillis] is past [scheduledMillis], or null when it is not late enough to mention. */
internal fun lateMinutes(scheduledMillis: Long, nowMillis: Long): Long? {
    val late = nowMillis - scheduledMillis
    return if (late > SCHEDULED_LATE_AFTER_MILLIS) late / 60_000L else null
}

/** One diagnostic line about a scheduled message; never its text or a number. */
private fun scheduled(
    stage: DiagScheduledStage,
    messageId: Long,
    dueAt: Long,
    exact: Boolean = false,
    latenessMs: Long = 0L,
    hold: DiagScheduledHold? = null,
    error: Class<out Throwable>? = null,
): DiagEvent.ScheduledEvent = DiagEvent.ScheduledEvent(
    stage = stage,
    messageId = messageId,
    dueAt = dueAt,
    exact = exact,
    latenessMs = latenessMs,
    hold = hold,
    reason = null,
    error = error,
)

class ScheduledMessageReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakelock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "simple.messenger:scheduled.message.receiver"
        )
        wakelock.acquire(1.minutes.inWholeMilliseconds)

        val pendingResult = goAsync()
        ensureBackgroundThread {
            try {
                logAlarmReceived(context, intent)
                handleIntent(context, intent)
            } finally {
                try {
                    if (wakelock.isHeld) wakelock.release()
                } catch (_: Exception) {
                }

                pendingResult.finish()
            }
        }
    }

    private fun notifyIfLate(context: Context, message: Message, addresses: List<String>) {
        lateMinutes(message.millis(), System.currentTimeMillis())?.let { late ->
            notifySentLate(context, message, addresses, late)
        }
    }

    /** What the stored row says about a due message: found, held, gone, or unreadable. */
    private sealed interface DueLookup {
        data class Found(val message: Message) : DueLookup
        data class Held(val message: Message) : DueLookup
        data class ReadFailed(val error: Exception) : DueLookup
        data object Gone : DueLookup
    }

    /**
     * Looked up by id alone: alarms set by older builds also carry a thread id, which is stale once the message
     * moved to a temporary thread. The states stay apart so the log can say what happened: a read that failed, a
     * message already held after a failed send (it goes out only on the user's Retry) or one that is gone.
     */
    private fun dueMessage(context: Context, messageId: Long): DueLookup {
        val message = try {
            context.messagesDB.getScheduledMessageById(messageId)
        } catch (e: Exception) {
            e.printStackTrace()
            return DueLookup.ReadFailed(e)
        }
        return when {
            message == null -> DueLookup.Gone
            message.isHeldScheduled() -> DueLookup.Held(message)
            else -> DueLookup.Found(message)
        }
    }

    /** One "alarm received" line and the system snapshot, before any database read. */
    private fun logAlarmReceived(context: Context, intent: Intent) {
        runCatching {
            if (!Diag.isEnabledWithoutIo()) return@runCatching
            val messageId = intent.getLongExtra(SCHEDULED_MESSAGE_ID, 0L)
            Diag.log(scheduled(DiagScheduledStage.ALARM_RECEIVED, messageId, 0L))
            Diag.log(DiagSnapshot.snapshot(context))
        }
    }

    /** [claim] is [ScheduledSendClaims.claim]; a test puts work between the first read and the claim. */
    @VisibleForTesting
    internal fun handleIntent(
        context: Context,
        intent: Intent,
        claim: (Context, Long) -> Boolean = { c, id -> ScheduledSendClaims.claim(c, id) },
    ) {
        val messageId = intent.getLongExtra(SCHEDULED_MESSAGE_ID, 0L)
        val message = when (val lookup = dueMessage(context, messageId)) {
            is DueLookup.Found -> lookup.message
            is DueLookup.Held -> {
                Diag.log(
                    scheduled(
                        DiagScheduledStage.HELD, messageId, lookup.message.millis(),
                        hold = DiagScheduledHold.HELD,
                    ),
                )
                null
            }
            is DueLookup.ReadFailed -> {
                Diag.log(
                    scheduled(
                        DiagScheduledStage.HELD, messageId, 0L,
                        hold = DiagScheduledHold.READ_FAILED, error = lookup.error.javaClass,
                    ),
                )
                null
            }
            DueLookup.Gone -> {
                Diag.log(scheduled(DiagScheduledStage.HELD, messageId, 0L, hold = DiagScheduledHold.MESSAGE_GONE))
                null
            }
        }
        if (message == null) return

        // F3: only one sender per message. The alarm, the re-arm on app start or boot and "Send now" can all reach it
        // together; the one that claims the row sends, the others find it taken and stop.
        val claimed = try {
            claim(context, messageId)
        } catch (e: Exception) {
            e.printStackTrace()
            Diag.log(
                scheduled(
                    DiagScheduledStage.HELD, messageId, message.millis(),
                    hold = DiagScheduledHold.CLAIM_FAILED, error = e.javaClass,
                ),
            )
            return
        }
        if (!claimed) {
            Diag.log(
                scheduled(
                    DiagScheduledStage.HELD, messageId, message.millis(), hold = DiagScheduledHold.CLAIM_LOST,
                ),
            )
            return
        }
        try {
            // K1 hand-over: the row is read again after the claim. The start-up tidy may have swapped its attachments
            // to the app's own copies meanwhile, and the tracker must not write the picker uris back. A row that is
            // gone (sent or deleted meanwhile) or held sends nothing. K2-5: a read that failed leaves the claimed row
            // in the outbox, so it is held with Retry; a row that is gone or held already is left as it is.
            val claimedMessage = when (val lookup = dueMessage(context, messageId)) {
                is DueLookup.Found -> lookup.message
                is DueLookup.Held -> {
                    Diag.log(
                        scheduled(
                            DiagScheduledStage.HELD, messageId, lookup.message.millis(),
                            hold = DiagScheduledHold.HELD,
                        ),
                    )
                    null
                }
                is DueLookup.ReadFailed -> {
                    Diag.log(
                        scheduled(
                            DiagScheduledStage.HELD, messageId, 0L,
                            hold = DiagScheduledHold.READ_FAILED, error = lookup.error.javaClass,
                        ),
                    )
                    null
                }
                DueLookup.Gone -> {
                    Diag.log(
                        scheduled(
                            DiagScheduledStage.HELD, messageId, message.millis(),
                            hold = DiagScheduledHold.MESSAGE_GONE,
                        ),
                    )
                    null
                }
            }
            if (claimedMessage == null) {
                context.holdDiedScheduledSend(message)
                refreshMessages()
                return
            }
            sendClaimed(context, claimedMessage)
        } finally {
            ScheduledSendClaims.release(messageId)
        }
    }

    private fun sendClaimed(context: Context, message: Message) {
        val messageId = message.id
        val addresses = message.participants.getAddresses()
        val attachments = message.attachment?.attachments ?: emptyList()
        val now = System.currentTimeMillis()
        val lateMillis = (now - message.millis()).coerceAtLeast(0L)
        val exact = runCatching { messageId.toString() !in context.config.inexactScheduledMessages }
            .getOrDefault(false)
        Diag.log(
            scheduled(
                DiagScheduledStage.FIRED, messageId, message.millis(), exact = exact,
                latenessMs = lateMillis,
            ),
        )

        var notified = false
        fun notifyOnce() {
            if (!notified) {
                notified = true
                notifyNotSent(context, message, addresses)
            }
        }

        if (!context.canReadScheduledAttachments(message)) {
            // Scheduled before the app kept its own copy: the picker's permission expired or the file is gone.
            // Sending it would go out without the photo, so it is held and the user is told why.
            hold(context, messageId)
            Diag.log(
                scheduled(
                    DiagScheduledStage.HELD, messageId, message.millis(), exact = exact,
                    hold = DiagScheduledHold.ATTACHMENT_MISSING,
                ),
            )
            notifyNotSent(
                context, message, addresses, attachmentMissing = true,
                missingNames = context.unreadableScheduledAttachments(message).map { it.filename },
            )
            refreshMessages()
            return
        }

        try {
            // Send right here on the worker, inside the goAsync window and wakelock. The scheduled row is the only
            // copy of the message, so it is deleted only once the message is in the telephony provider.
            var failureKnown = false
            val outcome = context.sendMessageDetailed(
                message.body, addresses, message.subscriptionId, attachments, onFailure = { failureKnown = true },
                onAttachmentHandedOff = context.scheduledAttachmentTracker(message),
                source = DiagSendSource.SCHEDULED,
                scheduledId = messageId,
            )
            val handedOff = outcome.handedOff
            if (outcome.partlySent) {
                // Some pictures went out and some did not. The held row keeps only what was not sent, so the
                // user's Retry does not send the same pictures twice; the notification says so.
                runCatching { context.messagesDB.insertOrUpdate(message.withUnsentOnly(outcome)) }
                notified = true
                notifyNotSent(context, message, addresses, partlySent = true)
            } else if (failureKnown) {
                notifyOnce()
            }
            if (!handedOff) {
                // The scheduled row stays, so the message is not lost, but held: it goes out only on the user's
                // Retry, never again by itself.
                hold(context, messageId)
                Diag.log(
                    scheduled(
                        DiagScheduledStage.HELD, messageId, message.millis(), exact = exact,
                        latenessMs = lateMillis, hold = DiagScheduledHold.HELD,
                    ),
                )
                refreshMessages()
                return
            }

            // The message is in the provider now. Hold the row before the cleanup below: if the process dies in
            // between, the row is skipped on the next re-arm instead of being sent a second time.
            hold(context, messageId)

            // A failure already has its "not sent" notification; "sent late" is only for messages that went out.
            if (!notified) notifyIfLate(context, message, addresses)

            // A repeating message books its next copy only now that this one went out; the copy gets its own
            // attachment files, so this runs before they are deleted. A message that failed on the radio is kept as
            // failed in its thread, and its repeat pauses with it.
            if (!notified) runCatching { context.bookNextRepeat(message) }
            context.deleteScheduledRepeat(messageId)

            // delete temporary conversation and message as it's already persisted to the telephony db now
            context.deleteScheduledMessage(messageId)
            // The attachments were read into the outgoing message, so the private copies are no longer needed.
            context.deleteScheduledAttachments(messageId)
            context.conversationsDB.deleteThreadId(messageId)
            refreshMessages()
            refreshConversations()
            Diag.log(
                scheduled(
                    if (lateMinutes(message.millis(), now) != null) {
                        DiagScheduledStage.SENT_LATE
                    } else {
                        DiagScheduledStage.SENT
                    },
                    messageId, message.millis(), exact = exact, latenessMs = lateMillis,
                ),
            )
        } catch (e: Exception) {
            hold(context, messageId) // no-op if the row was already handed off and deleted
            notifyOnce()
            context.showErrorToast(e)
            Diag.log(
                scheduled(
                    DiagScheduledStage.FAILED, messageId, message.millis(), exact = exact,
                    latenessMs = lateMillis, error = e.javaClass,
                ),
            )
        } catch (e: Error) {
            hold(context, messageId)
            notifyOnce()
            context.showErrorToast(
                e.localizedMessage ?: context.getString(org.fossify.commons.R.string.unknown_error_occurred)
            )
            Diag.log(
                scheduled(
                    DiagScheduledStage.FAILED, messageId, message.millis(), exact = exact,
                    latenessMs = lateMillis, error = e.javaClass,
                ),
            )
        }
    }

    /**
     * Marks a scheduled message that could not be sent as failed. rescheduleAllScheduledMessages skips failed ones,
     * so it is never sent again on app start, boot or a time change, only when the user retries it.
     */
    private fun hold(context: Context, messageId: Long) {
        runCatching { context.messagesDB.updateScheduledType(messageId, Telephony.Sms.MESSAGE_TYPE_FAILED) }
    }

    /**
     * RM-27: a message that went out well after its time (no exact alarm access, or the phone was off or dozing) says
     * so, and why, instead of leaving the user to wonder.
     */
    private fun notifySentLate(context: Context, message: Message, addresses: List<String>, lateMinutes: Long) {
        val recipientName = message.participants.joinToString {
            it.name.ifBlank { it.phoneNumbers.firstOrNull()?.normalizedNumber.orEmpty() }
        }
        val threadId = context.getThreadId(addresses.toSet()).takeIf { it != 0L } ?: message.threadId
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exactAllowed = runCatching { AlarmManagerCompat.canScheduleExactAlarms(alarmManager) }.getOrDefault(true)
        runCatching {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    context.notificationHelper.showScheduledSentLateNotification(
                        recipientName, threadId, lateMinutes, exactAllowed
                    )
                }
            }
        }
    }

    /**
     * A scheduled message fires from an alarm, usually while the app is closed, where a toast is never seen. So a
     * failed one always gets a "not sent" notification. It opens the real conversation with [addresses]: a message
     * scheduled in a new conversation lives in a temporary thread that is gone once it was handed off.
     */
    private fun notifyNotSent(
        context: Context, message: Message, addresses: List<String>, attachmentMissing: Boolean = false,
        partlySent: Boolean = false, missingNames: List<String> = emptyList(),
    ) {
        val recipientName = message.participants.joinToString {
            it.name.ifBlank { it.phoneNumbers.firstOrNull()?.normalizedNumber.orEmpty() }
        }
        // A held message stays in its own thread (a temporary one for a new conversation), where Retry is.
        val threadId = if (attachmentMissing) {
            message.threadId
        } else {
            context.getThreadId(addresses.toSet()).takeIf { it != 0L } ?: message.threadId
        }
        val reason = when {
            attachmentMissing -> missingAttachmentReason(context, recipientName, missingNames)
            partlySent -> context.getString(R.string.scheduled_partly_sent, recipientName)
            else -> null
        }
        runCatching {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    context.notificationHelper.showSendingFailedNotification(
                        recipientName, threadId, reason, automatic = true
                    )
                }
            }
        }
    }

    /** The "attachment can no longer be opened" text; it names the files (up to three) when their names are known. */
    private fun missingAttachmentReason(context: Context, recipientName: String, names: List<String>): String {
        val shown = names.filter { it.isNotBlank() }.take(MAX_NAMED_FILES)
        if (shown.isEmpty()) return context.getString(R.string.scheduled_attachment_missing, recipientName)
        return context.getString(R.string.scheduled_attachment_missing_named, recipientName, shown.joinToString())
    }

    private companion object {
        const val MAX_NAMED_FILES = 3
    }
}
