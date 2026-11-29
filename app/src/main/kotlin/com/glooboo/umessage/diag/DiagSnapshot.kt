@file:Suppress("MagicNumber", "CyclomaticComplexMethod", "ComplexMethod", "LongMethod")

package com.glooboo.umessage.diag

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Telephony
import androidx.core.app.AlarmManagerCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat

/**
 * One snapshot line at start: version, SDK, power and background state, alarm and notification access, the default SMS
 * role and the permissions the app uses. The two Build names are read by [Diag.logDevice], sanitized and never user
 * input.
 */
object DiagSnapshot {

    fun record(context: Context) {
        runCatching {
            Diag.log(snapshot(context))
            Diag.logDevice()
        }
    }

    internal fun snapshot(context: Context): DiagEvent.SnapshotEvent {
        val power = context.getSystemService(PowerManager::class.java)
        val activity = context.getSystemService(ActivityManager::class.java)
        val alarm = context.getSystemService(AlarmManager::class.java)
        val usage = context.getSystemService(UsageStatsManager::class.java)

        val versionCode = runCatching {
            PackageInfoCompat.getLongVersionCode(
                context.packageManager.getPackageInfo(context.packageName, 0)
            ).toInt()
        }.getOrDefault(0)

        val standby = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { usage?.appStandbyBucket ?: -1 }.getOrDefault(-1)
        } else {
            -1
        }
        val restricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { activity?.isBackgroundRestricted ?: false }.getOrDefault(false)
        } else {
            false
        }

        return DiagEvent.SnapshotEvent(
            appVersionCode = versionCode,
            sdk = Build.VERSION.SDK_INT,
            powerSave = runCatching { power?.isPowerSaveMode ?: false }.getOrDefault(false),
            ignoringBatteryOptimizations = runCatching {
                power?.isIgnoringBatteryOptimizations(context.packageName) ?: false
            }.getOrDefault(false),
            backgroundRestricted = restricted,
            standbyBucket = standby,
            exactAlarm = runCatching {
                alarm != null && AlarmManagerCompat.canScheduleExactAlarms(alarm)
            }.getOrDefault(false),
            notificationsEnabled = runCatching {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            }.getOrDefault(false),
            defaultSmsApp = runCatching {
                Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
            }.getOrDefault(false),
            readSms = granted(context, Manifest.permission.READ_SMS),
            receiveSms = granted(context, Manifest.permission.RECEIVE_SMS),
            sendSms = granted(context, Manifest.permission.SEND_SMS),
            receiveMms = granted(context, Manifest.permission.RECEIVE_MMS),
            readContacts = granted(context, Manifest.permission.READ_CONTACTS),
            readPhoneState = granted(context, Manifest.permission.READ_PHONE_STATE),
            postNotifications = granted(context, Manifest.permission.POST_NOTIFICATIONS),
        )
    }

    private fun granted(context: Context, permission: String): Boolean = runCatching {
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
}
