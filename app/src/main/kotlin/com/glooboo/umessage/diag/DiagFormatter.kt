@file:Suppress("MagicNumber", "TooManyFunctions", "LongMethod", "CyclomaticComplexMethod", "ComplexMethod")

package com.glooboo.umessage.diag

/** One rendered field value. There is deliberately no text variant. */
sealed class DiagValue {
    data class Number(val value: Long) : DiagValue()
    data class Flag(val value: Boolean) : DiagValue()
    data class EnumName(val value: Enum<*>) : DiagValue()
    data class Tag(val value: SenderTag) : DiagValue()
}

/**
 * Writes and reads the one-line grammar `time EVENT key=value ...`. Every event is handled by an exhaustive `when`
 * with literal event and key names, so nothing about an event is discovered at runtime. An error adds its class and
 * at most 30 stack frames of class, method and line shared across up to 4 causes (four reserved for each later
 * cause); its message, `toString()` and suppressed text are never read. Every character that reaches a line goes
 * through [sanitize], and a line that does not match the grammar is dropped on read.
 */
object DiagFormatter {
    private const val MAX_FRAMES = 30
    private const val RESERVED_PER_CAUSE = 4
    private const val MAX_CAUSES = 4
    private const val MAX_VALUE = 160
    private const val MAX_CLASS = 160
    private const val MAX_METHOD = 80

    private val KEY = Regex("[A-Za-z][A-Za-z0-9_]*")
    private val EVENT = Regex("[A-Z][A-Z0-9_]*")
    private val VALUE = Regex("[A-Za-z0-9_.$#:<>/-]+")

