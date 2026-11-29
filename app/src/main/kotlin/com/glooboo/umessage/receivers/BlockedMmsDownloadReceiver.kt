package com.glooboo.umessage.receivers

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagMmsStage
import com.glooboo.umessage.spam.data.SpamProviderMigration
import com.glooboo.umessage.spam.engine.SpamEngine
import com.glooboo.umessage.spam.mms.BlockedMmsContent
import com.glooboo.umessage.spam.mms.BlockedMmsDownloader
import com.glooboo.umessage.spam.mms.BlockedMmsStore
import org.fossify.commons.helpers.ensureBackgroundThread

/**
 * Result of a [BlockedMmsDownloader] download (not exported; only the system's PendingIntent reaches it). Keeps the
 * downloaded MMS in app-private storage and records it on the blocked row, or records that it could not be
 * downloaded, so the Blocked screen and "Not spam" can tell the user the truth. Kept one release after provider
 * truth: a late result is then moved to the phone's store by the message migration.
 */
class BlockedMmsDownloadReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // The logged code must be read before goAsync(): after it, resultCode is RESULT_OK again. The app's own
        // decision below still reads it after goAsync, as it always did (see the report).
        val loggedResult = resultCode
        val pending = goAsync()
        val appContext = context.applicationContext
        val result = resultCode
        try {
            ensureBackgroundThread {
                try {
                    handle(appContext, intent, result, loggedResult)
                } finally {
                    runCatching { pending.finish() }
                }
            }
        } catch (t: Throwable) {
            runCatching { pending.finish() }
        }
    }

    internal companion object {
        private const val TAG = "uMessageReceive"

        /**
         * Never throws. The temporary download file is always deleted. [resultCode] is what the app does; the diag
         * lines use [loggedResultCode] (the code read before goAsync, else the same).
         */
        fun handle(context: Context, intent: Intent, resultCode: Int, loggedResultCode: Int = resultCode) {
            val blockedId = intent.getLongExtra(BlockedMmsDownloader.EXTRA_BLOCKED_ID, -1L)
            Diag.log(
                mmsDiagEvent(
                    DiagMmsStage.DOWNLOAD_RESULT,
                    resultCode = loggedResultCode,
                    rowId = blockedId.coerceAtLeast(0L),
                )
            )
            val file = BlockedMmsDownloader.downloadFile(context, intent)
            try {
                if (blockedId <= 0) return
                val pdu = if (resultCode == Activity.RESULT_OK) {
                    runCatching { file?.takeIf { it.isFile }?.readBytes() }.getOrNull()
                } else {
                    null
                }
                val content = BlockedMmsContent.parse(pdu)
                val name = if (pdu != null && content != null) BlockedMmsStore.save(context, pdu, content) else null
                if (name == null) {
                    Diag.log(
                        mmsDiagEvent(
                            DiagMmsStage.FAILED_NOTICE,
                            resultCode = loggedResultCode,
                            rowId = blockedId,
                        )
                    )
                    Log.i(TAG, "Blocked MMS could not be downloaded (result $resultCode)")
                }
                if (!SpamEngine.attachDownloadedMedia(context, blockedId, name, content?.text)) {
                    // Restored or deleted while it was downloading, or the database failed: keep nothing.
                    Diag.log(
                        mmsDiagEvent(
                            DiagMmsStage.FAIL_OPEN,
                            resultCode = loggedResultCode,
                            rowId = blockedId,
                            failOpen = true,
                        )
                    )
                    name?.let { BlockedMmsStore.delete(context, listOf(it)) }
                } else {
                    // Provider truth (step F): the late result goes to the phone's store with the row.
                    Diag.log(mmsDiagEvent(DiagMmsStage.SAVED, resultCode = loggedResultCode, rowId = blockedId))
                    SpamProviderMigration.lateMmsResult(context, blockedId)
                }
            } catch (t: Throwable) {
                Diag.log(
                    mmsDiagEvent(
                        DiagMmsStage.FAIL_OPEN,
                        resultCode = loggedResultCode,
                        rowId = blockedId,
                        failOpen = true,
                        error = t::class.java,
                    )
                )
                Log.w(TAG, "Blocked MMS download result could not be kept", t)
            } finally {
                runCatching { file?.delete() }
            }
        }
    }
}
