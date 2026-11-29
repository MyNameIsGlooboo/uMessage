package com.glooboo.umessage.ui.thread

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.text.format.DateUtils
import com.glooboo.umessage.R
import com.glooboo.umessage.activities.NewConversationActivity
import com.glooboo.umessage.dialogs.DeleteConfirmationDialog
import com.glooboo.umessage.dialogs.MessageDetailsDialog
import com.glooboo.umessage.dialogs.askForReminder
import com.glooboo.umessage.dialogs.ShareTextDialog
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagAttachment
import com.glooboo.umessage.diag.DiagAttachmentAction
import com.glooboo.umessage.diag.DiagEvent
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.lifecycle.lifecycleScope
import com.glooboo.umessage.extensions.config
import com.glooboo.umessage.helpers.AndroidSpeechEngine
import com.glooboo.umessage.helpers.MessageSpeaker
import com.glooboo.umessage.helpers.canReadAloud
import com.glooboo.umessage.helpers.w3aPrefs
import kotlinx.coroutines.launch
import java.util.Locale
import com.glooboo.umessage.models.Attachment
import com.glooboo.umessage.models.Message
import com.glooboo.umessage.ui.components.askYesNo
import com.glooboo.umessage.ui.components.showComposeDialog
import com.glooboo.umessage.ui.diag.AttachMessageDialog
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.copyToClipboard
import com.glooboo.umessage.helpers.HiddenChats
import com.glooboo.umessage.helpers.SensitiveClip
import org.fossify.commons.extensions.shareTextIntent
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread

/**
 * The text "Copy" puts on the clipboard: one message's text as it is, several as "[date] sender: text" blocks.
 * [dateOf] formats a message's time; [me] names the user's own messages.
 */
fun copiedText(selected: List<Message>, dateOf: (Message) -> String, me: String): String =
    if (selected.size == 1) {
        selected.first().body
    } else {
        selected.filter { it.body.isNotEmpty() }.joinToString("\n\n") { message ->
            val sender = if (message.isReceivedMessage()) message.senderName else me
            "[${dateOf(message)}] $sender: ${message.body}"
        }
    }

/**
 * Puts the selection's [text] on the clipboard. Text from a hidden chat stays out of the clipboard preview (I25,
 * M-SEC5): one sensitive copy under a generic label, and a toast that does not repeat it.
 */
internal fun copySelection(context: Context, text: String, fromHiddenChat: Boolean) {
    if (fromHiddenChat) SensitiveClip.copyPrivately(context, text) else context.copyToClipboard(text)
}

/**
 * What the selection bar does with the selected messages. [saveAttachments] asks where to save attachments;
 * [deleteMessages] removes (or, from the recycle bin, restores) messages in the background.
 */