    fun render(timeMillis: Long, event: DiagEvent, error: Throwable? = null): String {
        val line = when (event) {
            is DiagEvent.ProcessEvent -> start(timeMillis, "PROCESS").also { line ->
                put(line, "phase", event.phase)
                put(line, "elapsedMs", event.elapsedMs)
            }
            is DiagEvent.SmsReceivedEvent -> start(timeMillis, "SMS_RECEIVED").also { line ->
                put(line, "parts", event.parts)
                put(line, "subscriptionId", event.subscriptionId)
                event.sender?.let { put(line, "sender", it) }
                put(line, "smscTimeUsable", event.smscTimeUsable)
                put(line, "arrivalMinusSmscMs", event.arrivalMinusSmscMs)
                put(line, "queuedId", event.queuedId)
                put(line, "save", event.save)
                put(line, "savedRowId", event.savedRowId)
                put(line, "durationMs", event.durationMs)
                put(line, "retried", event.retried)
                put(line, "lost", event.lost)
                putClass(line, "error", event.error)
                put(line, "powerSave", event.powerSave)
                put(line, "deviceIdle", event.deviceIdle)
            }
            is DiagEvent.SmsPendingEvent -> start(timeMillis, "SMS_PENDING").also { line ->
                put(line, "stage", event.stage)
                put(line, "queuedId", event.queuedId)
                put(line, "ageMs", event.ageMs)
                put(line, "subscriptionId", event.subscriptionId)
                event.sender?.let { put(line, "sender", it) }
                put(line, "savedRowId", event.savedRowId)
                event.save?.let { put(line, "save", it) }
                putClass(line, "error", event.error)
            }
            is DiagEvent.MmsReceivedEvent -> start(timeMillis, "MMS_RECEIVED").also { line ->
                put(line, "stage", event.stage)
                put(line, "subscriptionId", event.subscriptionId)
                event.sender?.let { put(line, "sender", it) }
                event.skip?.let { put(line, "skip", it) }
                put(line, "resultCode", event.resultCode)
                put(line, "rowId", event.rowId)
                put(line, "duplicate", event.duplicate)
                put(line, "failOpen", event.failOpen)
                put(line, "durationMs", event.durationMs)
                put(line, "sentVsArrivalMs", event.sentVsArrivalMs)
                event.parse?.let { put(line, "parse", it) }
                put(line, "count", event.count)
                putClass(line, "error", event.error)
            }
            is DiagEvent.SendEvent -> start(timeMillis, "SEND").also { line ->
                put(line, "kind", event.kind)
                put(line, "source", event.source)
                put(line, "parts", event.parts)
                put(line, "recipients", event.recipients)
                put(line, "handedOff", event.handedOff)
                put(line, "errorCode", event.errorCode)
                putClass(line, "error", event.error)
                put(line, "durationMs", event.durationMs)
                if (event.scheduledId > 0L) put(line, "scheduledId", event.scheduledId)
            }
            is DiagEvent.SendReportEvent -> start(timeMillis, "SEND_REPORT").also { line ->
                put(line, "kind", event.kind)
                put(line, "report", event.report)
                put(line, "resultCode", event.resultCode)
                put(line, "errorCode", event.errorCode)
                put(line, "messageId", event.messageId)
                put(line, "forward", event.forward)
                if (event.scheduledId > 0L) put(line, "scheduledId", event.scheduledId)
            }
            is DiagEvent.StaleOutboxEvent -> start(timeMillis, "STALE_OUTBOX").also { line ->
                put(line, "kind", event.kind)
                put(line, "count", event.count)
            }
            is DiagEvent.ScheduledEvent -> start(timeMillis, "SCHEDULED").also { line ->
                put(line, "stage", event.stage)
                put(line, "messageId", event.messageId)
                put(line, "dueAt", event.dueAt)
                put(line, "exact", event.exact)
                put(line, "latenessMs", event.latenessMs)
                event.hold?.let { put(line, "hold", it) }
                event.reason?.let { put(line, "reason", it) }
                putClass(line, "error", event.error)
            }
            is DiagEvent.NotificationEvent -> start(timeMillis, "NOTIFICATION").also { line ->
                put(line, "result", event.result)
                put(line, "channel", event.channel)
                put(line, "mode", event.mode)
                put(line, "block", event.block)
                put(line, "dnd", event.dnd)
                event.appEnabled?.let { put(line, "appEnabled", it) }
                event.permissionGranted?.let { put(line, "permissionGranted", it) }
                put(line, "importance", event.importance)
                put(line, "rowId", event.rowId)
                put(line, "mms", event.mms)
            }
            is DiagEvent.SpamDecisionEvent -> start(timeMillis, "SPAM_DECISION").also { line ->
                put(line, "allowed", event.allowed)
                put(line, "reason", event.reason)
                event.ruleId?.let { put(line, "ruleId", it) }
                event.ruleType?.let { put(line, "ruleType", it) }
                event.group?.let { put(line, "group", it) }
                put(line, "source", event.source)
                put(line, "failOpen", event.failOpen)
                putClass(line, "error", event.error)
            }
            is DiagEvent.OtpEvent -> start(timeMillis, "OTP").also { line ->
                put(line, "found", event.found)
                put(line, "kind", event.kind)
                put(line, "rowId", event.rowId)
                put(line, "mms", event.mms)
            }
            is DiagEvent.ForwardEvent -> start(timeMillis, "FORWARD").also { line ->
                put(line, "stage", event.stage)
                put(line, "ruleId", event.ruleId)
                put(line, "status", event.status)
                event.skip?.let { put(line, "skip", it) }
                event.retry?.let { put(line, "retry", it) }
                put(line, "attempts", event.attempts)
                putClass(line, "error", event.error)
                if (event.forwardLogId > 0L) put(line, "forwardLogId", event.forwardLogId)
            }
            is DiagEvent.BackupEvent -> start(timeMillis, "BACKUP").also { line ->
                put(line, "kind", event.kind)
                put(line, "stage", event.stage)
                put(line, "count", event.count)
                put(line, "total", event.total)
                putClass(line, "error", event.error)
            }
            is DiagEvent.LockEvent -> start(timeMillis, "LOCK").also { line ->
                put(line, "shown", event.shown)
                put(line, "method", event.method)
                put(line, "success", event.success)
                put(line, "wrong", event.wrong)
                put(line, "lockoutSeconds", event.lockoutSeconds)
            }
            is DiagEvent.DatabaseEvent -> start(timeMillis, "DATABASE").also { line ->
                put(line, "kind", event.kind)
                put(line, "stage", event.stage)
                put(line, "fromVersion", event.fromVersion)
                put(line, "toVersion", event.toVersion)
                put(line, "success", event.success)
                putClass(line, "error", event.error)
            }
            is DiagEvent.PermissionEvent -> start(timeMillis, "PERMISSION").also { line ->
                put(line, "permission", event.permission)
                put(line, "granted", event.granted)
            }
            is DiagEvent.SettingEvent -> start(timeMillis, "SETTING").also { line ->
                put(line, "key", event.key)
                put(line, "flag", event.flag)
                event.number?.let { put(line, "number", it) }
            }
            is DiagEvent.SlowOpEvent -> start(timeMillis, "SLOW_OP").also { line ->
                put(line, "op", event.op)
                put(line, "durationMs", event.durationMs)
                put(line, "thresholdMs", event.thresholdMs)
            }
            is DiagEvent.StepFailedEvent -> start(timeMillis, "STEP_FAILED").also { line ->
                put(line, "index", event.index)
                putClass(line, "error", event.error)
            }
            is DiagEvent.ReceiptAuditEvent -> start(timeMillis, "RECEIPT_AUDIT").also { line ->
                put(line, "found", event.found)
                put(line, "rowId", event.rowId)
                put(line, "ageMs", event.ageMs)
            }
            is DiagEvent.AttachmentEvent -> start(timeMillis, "ATTACHMENT").also { line ->
                put(line, "action", event.action)
                put(line, "length", event.length)
            }
            is DiagEvent.CrashEvent -> start(timeMillis, "CRASH").also { line ->
                put(line, "at", event.at)
            }
            is DiagEvent.ExitEvent -> start(timeMillis, "EXIT").also { line ->
                put(line, "reason", event.reason)
                put(line, "status", event.status)
                put(line, "importance", event.importance)
                put(line, "at", event.at)
            }
            is DiagEvent.SnapshotEvent -> start(timeMillis, "SNAPSHOT").also { line ->
                put(line, "appVersionCode", event.appVersionCode)
                put(line, "sdk", event.sdk)
                put(line, "powerSave", event.powerSave)
                put(line, "ignoringBatteryOptimizations", event.ignoringBatteryOptimizations)
                put(line, "backgroundRestricted", event.backgroundRestricted)
                put(line, "standbyBucket", event.standbyBucket)
                put(line, "exactAlarm", event.exactAlarm)
                put(line, "notificationsEnabled", event.notificationsEnabled)
                put(line, "defaultSmsApp", event.defaultSmsApp)
                put(line, "readSms", event.readSms)
                put(line, "receiveSms", event.receiveSms)
                put(line, "sendSms", event.sendSms)
                put(line, "receiveMms", event.receiveMms)
                put(line, "readContacts", event.readContacts)
                put(line, "readPhoneState", event.readPhoneState)
                put(line, "postNotifications", event.postNotifications)
                put(line, "deviceIdle", event.deviceIdle)
            }
        }
        if (error != null) appendError(line, error)
        return line.toString()
    }

