package com.glooboo.umessage.backup

import android.content.Context
import android.database.SQLException
import android.net.Uri
import com.glooboo.umessage.BuildConfig
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagBackupKind
import com.glooboo.umessage.diag.DiagBackupStage
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.extensions.config
import com.glooboo.umessage.helpers.BlockedKeywordsFormat
import com.glooboo.umessage.helpers.DateStyle
import com.glooboo.umessage.helpers.NavPrefs
import com.glooboo.umessage.helpers.TextSize
import com.glooboo.umessage.helpers.ThreadPrefs
import com.glooboo.umessage.helpers.W3aPrefs
import com.glooboo.umessage.helpers.W3cPrefs
import com.glooboo.umessage.messaging.LongTextMms
import com.glooboo.umessage.spam.FirstRun
import com.glooboo.umessage.spam.FirstRunTrigger
import com.glooboo.umessage.spam.ForwardingAvailability
import com.glooboo.umessage.spam.ListKind
import com.glooboo.umessage.spam.RuleType
import com.glooboo.umessage.spam.SpamRule
import com.glooboo.umessage.spam.SpamSettings
import com.glooboo.umessage.spam.UMessage
import com.glooboo.umessage.spam.UnknownSenderMode
import com.glooboo.umessage.spam.data.RemovedMembers
import com.glooboo.umessage.spam.engine.SpamEngine
import com.glooboo.umessage.spam.engine.defaultRegion
import com.glooboo.umessage.ui.spam.BlockingMigration
import com.glooboo.umessage.ui.spam.ForwardOwnNumbers
import com.glooboo.umessage.ui.theme.ThemeChoice
import com.glooboo.umessage.ui.theme.ThemeColours
import com.glooboo.umessage.ui.theme.ThemeMode
import com.glooboo.umessage.ui.theme.ThemePresets
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Backup and restore of the allow/block rules, the forward rules and every setting of the app (spam settings, bottom
 * bar, dates, text size, theme, sending, notifications, cleanup, privacy and forwarding limits) to one JSON file
 * (ID-38, N09), so the file can move a user to a new install. See [SettingsBackupFormat] for the file and
 * [BackupMoreSettings] for the settings added later.
 *
 * Never part of a backup: message text, the app-lock PIN and lock state (a restore does not touch them), and values
 * tied to this phone: SIM ids and names (a rule's SIM scope is dropped on import), saved texts, hidden chats, mute
 * times and dismissed cards.
 *
 * A restore is two steps: [read] checks the file and says what it would change, [apply] does it. Import only adds:
 * rules and forward rules already on the phone are left as they are and duplicates are skipped; settings present in
 * the file replace the phone's. Forward rules come in switched off with checked targets (H1), and "Pause all
 * forwarding" is only ever turned on. The caller (Settings) asks for the app-lock check before [read].
 */
@Suppress("TooManyFunctions")
object SettingsBackup {

    /** Why an import did nothing. */
    enum class Failure {
        /** The file could not be opened or read, or is larger than [MAX_BYTES]. */
        UNREADABLE,

        /** The file is not a uMessage settings backup. */
        NOT_A_BACKUP,
    }

    /**
     * A checked backup, ready for [apply]: [content] as read, the forward rules that would be added ([forwards]) and
     * the settings that differ from the phone's ([changedSettings], keys of [BackupSettings]).
     */
    data class Preview(
        val content: BackupContent,
        val forwards: ForwardImport,
        val changedSettings: List<String>,
        /** The rules of the file that are not on the phone yet; the summary counts these. */
        val newRules: List<SpamRule> = content.rules,
        /** Rules of the file already on the phone, each counted once; a rule repeated in the file is merged. */
        val rulesPresent: Int = 0,
        /** The blocked words of the file that are not on the phone yet. */
        val newKeywords: List<String> = emptyList(),
    ) {
        val allowRules: Int get() = newRules.count { it.kind == ListKind.ALLOW }
        val blockRules: Int get() = newRules.size - allowRules
    }

    /**
     * What an import did. [failure] is null on success; the counts are then the rules and forward rules added and
     * the ones skipped (already present, or not usable). Every added forward rule is switched off.
     */
    data class Result(
        val rulesAdded: Int = 0,
        val rulesSkipped: Int = 0,
        val forwardRulesAdded: Int = 0,
        val forwardRulesSkipped: Int = 0,
        val settingsApplied: Boolean = false,
        val keywordsAdded: Int = 0,
        val failure: Failure? = null,
    ) {
        val ok: Boolean get() = failure == null
    }

    /** Largest backup file read. */
    const val MAX_BYTES = 5 * 1024 * 1024

    private const val BUFFER_BYTES = 8192

    /**
     * Writes the backup to [uri] (replacing its content) and returns how many rules plus forward rules it holds.
     * Throws [IOException] when the file cannot be written.
     */
    suspend fun export(context: Context, uri: Uri): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        Diag.log(DiagEvent.BackupEvent(DiagBackupKind.SETTINGS_BACKUP, DiagBackupStage.STARTED, 0, 0, null))
        val repo = UMessage.repository(app)
        val content = BackupContent(
            rules = repo.rules.first(),
            // Forward rules are part of the backup when this build has forwarding.
            forwardRules = if (ForwardingAvailability.isAvailable(app)) {
                SpamEngine.forwardRepository(app).rules.first()
            } else {
                emptyList()
            },
            settings = collectSettings(app, repo.settings.first()),
            appVersion = BuildConfig.VERSION_NAME,
            blockedKeywords = BlockedKeywordsFormat.sorted(app.config.blockedKeywords),
            groupMembers = repo.groupMembers.first(),
            removedMembers = RemovedMarks.read(),
        )
        val text = SettingsBackupFormat.encode(content, System.currentTimeMillis())
        val count = content.rules.size + content.forwardRules.size
        try {
            SafeOutput.write<Unit>(app, uri) { it.write(text.toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            logSettings(DiagBackupKind.SETTINGS_BACKUP, DiagBackupStage.FAILED, 0, count, e)
            throw e
        }
        logSettings(DiagBackupKind.SETTINGS_BACKUP, DiagBackupStage.DONE, count, count)
        count
    }

    /** Reads and checks the backup at [uri] without changing anything. Never throws; a [Failure] when unusable. */
    suspend fun read(context: Context, uri: Uri): Pair<Preview?, Failure?> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val text = readFile(app, uri) ?: return@withContext null to Failure.UNREADABLE
        val content = try {
            SettingsBackupFormat.decode(text)
        } catch (_: BackupFormatException) {
            return@withContext null to Failure.NOT_A_BACKUP
        }
        try {
            val repo = UMessage.repository(app)
            // A backup made with forwarding (from another build) is read, but its forward rules are left out here.
            val forwards = SettingsBackupFormat.prepareForwardImport(
                incoming = if (ForwardingAvailability.isAvailable(app)) content.forwardRules else emptyList(),
                existing = SpamEngine.forwardRepository(app).currentRules(),
                ownNumbers = ForwardOwnNumbers.load(app),
                // The phone's country reads national numbers: SIM, network, locale country, then US. A number that is
                // not valid there is kept as typed. No IR fallback (H5).
                region = runCatching { defaultRegion(app) }.getOrNull(),
            )
            val spam = repo.settings.first()
            val current = collectSettings(app, spam)
            val applied = restoredSettings(
                content.settings, spam.mode, content.modeIncludesSwitch, app.config.blockUnknownSwitchWasOn,
            )
            val changed = SettingsBackupFormat.changedSettings(current, applied)
            val (fresh, present) = SettingsBackupFormat.newRules(content.rules, repo.rules.first())
            // Words that are rules already (on the phone, or in this file) are not new: the migration makes them rules.
            val keywords = SettingsBackupFormat.newKeywords(
                content.blockedKeywords,
                app.config.blockedKeywords + blockKeywordRules(repo.rules.first()) + blockKeywordRules(content.rules),
            )
            Preview(content, forwards, changed, fresh, present, keywords) to null
        } catch (_: IOException) {
            null to Failure.UNREADABLE
        } catch (_: SQLException) {
            null to Failure.UNREADABLE
        } catch (_: IllegalStateException) {
            null to Failure.UNREADABLE
        }
    }

    /** Adds the rules and forward rules (switched off) of [preview] and applies its settings. Never throws. */
    suspend fun apply(context: Context, preview: Preview): Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        Diag.log(DiagEvent.BackupEvent(DiagBackupKind.SETTINGS_RESTORE, DiagBackupStage.STARTED, 0, 0, null))
        try {
            val repo = UMessage.repository(app)
            val before = repo.rules.first().size
            repo.restoreRules(preview.content.rules)
            val rulesAdded = repo.rules.first().size - before
            // D3 A, A-9: members come back with their join time, source and Keep state, in one transaction, never for
            // a sender that has a block rule (now, or from this file's rules, restored just above).
            repo.importGroupMembers(preview.content.groupMembers)
            // B-9: the senders removed from a group on the old phone stay removed: the history check skips them.
            RemovedMarks.restore(preview.content.removedMembers)

            val forwards = SpamEngine.forwardRepository(app)
            val forwardsAdded = if (ForwardingAvailability.isAvailable(app)) {
                preview.forwards.toAdd.count { runCatching { forwards.add(it) }.isSuccess }
            } else {
                0
            }

            val applied = applySettings(app, preview.content.settings, preview.content.modeIncludesSwitch)
            // Words that are already block keyword rules (now, or from this backup's rules) are not counted as new.
            val ruleWords = blockKeywordRules(repo.rules.first())
            val keywordsAdded = addKeywords(
                app,
                preview.content.blockedKeywords.filterNot { BlockedKeywordsFormat.contains(ruleWords, it) },
            )
            // An older backup's blocked words become rules at once, like on the phone they came from.
            BlockingMigration.runOnce(app)
            // Provider truth (3.5): the rules and members that came back re-sort the chats.
            FirstRun.request(app, FirstRunTrigger.RESTORE)
            Result(
                rulesAdded = rulesAdded,
                rulesSkipped = (preview.content.rules.size - rulesAdded).coerceAtLeast(0),
                forwardRulesAdded = forwardsAdded,
                forwardRulesSkipped = if (ForwardingAvailability.isAvailable(app)) {
                    preview.content.forwardRules.size - forwardsAdded
                } else {
                    0
                },
                settingsApplied = applied,
                keywordsAdded = keywordsAdded,
            ).also {
                logSettings(
                    DiagBackupKind.SETTINGS_RESTORE, DiagBackupStage.DONE,
                    it.rulesAdded + it.forwardRulesAdded,
                    it.rulesAdded + it.rulesSkipped + it.forwardRulesAdded + it.forwardRulesSkipped,
                )
            }
        } catch (e: IOException) {
            logSettings(DiagBackupKind.SETTINGS_RESTORE, DiagBackupStage.FAILED, 0, 0, e)
            Result(failure = Failure.UNREADABLE)
        } catch (e: SQLException) {
            logSettings(DiagBackupKind.SETTINGS_RESTORE, DiagBackupStage.FAILED, 0, 0, e)
            Result(failure = Failure.UNREADABLE)
        } catch (e: IllegalStateException) {
            logSettings(DiagBackupKind.SETTINGS_RESTORE, DiagBackupStage.FAILED, 0, 0, e)
            Result(failure = Failure.UNREADABLE)
        }
    }

    private fun logSettings(
        kind: DiagBackupKind,
        stage: DiagBackupStage,
        count: Int,
        total: Int,
        error: Throwable? = null,
    ) {
        runCatching {
            Diag.log(DiagEvent.BackupEvent(kind, stage, count, total, error?.javaClass))
        }
    }

    /**
     * The words of the block keyword rules for both SIMs: the old blocked words become exactly these, so they are not
     * new. A rule for one SIM only does not count: the old word filtered on both SIMs, so it must stay (and the
     * migration adds its both-SIM rule next to the single-SIM one).
     */
    internal fun blockKeywordRules(rules: List<SpamRule>): List<String> =
        rules.filter { it.kind == ListKind.BLOCK && it.type == RuleType.KEYWORD && it.subscriptionId == null }
            .map { it.pattern }

    /** Adds the words of the file to the phone's blocked words; never removes one. Returns how many were new. */
    private fun addKeywords(context: Context, incoming: List<String>): Int =
        if (incoming.isEmpty()) 0 else context.config.addBlockedKeywords(incoming)

    private fun collectSettings(context: Context, spam: SpamSettings): BackupSettings {
        val nav = NavPrefs.get(context)
        val w3a = W3aPrefs.get(context)
        val w3c = W3cPrefs.get(context)
        val config = context.config
        val core = BackupSettings(
            // 7.1: older app versions read the switch as the mode it maps to.
            spamMode = if (spam.filterOn) UnknownSenderMode.SMART else UnknownSenderMode.OFF,
            purgeAfterDays = spam.purgeAfterDays,
            notifyOnBlock = spam.notifyOnBlock,
            showForwardedTab = nav.showForwardedTab,
            archivedIntroDismissed = nav.archivedIntroDismissed,
            useJalaliDates = ThreadPrefs.get(context).useJalaliDates,
            maskForwardedCodes = w3a.maskForwardedCodes,
            maskKeepLastDigits = w3a.maskKeepLastDigits,
            hideCodesOnLockScreen = w3a.hideCodesOnLockScreen,
            dailyForwardLimit = w3a.dailyForwardLimit,
            dateStyle = w3c.dateStyle.key,
            textSize = w3c.textSize.key,
            theme = ThemePresets.current(context).let { "${it.mode.name}/${it.colours.name}" },
            sendOnEnter = config.sendOnEnter,
            lockScreenVisibility = config.lockScreenVisibilitySetting,
            forwardPaused = nav.forwardPaused,
        )
        return BackupMoreSettings.collect(context, core, spam)
    }

    /** Applies what the file holds; returns whether anything was present. */
    private suspend fun applySettings(context: Context, s: BackupSettings, fileCountsSwitch: Boolean): Boolean {
        if (s == BackupSettings()) return false
        val switchWasOn = context.config.blockUnknownSwitchWasOn
        UMessage.repository(context).updateSettings { current ->
            val mode = restoredMode(s.spamMode, current.mode, fileCountsSwitch, switchWasOn)
            current.copy(
                mode = mode,
                // I4/Q38: purgeAfterDays (blocked messages deleted after N days) is never taken from a file.
                notifyOnBlock = s.notifyOnBlock ?: current.notifyOnBlock,
                unknownInboxNotify = s.unknownInboxNotify ?: current.unknownInboxNotify,
                openLinkAction = s.openLinkAction ?: current.openLinkAction,
                blockOutsideRegion = s.blockOutsideRegion ?: current.blockOutsideRegion,
                filterOn = restoredFilterOn(s, mode, current.filterOn),
                codeGroupOn = s.codeGroupOn ?: current.codeGroupOn,
                wroteGroupOn = s.wroteGroupOn ?: current.wroteGroupOn,
            )
        }
        BackupMoreSettings.apply(context, s)
        applyForwarding(context, s)
        applyDisplay(context, s)
        val config = context.config
        s.sendOnEnter?.let { config.sendOnEnter = it }
        s.lockScreenVisibility?.let { config.lockScreenVisibilitySetting = it }
        s.hideCodesOnLockScreen?.let { W3aPrefs.get(context).hideCodesOnLockScreen = it }
        return true
    }

    /**
     * The unknown-senders mode a restore sets. A file from before the old "Block unknown numbers" switch was folded
     * into the mode ([fileCountsSwitch] false) never counted the switch: where the phone had it on, Off there acted
     * as Strict, so it is restored as Strict here too (same mapping as the migration). Files written since say
     * what blocks.
     */
    internal fun restoredMode(
        incoming: UnknownSenderMode?,
        current: UnknownSenderMode,
        fileCountsSwitch: Boolean,
        phoneSwitchWasOn: Boolean,
    ): UnknownSenderMode {
        val mode = incoming ?: return current
        return if (fileCountsSwitch) mode else BlockingMigration.modeAfterSwitch(mode, phoneSwitchWasOn)
    }

    /** The settings of a file as a restore would apply them: the mode (see [restoredMode]) and old MMS switch map. */
    internal fun restoredSettings(
        s: BackupSettings,
        current: UnknownSenderMode,
        fileCountsSwitch: Boolean,
        phoneSwitchWasOn: Boolean,
    ): BackupSettings {
        val mode = s.spamMode?.let { restoredMode(it, current, fileCountsSwitch, phoneSwitchWasOn) }
        // The old long-message switch is applied as the threshold it maps to, so the preview compares what is written.
        val after = s.sendLongAsMmsAfter
            ?: s.sendLongAsMms?.let { if (it) LongTextMms.THRESHOLDS.first() else LongTextMms.NEVER }
        return s.copy(
            spamMode = mode,
            filterOn = s.filterOn ?: mode?.let { it != UnknownSenderMode.OFF },
            sendLongAsMmsAfter = after,
        )
    }

    /**
     * 7.1: the filter switch a restore sets. A file that has it says it; an older file only has the mode, restored as
     * [restoredMode] maps it: Smart or Strict is on, Off is off. Without either the phone's switch stays.
     */
    internal fun restoredFilterOn(s: BackupSettings, mode: UnknownSenderMode, current: Boolean): Boolean =
        s.filterOn ?: if (s.spamMode != null) mode != UnknownSenderMode.OFF else current

    /** The Forwarded tab, code masking and the daily limit. A restore can stop forwarding, never start it. */
    private fun applyForwarding(context: Context, s: BackupSettings) {
        val nav = NavPrefs.get(context)
        s.showForwardedTab?.let { nav.showForwardedTab = it }
        s.archivedIntroDismissed?.let { nav.archivedIntroDismissed = it }
        if (s.forwardPaused == true) nav.forwardPaused = true
        val w3a = W3aPrefs.get(context)
        s.maskForwardedCodes?.let { w3a.maskForwardedCodes = it }
        s.maskKeepLastDigits?.let { w3a.maskKeepLastDigits = it }
        s.dailyForwardLimit?.let { w3a.dailyForwardLimit = it }
    }

    /** Dates, text size and theme. A date style wins over the older Jalali switch, which is kept in step (L2). */
    private fun applyDisplay(context: Context, s: BackupSettings) {
        val thread = ThreadPrefs.get(context)
        val w3c = W3cPrefs.get(context)
        val style = DateStyle.entries.firstOrNull { it.key == s.dateStyle }
        if (style != null) {
            w3c.dateStyle = style
            thread.useJalaliDates = style != DateStyle.GREGORIAN
        } else {
            s.useJalaliDates?.let {
                thread.useJalaliDates = it
                w3c.dateStyle = if (it) DateStyle.JALALI else DateStyle.GREGORIAN
            }
        }
        TextSize.entries.firstOrNull { it.key == s.textSize }?.let { w3c.textSize = it }
        themeChoice(s.theme)
            ?.takeIf { it.colours != ThemeColours.WALLPAPER || ThemePresets.wallpaperAvailable() }
            ?.let { ThemePresets.apply(context, it) }
    }

    /** "MODE/COLOURS" as written since Mode and Colours were split, or a single older look name ("SKY"). */
    internal fun themeChoice(saved: String?): ThemeChoice? {
        val parts = saved?.split('/') ?: return null
        if (parts.size == 2) {
            val mode = ThemeMode.entries.firstOrNull { it.name == parts[0] } ?: return null
            val colours = ThemePresets.coloursFromName(parts[1]) ?: return null
            return ThemeChoice(mode, colours)
        }
        return ThemePresets.legacyChoice(saved, Int.MAX_VALUE, ThemePresets.wallpaperAvailable())
    }

    private fun readFile(context: Context, uri: Uri): String? = try {
        context.contentResolver.openInputStream(uri)?.use { readLimited(it) }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    /** The text of [input], or null when it is longer than [MAX_BYTES]. */
    private fun readLimited(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > MAX_BYTES) return null
            out.write(buffer, 0, n)
        }
        // D13: a file saved by a Windows editor starts with a byte order mark, which the JSON reader refuses.
        return out.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
    }
}

/**
 * B-9: the senders the user removed from a group rule ([RemovedMembers]) in a settings backup: read with
 * [RemovedMembers.entries], put back through [RemovedMembers.add].
 */
internal object RemovedMarks {
    fun read(): List<RemovedGroupMark> = RemovedMembers.entries()
        .map { (group, key) -> RemovedGroupMark(group, key) }
        .sortedWith(compareBy({ it.group }, { it.key }))

    fun restore(marks: List<RemovedGroupMark>) {
        marks.groupBy { it.group }.forEach { (group, list) -> RemovedMembers.add(group, list.map { it.key }) }
    }
}
