package com.glooboo.umessage.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.DiagScheduledReason
import com.glooboo.umessage.diag.DiagScheduledStage
import com.glooboo.umessage.extensions.rescheduleAllScheduledMessages
import com.glooboo.umessage.helpers.DailyChecks
import com.glooboo.umessage.messaging.rearmReminders

/**
 * Reschedules alarms (scheduled messages and message reminders) after boot/package updates/time changes, and when
 * the user grants or revokes "Alarms & reminders" (android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED).
 * The system drops exact alarms on revoke, and rescheduling picks exact or inexact alarms to match the new state, so
 * every action is handled the same way.
 */
class RescheduleAlarmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runInBackground("RescheduleAlarmsReceiver") {
            context.rescheduleAllScheduledMessages()
            context.rearmReminders()
            DailyChecks.arm(context, force = true)
            Diag.log(
                DiagEvent.ScheduledEvent(
                    stage = DiagScheduledStage.REARMED,
                    messageId = 0L,
                    dueAt = 0L,
                    exact = false,
                    latenessMs = 0L,
                    hold = null,
                    reason = reasonFor(intent.action),
                    error = null,
                ),
            )
        }
    }

    private fun reasonFor(action: String?): DiagScheduledReason = when (action) {
        Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED ->
            DiagScheduledReason.TIME_CHANGED

        EXACT_ALARM_PERMISSION_CHANGED -> DiagScheduledReason.PERMISSION_CHANGED
        Intent.ACTION_MY_PACKAGE_REPLACED -> DiagScheduledReason.PACKAGE_REPLACED
        else -> DiagScheduledReason.BOOT
    }

    private companion object {
        const val EXACT_ALARM_PERMISSION_CHANGED = "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }
}
