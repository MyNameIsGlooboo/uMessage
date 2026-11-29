package com.glooboo.umessage.messaging

import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.DiagScheduledStage
import com.glooboo.umessage.models.MessageReminder

internal fun logReminderArmed(reminder: MessageReminder, exact: Boolean) {
    Diag.log(reminderEvent(reminder, exact, error = null))
}

internal fun reminderEvent(
    reminder: MessageReminder,
    exact: Boolean,
    error: Class<out Throwable>?,
): DiagEvent.ScheduledEvent = DiagEvent.ScheduledEvent(
    stage = DiagScheduledStage.REMINDER_ARMED,
    messageId = reminder.messageId,
    dueAt = reminder.remindAt,
    exact = exact,
    latenessMs = 0L,
    hold = null,
    reason = null,
    error = error,
)
