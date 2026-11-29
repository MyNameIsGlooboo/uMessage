package com.glooboo.umessage.messaging

import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.DiagMessageKind
import com.glooboo.umessage.diag.DiagSendSource
import com.glooboo.umessage.models.Attachment

/** One diagnostic line per send: the kind, source, size, result and any immediate error, never the text or a number. */
internal fun logSend(
    kind: DiagMessageKind,
    source: DiagSendSource,
    text: String,
    attachments: List<Attachment>,
    recipients: Int,
    outcome: SendOutcome,
    errorCode: Int,
    error: Class<out Throwable>?,
    startedNanos: Long,
    scheduledId: Long = 0L,
) {
    if (!Diag.isEnabledWithoutIo()) return
    runCatching {
        Diag.log(
            DiagEvent.SendEvent(
                kind = kind,
                source = source,
                parts = if (kind == DiagMessageKind.MMS) {
                    attachments.size.coerceAtLeast(1)
                } else {
                    LongTextMms.smsParts(text)
                },
                recipients = recipients,
                handedOff = outcome.handedOff,
                errorCode = errorCode,
                error = error,
                durationMs = (System.nanoTime() - startedNanos) / 1_000_000,
                scheduledId = scheduledId,
            ),
        )
    }
}
