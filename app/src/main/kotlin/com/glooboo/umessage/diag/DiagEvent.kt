@file:Suppress("LongParameterList")

package com.glooboo.umessage.diag

import com.glooboo.umessage.helpers.NotifyMode
import com.glooboo.umessage.helpers.NotifyResult
import com.glooboo.umessage.spam.AllowGroup
import com.glooboo.umessage.spam.DecisionReason
import com.glooboo.umessage.spam.ForwardStatus
import com.glooboo.umessage.spam.RuleType

/**
 * Everything the local diagnostic log can record. Every field is a number, a flag, an enum, a [SenderTag] or an
 * exception class: no event can carry a message body, a sender, a number, a name or any other free text. That single
 * rule is what makes the formatter safe. [DiagAttachment] is the only place user text is kept.
 */
sealed class DiagEvent {

    data class ProcessEvent(val phase: DiagProcessPhase, val elapsedMs: Long) : DiagEvent()

    data class SmsReceivedEvent(
        val parts: Int,
        val subscriptionId: Int,
        val sender: SenderTag?,
        val smscTimeUsable: Boolean,
        val arrivalMinusSmscMs: Long,
        val queuedId: Long,
        val save: DiagSaveOutcome,
        val savedRowId: Long,
        val durationMs: Long,
        val retried: Boolean,
        val lost: Boolean,
        val error: Class<out Throwable>? = null,
        val powerSave: Boolean = false,
        val deviceIdle: Boolean = false,
    ) : DiagEvent()

    data class SmsPendingEvent(
        val stage: DiagPendingStage,
        val queuedId: Long,
        val ageMs: Long,
        val subscriptionId: Int,
        val sender: SenderTag?,
        val savedRowId: Long,
        val save: DiagSaveOutcome?,
        val error: Class<out Throwable>? = null,
    ) : DiagEvent()

    data class MmsReceivedEvent(
        val stage: DiagMmsStage,
        val subscriptionId: Int,
        val sender: SenderTag?,
        val skip: DiagMmsSkip?,
        val resultCode: Int,
        val rowId: Long,
        val duplicate: Boolean,
        val failOpen: Boolean,
        val durationMs: Long,
        val sentVsArrivalMs: Long,
        val parse: DiagMmsParse?,
        val count: Int,
        val error: Class<out Throwable>?,
    ) : DiagEvent()

    data class SendEvent(
        val kind: DiagMessageKind,
        val source: DiagSendSource,
        val parts: Int,
        val recipients: Int,
        val handedOff: Boolean,
        val errorCode: Int,
        val error: Class<out Throwable>?,
        val durationMs: Long,
        val scheduledId: Long = 0L,
    ) : DiagEvent()

    data class SendReportEvent(
        val kind: DiagMessageKind,
        val report: DiagSendReport,
        val resultCode: Int,
        val errorCode: Int,
        val messageId: Long,
        val forward: Boolean,
        val scheduledId: Long = 0L,
    ) : DiagEvent()

    data class StaleOutboxEvent(val kind: DiagMessageKind, val count: Int) : DiagEvent()

    data class ScheduledEvent(
        val stage: DiagScheduledStage,
        val messageId: Long,
        val dueAt: Long,
        val exact: Boolean,
        val latenessMs: Long,
        val hold: DiagScheduledHold?,
        val reason: DiagScheduledReason?,
        val error: Class<out Throwable>?,
    ) : DiagEvent()

    data class NotificationEvent(
        val result: NotifyResult,
        val channel: DiagChannelKind,
        val mode: NotifyMode,
        val block: DiagNotifyBlock,
        val dnd: Boolean,
        val appEnabled: Boolean?,
        val permissionGranted: Boolean?,
        val importance: Int,
        val rowId: Long = 0L,
        val mms: Boolean = false,
    ) : DiagEvent()

    data class SpamDecisionEvent(
        val allowed: Boolean,
        val reason: DecisionReason,
        val ruleId: Long?,
        val ruleType: RuleType?,
        val group: AllowGroup?,
        val source: DiagSpamSource,
        val failOpen: Boolean,
        val error: Class<out Throwable>?,
    ) : DiagEvent()

    data class OtpEvent(
        val found: Boolean,
        val kind: OtpKind,
        val rowId: Long = 0L,
        val mms: Boolean = false,
    ) : DiagEvent()

    data class ForwardEvent(
        val stage: DiagForwardStage,
        val ruleId: Long,
        val status: ForwardStatus,
        val skip: DiagForwardSkip?,
        val retry: DiagForwardRetry?,
        val attempts: Int,
        val error: Class<out Throwable>?,
        val forwardLogId: Long = 0L,
    ) : DiagEvent()