    private fun start(timeMillis: Long, name: String): StringBuilder =
        StringBuilder(160).append(timeMillis).append(' ').append(name)

    private fun put(line: StringBuilder, key: String, value: Int) = put(line, key, DiagValue.Number(value.toLong()))

    private fun put(line: StringBuilder, key: String, value: Long) = put(line, key, DiagValue.Number(value))

    private fun put(line: StringBuilder, key: String, value: Boolean) = put(line, key, DiagValue.Flag(value))

    private fun put(line: StringBuilder, key: String, value: Enum<*>) = put(line, key, DiagValue.EnumName(value))

    private fun put(line: StringBuilder, key: String, value: SenderTag) = put(line, key, DiagValue.Tag(value))

    private fun put(line: StringBuilder, key: String, value: DiagValue) {
        when (value) {
            is DiagValue.Number -> append(line, key, value.value.toString())
            is DiagValue.Flag -> append(line, key, if (value.value) "1" else "0")
            is DiagValue.EnumName -> append(line, key, value.value.name)
            is DiagValue.Tag -> append(line, key, value.value.hex())
        }
    }

    private fun putClass(line: StringBuilder, key: String, value: Class<*>?) {
        if (value != null) append(line, key, sanitize(value.name, MAX_CLASS))
    }

    fun isValid(line: String): Boolean {
        val parts = line.split(' ')
        val time = parts[0].toLongOrNull() ?: 0L
        return parts.size >= 2 && time > 0L && EVENT.matches(parts[1]) && parts.drop(2).all(::isValidToken)
    }

