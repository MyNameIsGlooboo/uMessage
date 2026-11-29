package com.glooboo.umessage.diag

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.fossify.commons.helpers.PREFS_KEY
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** Batch G: the setting allowlist and the permission/system comparison of the diagnostic log. */
@RunWith(AndroidJUnit4::class)
class DiagChangeWatcherTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val now = 1_800_000_000_000L

    private fun appPrefs() = context.getSharedPreferences(PREFS_KEY, Context.MODE_PRIVATE)

    private fun spamPrefs() = context.getSharedPreferences("spamless_spam_settings", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        Diag.installForTest(folder.newFolder()) { now }
        DiagChangeWatcher.resetForTest()
        DiagChangeWatcher.install(context)
    }

    @After
    fun tearDown() {
        DiagChangeWatcher.resetForTest()
        appPrefs().edit().clear().commit()
        spamPrefs().edit().clear().commit()
        context.getSharedPreferences("spamless_hidden_chats", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun anAllowlistedBooleanSettingIsLogged() {
        appPrefs().edit().putBoolean("send_on_enter", true).commit()
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(Diag.report()).contains("SETTING key=SEND_ON_ENTER flag=1")
    }

    @Test
    fun aKeyOutsideTheAllowlistIsIgnored() {
        appPrefs().edit().putBoolean("diag_watcher_unknown_key", true).commit()
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(Diag.report()).doesNotContain("SETTING")
    }

    @Test
    fun aPerChatKeyIsIgnored() {
        context.getSharedPreferences("spamless_hidden_chats", Context.MODE_PRIVATE)
            .edit().putStringSet("thread_ids", setOf("12", "34")).commit()
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(Diag.report()).doesNotContain("SETTING")
    }

    @Test
    fun aSpamSettingIsLoggedAsAFixedCodeNotItsName() {
        spamPrefs().edit().putString("mode", "SMART").commit()
        shadowOf(Looper.getMainLooper()).idle()

        val report = Diag.report()
        assertThat(report).contains("SETTING key=UNKNOWN_SENDER_MODE flag=0 number=")
        assertThat(report).doesNotContain("SMART")
    }

    @Test
    fun onlyChangedPermissionsAreReported() {
        val before = snapshot(readSms = false, receiveSms = true)
        val after = snapshot(readSms = true, receiveSms = true)

        assertThat(DiagChangeWatcher.permissionChanges(before, after))
            .containsExactly(DiagPermission.READ_SMS to true)
    }

    @Test
    fun aSystemFlagChangeIsSeenAndAPermissionAloneIsNot() {
        val before = snapshot(readSms = false)
        val permissionOnly = snapshot(readSms = true)

        assertThat(DiagChangeWatcher.systemChanged(before, permissionOnly)).isFalse()
        assertThat(DiagChangeWatcher.systemChanged(before, permissionOnly.copy(defaultSmsApp = true))).isTrue()
    }

    private fun snapshot(
        readSms: Boolean,
        receiveSms: Boolean = false,
        defaultSmsApp: Boolean = false,
    ) = DiagEvent.SnapshotEvent(
        appVersionCode = 48,
        sdk = 34,
        powerSave = false,
        ignoringBatteryOptimizations = false,
        backgroundRestricted = false,
        standbyBucket = 5,
        exactAlarm = true,
        notificationsEnabled = true,
        defaultSmsApp = defaultSmsApp,
        readSms = readSms,
        receiveSms = receiveSms,
        sendSms = false,
        receiveMms = false,
        readContacts = false,
        readPhoneState = false,
        postNotifications = true,
    )
}