class ThreadSelectionActions(
    private val activity: BaseSimpleActivity,
    private val vm: ThreadViewModel,
    private val isRecycleBin: () -> Boolean,
    private val saveAttachments: (List<Attachment>) -> Unit,
    private val deleteMessages: (messages: List<Message>, toRecycleBin: Boolean, fromRecycleBin: Boolean) -> Unit,
) {
    private val speaker = MessageSpeaker(
        newEngine = { AndroidSpeechEngine(activity) },
        appLocale = { activity.resources.configuration.locales[0] ?: Locale.getDefault() },
        onNoVoice = ::offerVoiceInstall,
        onFailed = { say(activity.getString(R.string.read_aloud_failed)) },
        onSpeakingChanged = { vm.readingAloudId = it },
    )

    /** Stops reading and frees the speech engine; called when the screen closes. */
    fun release() = speaker.release()

    fun handle(action: SelectionAction) {
        val selected = vm.selectedMessages
        if (selected.isEmpty()) return
        when (action) {
            SelectionAction.Copy -> copy(selected)
            SelectionAction.Share -> share(selected)
            SelectionAction.ReadAloud -> readAloud(selected.first())
            SelectionAction.SaveAs -> saveSelected(selected)
            SelectionAction.Forward -> forward(selected.first())
            SelectionAction.Star -> vm.stars.toggle(selected)
            SelectionAction.AddToReport -> if (selected.size == 1) attachToReport(selected.first())
            else -> handleSingleOrRemove(action, selected)
        }
    }

    /** The actions on the first selected message, then delete and restore. */
    private fun handleSingleOrRemove(action: SelectionAction, selected: List<Message>) {
        when (action) {
            SelectionAction.Details -> MessageDetailsDialog(activity, selected.first())
            SelectionAction.Remind -> askForReminder(activity, selected.first())
            SelectionAction.SaveText -> saveAsSavedText(activity, selected.first().body)
            SelectionAction.Note -> vm.notes.startEdit(selected.first())
            SelectionAction.Delete -> askDelete(selected)
            SelectionAction.Restore -> askRestore(selected)
            else -> Unit
        }
    }

    private fun saveSelected(selected: List<Message>) {
        val attachments = selected.flatMap { it.attachment?.attachments.orEmpty() }
        if (attachments.isNotEmpty()) saveAttachments(attachments)
    }

    private fun copy(selected: List<Message>) {
        val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME
        val text = copiedText(selected, { DateUtils.formatDateTime(activity, it.millis(), flags) }, activity.getString(R.string.me))
        if (text.isEmpty()) return
        copySelection(activity, text, fromHiddenChat = selected.any { HiddenChats.get(activity).isMarked(it.threadId) })
    }

    /** One message goes as it is; several go as "[date] sender: text" blocks, after a warning (I38). */
    private fun share(selected: List<Message>) {
        if (selected.size == 1) {
            activity.shareTextIntent(selected.first().body)
            return
        }
        val shared = conversationTextFormatter(activity).format(selected)
        if (shared.count == 0) return
        val count = activity.resources.getQuantityString(R.plurals.share_text_count, shared.count, shared.count)
        val summary = listOfNotNull(count, sharedDateRange(activity, shared)).joinToString("\n")
        ShareTextDialog(activity, summary) {
            startShareText(activity, shared, activity.getString(R.string.share_text_subject))
        }
    }

    private fun readAloud(message: Message) {
        val hasCode = detectCopyTokens(message.body).isNotEmpty()
        if (!canReadAloud(message.body, activity.w3aPrefs.hideCodesOnLockScreen, hasCode)) return
        speaker.toggle(message.getStableId(), message.body)
    }

    private fun say(text: String) {
        activity.lifecycleScope.launch { vm.snackbar.showSnackbar(text) }
    }

    /** No voice for the message's language: says so, with a button to the system's voice download (I49). */
    private fun offerVoiceInstall(locale: Locale) {
        val language = locale.getDisplayLanguage(activity.resources.configuration.locales[0] ?: Locale.getDefault())
        activity.lifecycleScope.launch {
            val result = vm.snackbar.showSnackbar(
                message = activity.getString(R.string.read_aloud_no_voice, language),
                actionLabel = activity.getString(R.string.read_aloud_install),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                try {
                    activity.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                } catch (_: ActivityNotFoundException) {
                    say(activity.getString(R.string.read_aloud_install_missing))
                }
            }
        }
    }

    private fun forward(message: Message) {
        val attachments = message.attachment?.attachments.orEmpty()
        Intent(activity, NewConversationActivity::class.java).apply {
            putExtra(Intent.EXTRA_TEXT, message.body)
            if (attachments.size > 1) {
                action = Intent.ACTION_SEND_MULTIPLE
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(attachments.map { it.getUri() }))
            } else {
                action = Intent.ACTION_SEND
                attachments.firstOrNull()?.let { putExtra(Intent.EXTRA_STREAM, it.getUri()) }
            }
            activity.startActivity(this)
        }
    }

    /** H: one message, opt-in. The body goes to the dialog directly; only Add stores it, off the main thread. */
    private fun attachToReport(message: Message) {
        if (isRecycleBin() || message.body.isEmpty()) return
        val body = message.body
        ensureBackgroundThread {
            val replacing = DiagAttachment.get() != null
            activity.showComposeDialog { dismiss ->
                AttachMessageDialog(
                    body = body,
                    replacing = replacing,
                    onAdd = { text ->
                        dismiss()
                        ensureBackgroundThread {
                            val added = DiagAttachment.add(text)
                            if (added) {
                                val action = if (replacing) {
                                    DiagAttachmentAction.REPLACED
                                } else {
                                    DiagAttachmentAction.ADDED
                                }
                                Diag.log(DiagEvent.AttachmentEvent(action, text.length))
                            }
                            val resultText = if (added) R.string.diag_attach_added else R.string.diag_attach_add_failed
                            activity.toast(activity.getString(resultText))
                        }
                    },
                    onDismiss = dismiss,
                )
            }
        }
    }

    /** "3 messages", or null after showing the error (an UnknownFormatConversionException was once reported). */
    private fun countLabel(count: Int): String? = try {
        activity.resources.getQuantityString(R.plurals.delete_messages, count, count)
    } catch (e: Exception) {
        activity.showErrorToast(e)
        null
    }

    private fun askDelete(selected: List<Message>) {
        val items = countLabel(selected.size) ?: return
        val useRecycleBin = activity.config.useRecycleBin && !isRecycleBin()
        val baseString = if (useRecycleBin) {
            org.fossify.commons.R.string.move_to_recycle_bin_confirmation
        } else {
            org.fossify.commons.R.string.deletion_confirmation
        }
        val question = String.format(activity.resources.getString(baseString), items)
        DeleteConfirmationDialog(activity, question, useRecycleBin) { skipRecycleBin ->
            ensureBackgroundThread {
                val toRecycleBin = !skipRecycleBin && activity.config.useRecycleBin && !isRecycleBin()
                deleteMessages(selected, toRecycleBin, false)
            }
        }
    }

    private fun askRestore(selected: List<Message>) {
        val items = countLabel(selected.size) ?: return
        val question = String.format(activity.resources.getString(R.string.restore_confirmation), items)
        activity.askYesNo(question) {
            ensureBackgroundThread { deleteMessages(selected, false, true) }
        }
    }
}
