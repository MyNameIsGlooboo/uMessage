@file:Suppress("TooManyFunctions", "ComplexCondition")

package com.glooboo.umessage.diag

import android.content.Context
import android.content.SharedPreferences
import com.glooboo.umessage.spam.UnknownInboxNotify
import com.glooboo.umessage.spam.UnknownSenderMode
import org.fossify.commons.helpers.PREFS_KEY
import org.fossify.commons.helpers.ensureBackgroundThread

/**
 * Records the setting, permission and system-state changes a report needs, and nothing else.
 *
 * Settings: one listener per preferences file, added by [install] on the background start-up thread, and only the
 * keys of [ALLOWED] ever reach the log. Every other key, and every per-number or per-chat key, is ignored: an
 * allowlist, so a sender, a thread id or rule text cannot slip in. The listeners are held strongly here so they keep
 * working. Numbers and fixed codes only; a value that cannot be read logs nothing.
 *
 * Permissions and system state: [appResumed] compares a snapshot with the one before it, off the main thread, on the
 * first screen of a return to the app. Only what changed is written: one line per permission, and the snapshot line
 * when a system flag changed.
 */
internal object DiagChangeWatcher {
    private const val SPAM_SETTINGS = "spamless_spam_settings"
    private const val NAV = "spamless_nav"
    private const val W3A = "spamless_w3a"

    private enum class ValueKind { FLAG, NUMBER, MODE, UNKNOWN_NOTIFY }

    private data class Entry(val setting: DiagSetting, val kind: ValueKind)

    /** The only preference keys that reach the log: file name, then key. */
    private val ALLOWED: Map<String, Map<String, Entry>> = mapOf(
        PREFS_KEY to mapOf(
            "default_sim_id" to Entry(DiagSetting.DEFAULT_SIM, ValueKind.NUMBER),
            "show_character_counter" to Entry(DiagSetting.SHOW_CHARACTER_COUNTER, ValueKind.FLAG),
            "use_simple_characters" to Entry(DiagSetting.SIMPLE_CHARACTERS, ValueKind.FLAG),
            "send_on_enter" to Entry(DiagSetting.SEND_ON_ENTER, ValueKind.FLAG),
            "enable_delivery_reports" to Entry(DiagSetting.DELIVERY_REPORTS, ValueKind.FLAG),
            "send_long_as_mms_after" to Entry(DiagSetting.LONG_SMS_AS_MMS, ValueKind.NUMBER),
            "send_group_message_mms" to Entry(DiagSetting.GROUP_MESSAGING, ValueKind.FLAG),
            "mms_file_size_limit" to Entry(DiagSetting.MMS_SIZE_LIMIT, ValueKind.NUMBER),
            "lock_screen_visibility" to Entry(DiagSetting.NOTIFICATION_VISIBILITY, ValueKind.NUMBER),
            "use_recycle_bin" to Entry(DiagSetting.RECYCLE_BIN, ValueKind.FLAG),
            "keep_conversations_archived" to Entry(DiagSetting.KEEP_ARCHIVED, ValueKind.FLAG),
            "custom_notifications" to Entry(DiagSetting.CUSTOM_NOTIFICATIONS, ValueKind.FLAG),
            "export_sms" to Entry(DiagSetting.EXPORT_SMS, ValueKind.FLAG),
            "export_mms" to Entry(DiagSetting.EXPORT_MMS, ValueKind.FLAG),
            "import_sms" to Entry(DiagSetting.IMPORT_SMS, ValueKind.FLAG),
            "import_mms" to Entry(DiagSetting.IMPORT_MMS, ValueKind.FLAG),
        ),
        SPAM_SETTINGS to mapOf(
            "filter_on" to Entry(DiagSetting.FILTER_ON, ValueKind.FLAG),
            "mode" to Entry(DiagSetting.UNKNOWN_SENDER_MODE, ValueKind.MODE),
            "unknown_inbox_notify" to Entry(DiagSetting.UNKNOWN_INBOX_NOTIFY, ValueKind.UNKNOWN_NOTIFY),
            "notify_on_block" to Entry(DiagSetting.SPAM_NOTIFY, ValueKind.FLAG),
            "purge_after_days" to Entry(DiagSetting.SPAM_PURGE_DAYS, ValueKind.NUMBER),
            "code_group_on" to Entry(DiagSetting.CODE_GROUP_ON, ValueKind.FLAG),
            "wrote_group_on" to Entry(DiagSetting.WROTE_GROUP_ON, ValueKind.FLAG),
        ),
        NAV to mapOf(
            "forward_paused" to Entry(DiagSetting.FORWARD_PAUSED, ValueKind.FLAG),
        ),
        W3A to mapOf(
            "daily_forward_limit" to Entry(DiagSetting.FORWARD_DAILY_LIMIT, ValueKind.NUMBER),
        ),
    )

    private val lock = Any()
    private val listeners = ArrayList<Pair<SharedPreferences, SharedPreferences.OnSharedPreferenceChangeListener>>()
    private var lastSnapshot: DiagEvent.SnapshotEvent? = null