    data class BackupEvent(
        val kind: DiagBackupKind,
        val stage: DiagBackupStage,
        val count: Int,
        val total: Int,
        val error: Class<out Throwable>?,
    ) : DiagEvent()

    data class LockEvent(
        val shown: Boolean,
        val method: DiagLockMethod,
        val success: Boolean,
        val wrong: Boolean,
        val lockoutSeconds: Int,
    ) : DiagEvent()

    data class DatabaseEvent(
        val kind: DiagDatabaseKind,
        val stage: DiagDatabaseStage,
        val fromVersion: Int,
        val toVersion: Int,
        val success: Boolean,
        val error: Class<out Throwable>?,
    ) : DiagEvent()

    data class PermissionEvent(val permission: DiagPermission, val granted: Boolean) : DiagEvent()

    data class SettingEvent(val key: DiagSetting, val flag: Boolean, val number: Long?) : DiagEvent()

    data class SlowOpEvent(val op: SlowOp, val durationMs: Long, val thresholdMs: Long) : DiagEvent()

    data class StepFailedEvent(val index: Int, val error: Class<out Throwable>?) : DiagEvent()

    data class ReceiptAuditEvent(val found: Int, val rowId: Long, val ageMs: Long) : DiagEvent()

    data class AttachmentEvent(val action: DiagAttachmentAction, val length: Int) : DiagEvent()

    data class CrashEvent(val at: Long) : DiagEvent()

    data class ExitEvent(
        val reason: DiagExitReason,
        val status: Int,
        val importance: Int,
        val at: Long,
    ) : DiagEvent()

    data class SnapshotEvent(
        val appVersionCode: Int,
        val sdk: Int,
        val powerSave: Boolean,
        val ignoringBatteryOptimizations: Boolean,
        val backgroundRestricted: Boolean,
        val standbyBucket: Int,
        val exactAlarm: Boolean,
        val notificationsEnabled: Boolean,
        val defaultSmsApp: Boolean,
        val readSms: Boolean,
        val receiveSms: Boolean,
        val sendSms: Boolean,
        val receiveMms: Boolean,
        val readContacts: Boolean,
        val readPhoneState: Boolean,
        val postNotifications: Boolean,
        val deviceIdle: Boolean = false,
    ) : DiagEvent()
}

enum class DiagProcessPhase { START, FOREGROUND, BACKGROUND, STOP }

enum class DiagSaveOutcome { SAVED, SAVED_WITHOUT_NOTIFICATION, QUEUED, LOST, FAILED }

enum class DiagPendingStage {
    REPLAYED,
    EXPIRED,
    DUPLICATE,
    HISTORY_CHECK_FAILED,
    SPAM_FALLBACK,
    SAFETY_ANNOUNCED,
    LOCKED,
    RETRY_BOOKED,
    RETRY_FIRED,
}

enum class DiagMmsStage {
    PUSH,
    PARSED,
    DUPLICATE,
    DOWNLOAD_REQUESTED,
    DOWNLOAD_SKIPPED,
    DOWNLOAD_RESULT,
    SAVED,
    PLACED,
    BLOCKED,
    FAILED_NOTICE,
    SWEEP,
    FAIL_OPEN,
    FINISHED,
    OTP,
}

enum class DiagMmsSkip {
    NOT_CANDIDATE,
    ALREADY_STARTED,
    DUPLICATE,
    EXPIRED,
    NO_LOCATION,
    NO_SUBSCRIPTION,
    DOWNLOAD_START_FAILED,
    OFF,
}

enum class DiagMmsParse { PARSED, NOT_PUSH, WRONG_TYPE, NO_DATA, PARSE_FAILED }

enum class DiagMessageKind { SMS, MMS }

enum class DiagSendSource { COMPOSER, RETRY, FORWARD, SCHEDULED, DIRECT_REPLY, HEADLESS, RESTORED, TEST }

enum class DiagSendReport { SENT, DELIVERED, FAILED_FIRST, FAILED_AGAIN, STILL_SENDING, ERROR }

enum class DiagScheduledStage {
    BOOKED,
    FIRED,
    SENT,
    FAILED,
    SENT_LATE,
    HELD,
    REARMED,
    CANCELLED,
    REMINDER_ARMED,
    REMINDER_FIRED,
    ALARM_RECEIVED,
}

enum class DiagScheduledHold { ATTACHMENT_MISSING, MESSAGE_GONE, READ_FAILED, CLAIM_FAILED, CLAIM_LOST, HELD }

