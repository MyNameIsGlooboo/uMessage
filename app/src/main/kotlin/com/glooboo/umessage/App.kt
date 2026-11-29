package com.glooboo.umessage

import android.app.Activity
import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.util.Log
import android.view.WindowManager
import java.util.concurrent.CopyOnWriteArrayList
import androidx.annotation.VisibleForTesting
import org.fossify.commons.FossifyApp
import org.fossify.commons.activities.BaseComposeActivity
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.activities.maybeLaunchAppUnlockActivity
import org.fossify.commons.extensions.appLockManager
import org.fossify.commons.extensions.baseConfig
import org.fossify.commons.extensions.hasPermission
import org.fossify.commons.helpers.PERMISSION_READ_CONTACTS
import org.fossify.commons.helpers.REQUEST_APP_UNLOCK
import kotlinx.coroutines.runBlocking
import org.fossify.commons.helpers.ensureBackgroundThread
import com.glooboo.umessage.activities.CopyCodeActivity
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagChangeWatcher
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.DiagReceiptAudit
import com.glooboo.umessage.diag.SlowOp
import com.glooboo.umessage.activities.MainActivity
import com.glooboo.umessage.activities.SplashActivity
import com.glooboo.umessage.export.ExportTempFolder
import com.glooboo.umessage.extensions.rescheduleAllScheduledMessages
import com.glooboo.umessage.helpers.CacheCleanup
import com.glooboo.umessage.helpers.DailyChecks
import com.glooboo.umessage.helpers.HiddenChatsSession
import com.glooboo.umessage.helpers.MessagingCache
import com.glooboo.umessage.helpers.ShortcutHelper
import com.glooboo.umessage.messaging.MmsDownloadFailure
import com.glooboo.umessage.messaging.failStaleOutboxMessages
import com.glooboo.umessage.helpers.DebugStrictMode
import com.glooboo.umessage.messaging.rearmReminders
import com.glooboo.umessage.messaging.tidyScheduledAttachments
import com.glooboo.umessage.spam.FirstRun
import com.glooboo.umessage.spam.FirstRunProgressAdapter
import com.glooboo.umessage.spam.SortDryRun
import com.glooboo.umessage.spam.SpamSorting
import com.glooboo.umessage.spam.data.PendingSmsQueue
import com.glooboo.umessage.spam.data.RemovedMembers
import com.glooboo.umessage.spam.data.SpamProviderMigration
import com.glooboo.umessage.spam.engine.SpamEngine
import com.glooboo.umessage.ui.lock.LockActivity
import com.glooboo.umessage.ui.lock.LockScope
import com.glooboo.umessage.ui.lock.WindowProtection
import com.glooboo.umessage.ui.main.FirstRunPagesHost
import com.glooboo.umessage.ui.settings.AppLocale
import com.glooboo.umessage.ui.spam.BlockingMigration
import com.glooboo.umessage.ui.spam.ChatMoveCounting
import com.glooboo.umessage.ui.theme.ThemePresets

class App : FossifyApp() {
    override val isAppLockFeatureAvailable = true

    /** The commons base activities start this Compose lock screen instead of the old commons one. */
    override val appUnlockActivity = LockActivity::class.java