    /**
     * Registers the allowlisted listeners. Call off the main thread: the first read of a preferences file touches the
     * disk. A second call replaces the listeners of the first.
     */
    fun install(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            unregisterLocked()
            for ((fileName, keys) in ALLOWED) {
                val prefs = app.getSharedPreferences(fileName, Context.MODE_PRIVATE)
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { changed, key ->
                    val name = key ?: return@OnSharedPreferenceChangeListener
                    val entry = keys[name] ?: return@OnSharedPreferenceChangeListener
                    logSetting(changed, name, entry)
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                listeners += prefs to listener
            }
        }
    }

    /** Compares permissions and system state with the previous comparison, off the main thread. Never throws. */
    fun appResumed(context: Context) {
        val app = context.applicationContext
        ensureBackgroundThread { compareSystems(app) }
    }

    internal fun permissionChanges(
        before: DiagEvent.SnapshotEvent,
        after: DiagEvent.SnapshotEvent,
    ): List<Pair<DiagPermission, Boolean>> = buildList<Pair<DiagPermission, Boolean>> {
        addIfChanged(this, DiagPermission.READ_SMS, before.readSms, after.readSms)
        addIfChanged(this, DiagPermission.RECEIVE_SMS, before.receiveSms, after.receiveSms)
        addIfChanged(this, DiagPermission.SEND_SMS, before.sendSms, after.sendSms)
        addIfChanged(this, DiagPermission.RECEIVE_MMS, before.receiveMms, after.receiveMms)
        addIfChanged(this, DiagPermission.READ_CONTACTS, before.readContacts, after.readContacts)
        addIfChanged(this, DiagPermission.READ_PHONE_STATE, before.readPhoneState, after.readPhoneState)
        addIfChanged(this, DiagPermission.POST_NOTIFICATIONS, before.postNotifications, after.postNotifications)
    }

    /** Whether a system flag or the standby bucket changed; permissions have their own lines. */
    internal fun systemChanged(before: DiagEvent.SnapshotEvent, after: DiagEvent.SnapshotEvent): Boolean =
        before.powerSave != after.powerSave ||
            before.ignoringBatteryOptimizations != after.ignoringBatteryOptimizations ||
            before.backgroundRestricted != after.backgroundRestricted ||
            before.standbyBucket != after.standbyBucket ||
            before.exactAlarm != after.exactAlarm ||
            before.notificationsEnabled != after.notificationsEnabled ||
            before.defaultSmsApp != after.defaultSmsApp

    internal fun resetForTest() {
        synchronized(lock) {
            unregisterLocked()
            lastSnapshot = null
        }
    }

    private fun compareSystems(app: Context) {
        runCatching {
            if (!Diag.isEnabled()) return
            val current = DiagSnapshot.snapshot(app)
            val before = synchronized(lock) { lastSnapshot.also { lastSnapshot = current } } ?: return
            permissionChanges(before, current).forEach { (permission, granted) ->
                Diag.log(DiagEvent.PermissionEvent(permission, granted))
            }
            if (systemChanged(before, current)) Diag.log(current)
        }
    }

    private fun logSetting(prefs: SharedPreferences, key: String, entry: Entry) {
        runCatching {
            val event = when (entry.kind) {
                ValueKind.FLAG -> DiagEvent.SettingEvent(entry.setting, prefs.getBoolean(key, false), null)
                ValueKind.NUMBER -> number(prefs, key)?.let { DiagEvent.SettingEvent(entry.setting, false, it) }
                ValueKind.MODE -> enumCode(prefs, key, UnknownSenderMode.entries)
                    ?.let { DiagEvent.SettingEvent(entry.setting, false, it) }
                ValueKind.UNKNOWN_NOTIFY -> enumCode(prefs, key, UnknownInboxNotify.entries)
                    ?.let { DiagEvent.SettingEvent(entry.setting, false, it) }
            } ?: return
            Diag.log(event)
        }
    }

    /** A stored number as a Long, whatever its boxed type; null when it is not a number. */
    private fun number(prefs: SharedPreferences, key: String): Long? = when (val stored = prefs.all[key]) {
        is Int -> stored.toLong()
        is Long -> stored
        is Float -> stored.toLong()
        is String -> stored.toLongOrNull()
        else -> null
    }

    private fun <T : Enum<T>> enumCode(prefs: SharedPreferences, key: String, values: List<T>): Long? {
        val stored = prefs.all[key] as? String ?: return null
        return values.firstOrNull { it.name == stored }?.ordinal?.toLong()
    }

    private fun addIfChanged(
        into: MutableList<Pair<DiagPermission, Boolean>>,
        permission: DiagPermission,
        before: Boolean,
        after: Boolean,
    ) {
        if (before != after) into += permission to after
    }

    private fun unregisterLocked() {
        listeners.forEach { (prefs, listener) -> prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        listeners.clear()
    }
}
