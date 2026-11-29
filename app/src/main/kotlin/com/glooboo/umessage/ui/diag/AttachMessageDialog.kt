package com.glooboo.umessage.ui.diag

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.glooboo.umessage.R
import com.glooboo.umessage.diag.DiagAttachment
import com.glooboo.umessage.ui.components.ConfirmDialog

private val PREVIEW_MAX_HEIGHT = 180.dp

/** The report offers the attachment only for one message that has text and is not in the recycle bin. */
internal fun attachEntryOffered(single: Boolean, hasText: Boolean, isRecycleBin: Boolean): Boolean =
    single && hasText && !isRecycleBin

/** Exactly the text [DiagAttachment.add] would keep: the body alone, digits masked unless the user unmasks them. */
internal fun attachPreview(body: String, showDigits: Boolean): String =
    DiagAttachment.limitLength(if (showDigits) body else DiagAttachment.mask(body))

/** What Add does: store [text], or ask first because an attached message would be replaced. */
internal sealed interface AttachDecision {
    data class Store(val text: String) : AttachDecision
    data object AskReplace : AttachDecision
    data object Nothing : AttachDecision
}

/**
 * The attach dialog's state: digits are masked until "Show digits" is ticked, and Add asks once before an attached
 * message is replaced. The dialog passes only the body in; the sender is never part of it.
 */
internal class AttachMessageState(private val body: String, private val replacing: Boolean) {
    var showDigits by mutableStateOf(false)
        private set
    var askingReplace by mutableStateOf(false)
        private set

    val preview: String
        get() = attachPreview(body, showDigits)

    fun toggleDigits() {
        showDigits = !showDigits
    }

    fun add(): AttachDecision {
        if (replacing && !askingReplace) {
            askingReplace = true
            return AttachDecision.AskReplace
        }
        askingReplace = false
        return AttachDecision.Store(preview)
    }

    fun confirmReplace(): AttachDecision {
        askingReplace = false
        return AttachDecision.Store(preview)
    }

    fun cancelReplace() {
        askingReplace = false
    }

    /** Cancel or a tap outside: nothing is stored. */
    fun cancel(): AttachDecision = AttachDecision.Nothing
}

/**
 * Opt-in attachment of one message to the local report (batch H). Nothing is stored until Add; digits are masked by
 * default, the preview shows exactly what would be stored, and a replacing Add asks first. The body is passed as an
 * argument only, never through an Intent or saved state.
 */
@Composable
fun AttachMessageDialog(
    body: String,
    replacing: Boolean,
    onAdd: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = remember(body, replacing) { AttachMessageState(body, replacing) }
    if (state.askingReplace) {
        ConfirmDialog(
            title = stringResource(R.string.diag_attach_replace_title),
            message = stringResource(R.string.diag_attach_replace_message),
            confirmLabel = stringResource(R.string.diag_attach_replace_confirm),
            onConfirm = { store(state.confirmReplace(), onAdd) },
            onDismiss = state::cancelReplace,
            destructive = true,
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diag_attach_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.diag_attach_preview_label),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                ) {
                    Text(
                        state.preview,
                        modifier = Modifier
                            .heightIn(max = PREVIEW_MAX_HEIGHT)
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(
                            value = state.showDigits,
                            role = Role.Checkbox,
                            onValueChange = { state.toggleDigits() },
                        ),
                ) {
                    Checkbox(checked = state.showDigits, onCheckedChange = null)
                    Text(stringResource(R.string.diag_attach_show_digits))
                }
                Text(
                    stringResource(R.string.diag_attach_warning),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { store(state.add(), onAdd) }) {
                Text(stringResource(R.string.diag_attach_add))
            }
        },
        dismissButton = {
            TextButton(onClick = { state.cancel(); onDismiss() }) {
                Text(stringResource(R.string.screens_cancel))
            }
        },
    )
}

private fun store(decision: AttachDecision, onAdd: (String) -> Unit) {
    if (decision is AttachDecision.Store) onAdd(decision.text)
}