    /** I44: with "only chosen parts" only the Blocked screens ask for the lock; everything else opens at once. */
    override fun screenNeedsAppLock(activity: Activity): Boolean = LockScope.lockApplies(activity)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLocale.wrap(base))

    override fun onCreate() {
        Diag.install(this)
        super.onCreate()
        registerActivityLifecycleCallbacks(AppLocale.RecreateOnChange)
        SpamEngine.install()
        DebugStrictMode.install()
        ThemePresets.migrateIfNeeded(this)
        registerActivityLifecycleCallbacks(AppLockGuard)
        // B-9: the senders the user removed from a group are remembered across starts.
        RemovedMembers.install(getSharedPreferences(RemovedMembers.PREFS, MODE_PRIVATE))
        registerContactsObserver()
        installFirstRunPages()
        // Step F (section 8): the first run's "older spam" step moves held messages into the phone's store.
        FirstRun.olderSpamMigration = SpamProviderMigration.firstRunStep
        // M-D3: plain export files an earlier run left behind go; a run started from now on keeps its file.
        val startedAt = System.currentTimeMillis()

        val steps = startupSteps(startedAt)
        ensureBackgroundThread { runStartupSteps(steps) }
    }

    /** The start-up work of [onCreate], in the order it runs on one background thread, each with a name for tests. */
    @VisibleForTesting
    internal fun startupSteps(startedAt: Long): List<Pair<String, () -> Unit>> = listOf(
        step("replay queued texts") { PendingSmsQueue.replay(this) },
        step("diagnostics") { Diag.startupWork(this) },
        // The setting listeners and the receipt audit both read disk and the store: background start-up only.
        step("diagnostic changes") { DiagChangeWatcher.install(this) },
        step("receipt audit") { DiagReceiptAudit.run(this) },
        step("cache clean-up") { CacheCleanup.run(this) },
        step("export files") { runCatching { ExportTempFolder.wipe(this, before = startedAt) } },
        step("scheduled attachments") { tidyScheduledAttachments() },
        step("scheduled messages") { rescheduleAllScheduledMessages() },
        step("reminders") { rearmReminders() },
        step("daily alarm") { DailyChecks.arm(this) },
        // B-15: retention and the other daily clean-ups wait for the first run (3.5).
        step("daily checks") { if (allowsFullSort()) DailyChecks.runIfDue(this) },
        step("stale outbox") { failStaleOutboxMessages() },
        // Provider truth (3.5): auto-delete only after the first run; until then the runner's last step does it.
        step("spam auto-delete") { if (allowsFullSort()) SpamEngine.purgeExpired(this) },
        // Two block lists only: old blocked words become rules, the old unknown-numbers switch becomes a mode.
        step(BLOCKING_MIGRATION) { runBlocking { BlockingMigration.runOnce(this@App) } },
        // Step E (E-20): MMS notices whose download was lost get their chat. E-26: after the blocking
        // migration, so the filter that judges them already has the old blocked words and the old switch.
        step(MMS_SWEEP) { MmsDownloadFailure.atAppStart(this) },
        step("sorting") { startSorting() },
        // Step F: held messages still waiting are moved here, off the broadcasts (F-19), and the history check owed
        // for moved senders is asked for (F-14). Nothing before the first sort.
        step("held messages") { SpamProviderMigration.runPending(this) },
    )

    private fun step(name: String, run: () -> Unit) = name to run

    private fun allowsFullSort() = FirstRun.state(this).value.allowsFullSort

    /**
     * Provider truth (step B): the sorting triggers, the first run (resumed after a kill, or started
     * for an update) and the app-start sort, which waits until the first sort is published.
     */
    private fun startSorting() {
        SpamSorting.install(this)
        sortingStarted = true
        // U9: after each sort the launcher and share shortcuts of chats in Spam go (the sweep runs on its own thread).
        ShortcutHelper.watchSpam(this)
        // Also the check a contacts grant before this point asked for (B2-5).
        FirstRun.check(this)
        SpamSorting.requestFull(this)
    }

    /**
     * B2-5: the first run is checked only once [startSorting] ran, after [BlockingMigration] and with the triggers
     * installed; until then a check asked for (the contacts observer, the main screen's resume) is left to it.
     */
    @Volatile
    private var sortingStarted = false

    /** The first run's pages (step G) on the runner's state; null until [installFirstRunPages] ran. */
    @Volatile
    private var firstRunPages: FirstRunProgressAdapter? = null

    /**
     * Provider truth: the first-run pages read the runner's state now, before the main screen's first
     * frame (G-B4), and the switch confirm counts the chats a change would move by a dry run (G-B3).
     */
    @VisibleForTesting
    internal fun installFirstRunPages() {
        firstRunPages = FirstRunProgressAdapter.forApp(this).also(FirstRunPagesHost::install)
        ChatMoveCounting.counter = SortDryRun.forApp(this)
    }

    /**
     * The first run's check (FirstRun.check), once sorting has started; before that, [startSorting] does it. The
     * pages read again what the runner's state does not carry (the welcome flow just ended), at once.
     */
    fun checkFirstRun() {
        firstRunPages?.refresh()
        if (sortingStarted) FirstRun.check(this)
    }

    @Volatile
    private var contactsObserverRegistered = false

    /**
     * PF-B8: listens for contact edits so the name and photo caches do not go stale. Called at start and again once
     * the Contacts permission is granted; does nothing without the permission or when already registered.
     */
    fun registerContactsObserver() {
        if (contactsObserverRegistered || !hasPermission(PERMISSION_READ_CONTACTS)) return
        contactsObserverRegistered = true
        // U3, R5: contacts became readable; the first run turns that into a history check and a sort.
        checkFirstRun()
        listOf(
            ContactsContract.Contacts.CONTENT_URI,
            ContactsContract.Data.CONTENT_URI,
            ContactsContract.DisplayPhoto.CONTENT_URI
        ).forEach {
            try {
                contentResolver.registerContentObserver(it, true, contactsObserver)
            } catch (_: Exception) {
            }
        }
    }

    private val contactsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            MessagingCache.namePhoto.evictAll()
            MessagingCache.participantsCache.evictAll()
            // 3.2: contacts changed; the chats are sorted again a few seconds later (S11).
            SpamSorting.requestFull(this@App, SpamSorting.CONTACTS_DELAY_MS)
        }
    }

    internal companion object {
        /** Names of two [startupSteps] whose order matters (E-26). */
        const val BLOCKING_MIGRATION = "blocking migration"
        const val MMS_SWEEP = "mms sweep"

        /** Log tag of the start-up work. */
        private const val TAG = "uMessageStart"

        /** The names of the start-up steps that threw, oldest first; tests check it stays empty. */
        @VisibleForTesting
        internal val failedSteps: MutableList<String> = CopyOnWriteArrayList()

        /**
         * Runs [steps] in their order. A step that throws an exception is logged (its name and the exception class
         * only), recorded in [failedSteps], and the next one still runs, so one failure cannot skip a migration or a
         * clean-up until the next start. An Error (out of memory and the like) is not caught.
         */
        @Suppress("TooGenericExceptionCaught") // Any exception of a step must not stop the steps after it.
        internal fun runStartupSteps(steps: List<Pair<String, () -> Unit>>) {
            steps.forEachIndexed { index, (name, run) ->
                try {
                    Diag.timed(SlowOp.STARTUP_STEP) { run() }
                } catch (e: Exception) {
                    failedSteps += name
                    Diag.log(DiagEvent.StepFailedEvent(index, null), e)
                    Log.w(TAG, "Start-up step $name failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }
}

/**
 * The app lock for every screen, in one place, so a screen cannot forget it:
 * - shows the lock screen when a screen comes to the front while the app is locked (the commons base activities did
 *   this themselves; plain `ComponentActivity` screens did not, which let them be opened from Recents unlocked);
 * - keeps screen content out of the Recents thumbnail, and out of screenshots unless the user allowed them, while the
 *   lock is on ([WindowProtection]). It is applied in onActivityCreated, which runs inside the activity's own
 *   onCreate, before its window is first shown, and again on every resume so a changed setting applies at once;
 * - locks again as soon as the user leaves the app with back, as the main screen used to do on its own.
 */
internal object AppLockGuard : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = applyWindowProtection(activity)

    override fun onActivityResumed(activity: Activity) {
        applyWindowProtection(activity)
        // Provider truth: the main list after the welcome flow, a new default-app or contacts grant, a return to the
        // app. Only posts a check to the sorting thread.
        if (activity is MainActivity) (activity.application as? App)?.checkFirstRun()
        // The invisible "Copy code" screen (N6) shows nothing of the app, so it never asks for the PIN.
        if (activity is LockActivity || activity is SplashActivity || activity is CopyCodeActivity) return
        // These bases already ask for the lock screen in their own onResume.
        if (activity is BaseSimpleActivity || activity is BaseComposeActivity) return
        activity.maybeLaunchAppUnlockActivity(REQUEST_APP_UNLOCK)
    }

    private var started = 0

    override fun onActivityStarted(activity: Activity) {
        // B06: the hidden chats stay unlocked only for the lock timeout after the app was left.
        if (started == 0) {
            HiddenChatsSession.appReturned(System.currentTimeMillis(), activity.baseConfig.unlockTimeoutDurationMs)
            // Diagnostics: a changed permission or system flag is read and written off the main thread.
            DiagChangeWatcher.appResumed(activity)
        }
        started++
    }

    override fun onActivityStopped(activity: Activity) {
        started = (started - 1).coerceAtLeast(0)
        if (started == 0) HiddenChatsSession.appLeft(System.currentTimeMillis())
        if (activity is LockActivity || activity is SplashActivity || activity is CopyCodeActivity) return
        // The last visible screen was closed (back out of the app), not just hidden behind another app.
        if (started == 0 && activity.isFinishing && activity.baseConfig.isAppPasswordProtectionOn) {
            activity.appLockManager.lock()
            HiddenChatsSession.lock()
        }
    }

    /** Applies the current lock settings to [activity]'s window; call after changing them on an open screen. */
    fun applyWindowProtection(activity: Activity) {
        val config = activity.baseConfig
        val protection = WindowProtection.of(LockScope.protectsWindow(activity), config.appLockBlockScreenshots)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(!protection.hideFromRecents)
        }
        if (protection.secure) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /**
     * Android 8 to 12 cannot hide the Recents thumbnail any other way: with the lock on and screenshots allowed the
     * window is made secure as soon as it is paused, so the thumbnail is blank. The next resume clears it again.
     */
    override fun onActivityPaused(activity: Activity) {
        val blockScreenshots = activity.baseConfig.appLockBlockScreenshots
        val protection = WindowProtection.of(LockScope.protectsWindow(activity), blockScreenshots)
        if (protection.secureWhileLeaving) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