enum class DiagScheduledReason {
    SECURITY_EXCEPTION,
    REPEAT,
    BOOT,
    TIME_CHANGED,
    PERMISSION_CHANGED,
    INEXACT,
    PACKAGE_REPLACED,
}

enum class DiagChannelKind { DEFAULT, SILENT, CODE, SIM, CHAT, CUSTOM }

enum class DiagNotifyBlock {
    NONE,
    SPAM,
    MODE_NONE,
    CHAT_OPEN_OR_READ,
    MUTED,
    HIDDEN,
    APP_OFF,
    CHANNEL_OFF,
    LOW_IMPORTANCE,
    DND,
}

enum class DiagSpamSource { SMS, MMS_PUSH, MMS_CONTENT, STORE, OTHER }

enum class OtpKind { CODE, PASSWORD, MARKETING_VETO, NO_MATCH }

enum class DiagForwardStage { PLANNED, SKIPPED, RESERVED, HANDED_OFF, RADIO_FAILED, RETRY_STARTED, RETRY_RESULT }

enum class DiagForwardRetry { SENT, FAILED, ORIGINAL_MISSING, NOT_FAILED, PAUSED, RULE_OFF, LIMITED }

enum class DiagForwardSkip {
    CODE_EXCLUDED,
    LOOP_FORWARD,
    LOOP_SENDER,
    SIM_FALLBACK,
    RATE_LIMITED,
    PAUSED,
    DAILY_LIMIT,
    RESERVATION_FAILED,
}

enum class DiagBackupKind { SETTINGS_BACKUP, SETTINGS_RESTORE, MESSAGES_EXPORT, MESSAGES_IMPORT }

enum class DiagBackupStage { STARTED, PROGRESS, DONE, CANCELLED, TIMEOUT, FAILED }

enum class DiagLockMethod { PIN, PATTERN, BIOMETRIC, DEVICE_CREDENTIAL }

enum class DiagDatabaseKind { MESSAGES, SPAM }

enum class DiagDatabaseStage { OPENED, VERSION, CORRUPT, RECOVERY, MIGRATION }

enum class DiagPermission {
    READ_SMS,
    RECEIVE_SMS,
    SEND_SMS,
    RECEIVE_MMS,
    READ_CONTACTS,
    READ_PHONE_STATE,
    POST_NOTIFICATIONS,
}

enum class DiagSetting {
    DEFAULT_SIM,
    SHOW_CHARACTER_COUNTER,
    SIMPLE_CHARACTERS,
    SEND_ON_ENTER,
    DELIVERY_REPORTS,
    LONG_SMS_AS_MMS,
    GROUP_MESSAGING,
    MMS_SIZE_LIMIT,
    NOTIFICATION_VISIBILITY,
    APP_LOCK,
    APP_LOCK_BLOCK_SCREENSHOTS,
    HIDDEN_CHATS,
    RECYCLE_BIN,
    ARCHIVE,
    KEEP_ARCHIVED,
    FILTER_ON,
    UNKNOWN_SENDER_MODE,
    UNKNOWN_INBOX_NOTIFY,
    SPAM_NOTIFY,
    SPAM_PURGE_DAYS,
    CODE_GROUP_ON,
    WROTE_GROUP_ON,
    FORWARD_PAUSED,
    FORWARD_DAILY_LIMIT,
    EXPORT_SMS,
    EXPORT_MMS,
    IMPORT_SMS,
    IMPORT_MMS,
    CUSTOM_NOTIFICATIONS,
    THEME,
    LOCALE,
    FONT_SIZE,
}

enum class SlowOp {
    STARTUP_STEP,
    DATABASE_OPEN,
    BACKUP,
    RECEIVE_SMS,
    RECEIVE_MMS,
    FILTER,
    SEND,
    NOTIFICATION,
    REPORT,
    RECEIPT_AUDIT,
}

enum class DiagExitReason {
    ANR,
    CRASH,
    CRASH_NATIVE,
    DEPENDENCY_DIED,
    EXCESSIVE_RESOURCE_USAGE,
    EXIT_SELF,
    INITIALIZATION_FAILURE,
    LOW_MEMORY,
    FREEZER,
    OTHER,
    PERMISSION_CHANGE,
    SIGNALED,
    UNKNOWN,
    USER_REQUESTED,
    USER_STOPPED,
    PACKAGE_STATE_CHANGE,
    PACKAGE_UPDATED,
}

enum class DiagAttachmentAction { ADDED, REPLACED, REMOVED }
