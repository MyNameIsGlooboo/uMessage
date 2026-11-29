package com.glooboo.umessage.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsMessage
import android.util.Log
import org.fossify.commons.helpers.ensureBackgroundThread
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.DiagSaveOutcome
import com.glooboo.umessage.diag.DiagSnapshot
import com.glooboo.umessage.diag.SlowOp
import com.glooboo.umessage.helpers.DailyChecks
import com.glooboo.umessage.messaging.IncomingDateSent
import com.glooboo.umessage.spam.FirstRun
import com.glooboo.umessage.spam.SpamLogEntry
import com.glooboo.umessage.spam.UMessage
import com.glooboo.umessage.spam.data.IncomingSmsProcessor
import com.glooboo.umessage.spam.data.PendingSmsEntity
import com.glooboo.umessage.spam.data.PendingSmsQueue
import com.glooboo.umessage.spam.engine.SpamEngine
import java.util.concurrent.TimeUnit

class SmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext

        try {
            ensureBackgroundThread {
                try {
                    handle(appContext, intent, housekeeping = false)
                } catch (t: Throwable) {
                    // never let an exception kill the process or swallow a message
                    Log.e(TAG, "Incoming SMS handling failed", t)
                } finally {
                    runCatching { pending.finish() }
                }
                // After the broadcast is released: the SMS is stored, this only tidies up (B20).
                runCatching { housekeeping(appContext) }
            }
        } catch (t: Throwable) {
            runCatching { handle(appContext, intent) }
            runCatching { pending.finish() }
        }
    }

    /** Blocking: stores the SMS in [intent] (blocked or inbox), or leaves it queued with a retry booked. */
    internal fun handle(appContext: Context, intent: Intent, housekeeping: Boolean = true) {
        val startedAt = System.nanoTime()
        val subscriptionId = intent.receivingSubscriptionId()
        val parts = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        } catch (t: Throwable) {
            logIssue(appContext, UNKNOWN_SENDER, "UNREADABLE_PDU_" + t.javaClass.simpleName, subscriptionId)
            Log.e(TAG, "Incoming SMS could not be parsed", t)
            logUnstored(appContext, subscriptionId, startedAt)
            return
        }?.filterNotNull()
        if (parts.isNullOrEmpty()) {
            logIssue(appContext, UNKNOWN_SENDER, "NO_PDU", subscriptionId)
            logUnstored(appContext, subscriptionId, startedAt)
            return
        }

        val arrival = System.currentTimeMillis()
        val message = toPendingMessage(parts, subscriptionId, arrival)
        val smsc = runCatching { parts.last().timestampMillis }.getOrDefault(0L)
        if (message.address == UNKNOWN_SENDER) {
            // Some carrier and service messages carry no sender. Keep them (under a placeholder sender) instead of
            // dropping them: they go through the filter and land in the inbox or in Blocked like any other SMS.
            logIssue(appContext, UNKNOWN_SENDER, "NO_SENDER", message.subscriptionId)
        }

        // Write-ahead: the row survives a process kill and is replayed on the next start.
        val pendingId = PendingSmsQueue.add(appContext, message)
        // The carrier's own send time goes into date_sent (I16).
        val dateSent = runCatching { parts.last().timestampMillis }.getOrDefault(0L)
        var save = DiagSaveOutcome.SAVED
        var savedRowId = 0L
        var retried = false
        var lost = false
        var firstError: Class<out Throwable>? = null
        try {
            savedRowId = IncomingDateSent.during(dateSent) {
                Diag.timed(SlowOp.RECEIVE_SMS) { IncomingSmsProcessor.process(appContext, message) }
            }
            PendingSmsQueue.done(appContext, pendingId)
        } catch (t: Throwable) {
            val failed = onSaveFailed(appContext, message, pendingId, t)
            save = failed.save
            savedRowId = failed.savedRowId
            firstError = failed.error ?: t.javaClass
            retried = save == DiagSaveOutcome.QUEUED
            lost = save == DiagSaveOutcome.LOST
        }
        logReceipt(
            appContext, parts.size, message.subscriptionId, message.address, message.date, smsc, pendingId, save,
            savedRowId, startedAt, retried, lost, firstError,
        )
        if (housekeeping) housekeeping(appContext)
    }

    /** Replays queued messages and runs the purge and daily checks; not part of storing the SMS (B20). */
    internal fun housekeeping(appContext: Context) {
        PendingSmsQueue.replay(appContext)
        // Provider truth (3.5): clean-ups wait until the first sort is published and no pass works, as at app start.
        val cleanUps = runCatching { FirstRun.state(appContext).value.allowsFullSort }.getOrDefault(false)
        if (!cleanUps) return
        SpamEngine.purgeExpired(appContext)
        DailyChecks.runIfDue(appContext)
    }

    /**
     * The SMS could not be stored anywhere (provider and Blocked both failed). It must not stay invisible until the
     * next SMS: keep it queued and book a retry.
     */
    private fun onSaveFailed(
        context: Context,
        message: PendingSmsEntity,
        pendingId: Long,
        error: Throwable,
    ): SaveResult {
        Log.e(TAG, "Incoming SMS could not be saved; retrying later", error)
        logIssue(context, message.address, "SAVE_FAILED_" + error.javaClass.simpleName, message.subscriptionId)
        var queuedId = pendingId
        if (queuedId == 0L) {
            // The first queue write failed too. Try once more so the retry has something to replay.
            queuedId = PendingSmsQueue.add(context, message)
        }
        if (queuedId == 0L) {
            // Neither the inbox nor the queue took it: one last direct attempt before giving up.
            val saved = runCatching { IncomingSmsProcessor.process(context, message) }
            if (saved.isFailure) {
                Log.e(TAG, "Incoming SMS lost: neither the inbox nor the pending queue could store it")
                logIssue(context, message.address, "LOST", message.subscriptionId)
                return SaveResult(DiagSaveOutcome.LOST, 0L, saved.exceptionOrNull()?.javaClass ?: error.javaClass)
            }
            return SaveResult(DiagSaveOutcome.SAVED, saved.getOrDefault(0L), null)
        }
        PendingSmsQueue.release(queuedId)
        PendingSmsRetry.schedule(context)
        return SaveResult(DiagSaveOutcome.QUEUED, 0L, error.javaClass)
    }

    /** What [onSaveFailed] did, for the diagnostic receipt line only. */
    private class SaveResult(
        val save: DiagSaveOutcome,
        val savedRowId: Long,
        val error: Class<out Throwable>?,
    )

    /** A text that never reached the save step (unreadable PDU, no part). Never throws. */
    private fun logUnstored(context: Context, subscriptionId: Int, startedAt: Long) {
        logReceipt(
            context, 0, subscriptionId, null, System.currentTimeMillis(), 0L, 0L, DiagSaveOutcome.FAILED, 0L,
            startedAt, retried = false, lost = true, error = null,
        )
    }

    /** One receipt line: no sender, no text. The tag is a local pseudonym, computed off the main thread. */
    @Suppress("LongParameterList")
    private fun logReceipt(
        context: Context,
        parts: Int,
        subscriptionId: Int,
        address: String?,
        arrival: Long,
        smsc: Long,
        queuedId: Long,
        save: DiagSaveOutcome,
        savedRowId: Long,
        startedAt: Long,
        retried: Boolean,
        lost: Boolean,
        error: Class<out Throwable>?,
    ) {
        runCatching {
            if (!Diag.isEnabled()) return@runCatching
            Diag.log(
                DiagEvent.SmsReceivedEvent(
                    parts = parts,
                    subscriptionId = subscriptionId,
                    sender = address?.let { Diag.tag(it) },
                    smscTimeUsable = smsc in 1..arrival,
                    arrivalMinusSmscMs = arrival - smsc,
                    queuedId = queuedId,
                    save = save,
                    savedRowId = savedRowId,
                    durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
                    retried = retried,
                    lost = lost,
                    error = error,
                    powerSave = DiagSnapshot.powerSave(context),
                    deviceIdle = DiagSnapshot.deviceIdle(context),
                )
            )
        }
    }

    internal companion object {
        private const val TAG = "uMessageReceive"

        /** Sender stored for an SMS that arrived without an originating address. */
        const val UNKNOWN_SENDER = "Unknown"

        /** One SMS from its PDUs. The sender is the first non-blank originating address, else [UNKNOWN_SENDER]. */
        fun toPendingMessage(parts: List<SmsMessage>, subscriptionId: Int, now: Long): PendingSmsEntity {
            val address = parts.firstNotNullOfOrNull { part ->
                runCatching { part.originatingAddress }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            } ?: UNKNOWN_SENDER
            val last = parts.last()
            return PendingSmsEntity(
                address = address,
                subject = runCatching { last.pseudoSubject }.getOrNull().orEmpty(),
                body = buildString { parts.forEach { append(runCatching { it.messageBody }.getOrNull().orEmpty()) } },
                date = now,
                subscriptionId = subscriptionId,
                status = runCatching { last.status }.getOrDefault(0),
                createdAt = now,
                // The carrier's send time; without a usable one (0 or a time in the future) date_sent stays unset.
                dateSent = runCatching { last.timestampMillis }.getOrDefault(0L).takeIf { it in 1..now } ?: 0L,
            )
        }

        private fun logIssue(context: Context, address: String, reason: String, subscriptionId: Int) {
            runCatching {
                UMessage.log(context).record(
                    SpamLogEntry(System.currentTimeMillis(), address, subscriptionId, "ERROR", reason, "SMS_RECEIVE")
                )
            }
        }
    }
}