    private fun isValidToken(token: String): Boolean {
        val equals = token.indexOf('=')
        if (equals <= 0 || equals == token.lastIndex) return false
        return KEY.matches(token.substring(0, equals)) && VALUE.matches(token.substring(equals + 1))
    }

    fun timeOf(line: String): Long? = line.substringBefore(' ').toLongOrNull()

    /** The positive saved provider row id of a retained SMS_RECEIVED or SMS_PENDING line, else null. */
    internal fun savedRowId(line: String): Long? {
        val parts = line.split(' ')
        if (parts.size < 2) return null
        if (parts[1] != "SMS_RECEIVED" && parts[1] != "SMS_PENDING") return null
        for (index in 2 until parts.size) {
            val token = parts[index]
            if (!token.startsWith("savedRowId=")) continue
            return token.substringAfter('=').toLongOrNull()?.takeIf { it > 0 }
        }
        return null
    }

    internal fun validLines(lines: List<String>): List<String> = lines.filter { isValid(it) }

    /** ASCII letters and digits, and the separators the grammar allows; everything else becomes `_`. */
    internal fun sanitize(value: String, max: Int = MAX_VALUE): String {
        val out = StringBuilder(minOf(value.length, max))
        for (ch in value) {
            if (out.length >= max) break
            out.append(if (allowed(ch)) ch else '_')
        }
        return if (out.isEmpty()) "-" else out.toString()
    }

    private fun allowed(ch: Char): Boolean =
        ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "_.$#:<>/-"

    private fun append(line: StringBuilder, key: String, value: String) {
        line.append(' ').append(key).append('=').append(value)
    }

    private fun appendError(line: StringBuilder, error: Throwable) {
        // The causes present are counted first, so an error alone can use all 30 frames.
        val causes = ArrayList<Throwable>(MAX_CAUSES)
        var current: Throwable? = error
        while (current != null && causes.size < MAX_CAUSES) {
            val thrown = current
            causes += thrown
            current = runCatching { thrown.cause }.getOrNull()
        }
        var frames = 0
        causes.forEachIndexed { index, thrown ->
            append(line, if (index == 0) "error" else "cause$index", sanitize(thrown.javaClass.name, MAX_CLASS))
            val later = causes.size - index - 1
            val reserve = minOf(RESERVED_PER_CAUSE * later, MAX_FRAMES - frames)
            val room = (MAX_FRAMES - frames - reserve).coerceAtLeast(0)
            val trace = runCatching { thrown.stackTrace }.getOrDefault(emptyArray())
            var taken = 0
            while (taken < room && taken < trace.size) {
                val element = trace[taken]
                val where = sanitize(element.className, MAX_CLASS) + "#" +
                    sanitize(element.methodName, MAX_METHOD) + ":" + element.lineNumber.coerceAtLeast(0)
                append(line, "frame$frames", where)
                frames++
                taken++
            }
        }
    }

}
