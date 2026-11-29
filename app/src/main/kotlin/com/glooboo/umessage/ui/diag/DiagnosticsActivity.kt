package com.glooboo.umessage.ui.diag

import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.glooboo.umessage.R
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.diag.DiagAttachment
import com.glooboo.umessage.diag.DiagAttachmentAction
import com.glooboo.umessage.diag.DiagEvent
import com.glooboo.umessage.diag.SlowOp
import com.glooboo.umessage.export.CreateExportDocument
import com.glooboo.umessage.export.ExportFile
import com.glooboo.umessage.ui.components.ConfirmDialog
import com.glooboo.umessage.ui.components.LoadingState
import com.glooboo.umessage.ui.components.SettingsRow
import com.glooboo.umessage.ui.components.SettingsSwitchRow
import com.glooboo.umessage.ui.components.UMessageScaffold
import com.glooboo.umessage.ui.components.UMessageTopBar
import com.glooboo.umessage.ui.icons.Symbols
import com.glooboo.umessage.ui.settings.AppLocale
import com.glooboo.umessage.ui.theme.UMessageTheme
import com.glooboo.umessage.ui.theme.applyUMessageWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one text snapshot the screen shows, shares and saves, plus its two small flags. */
internal data class DiagReportSnapshot(
    val text: String,
    val hasAttachment: Boolean,
    val enabled: Boolean,
)

/**
 * The calls the diagnostics screen makes. They run off the main thread from the screen; a test drives the same calls
 * without Compose, so the toggle and Clear buttons are checked against the real log.
 */
internal object DiagScreenData {
    fun load(): DiagReportSnapshot {
        val text = Diag.timed(SlowOp.REPORT) { Diag.report() }
        return DiagReportSnapshot(
            text = text,
            hasAttachment = DiagAttachment.get() != null,
            enabled = Diag.isEnabled(),
        )
    }

    fun setEnabled(value: Boolean): Boolean = Diag.setEnabled(value)

    fun clear(): Boolean = Diag.clear()

    fun removeAttachment(): Boolean {
        val removed = DiagAttachment.remove()
        if (removed) Diag.log(DiagEvent.AttachmentEvent(DiagAttachmentAction.REMOVED, 0))
        return removed
    }
}

/** The local diagnostic log: its switch, Clear, the attached message, the report lines, Share and Save. */
class DiagnosticsActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        applyUMessageWindow()
        super.onCreate(savedInstanceState)
        setContent { UMessageTheme { DiagnosticsRoute(onBack = ::finish) } }
    }
}

@Composable
private fun DiagnosticsRoute(onBack: () -> Unit, saveModel: DiagnosticsViewModel = viewModel()) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var snapshot by remember { mutableStateOf<DiagReportSnapshot?>(null) }
    var enabled by remember { mutableStateOf(true) }

    suspend fun reload() {
        val loaded = withContext(Dispatchers.IO) { DiagScreenData.load() }
        snapshot = loaded
        enabled = loaded.enabled
    }

    LaunchedEffect(Unit) {
        // The report holds a timing trail; earlier cache copies go off the main thread when the screen opens.
        withContext(Dispatchers.IO) { DiagReportShare.deleteOldReports(context) }
        reload()
    }

    // Lines arrive while the app is away: the screen, Share and Save must not keep an old snapshot.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { scope.launch { reload() } }

    val saveDocument = rememberLauncherForActivityResult(CreateExportDocument()) { uri ->
        val text = saveModel.takeSaveText()
        if (uri != null) {
            scope.launch {
                val saved = if (text != null) {
                    withContext(Dispatchers.IO) { DiagReportShare.save(context, uri, text) }
                } else {
                    false
                }
                snackbar.showSnackbar(resources.getString(saveResultMessage(saved, text)))
            }
        }
    }

    DiagnosticsScreen(
        snapshot = snapshot,
        enabled = enabled,
        snackbarHostState = snackbar,
        onBack = onBack,
        onToggle = { value ->
            // The switch moves at once; the marker file is written off the main thread.
            enabled = value
            scope.launch {
                val changed = withContext(Dispatchers.IO) { DiagScreenData.setEnabled(value) }
                if (changed) {
                    reload()
                } else {
                    enabled = !value
                    snackbar.showSnackbar(resources.getString(R.string.diag_toggle_failed))
                }
            }
        },
        onClear = {
            scope.launch {
                val cleared = withContext(Dispatchers.IO) { DiagScreenData.clear() }
                if (cleared) withContext(Dispatchers.IO) { DiagReportShare.scheduleDeleteReports(context) }
                reload()
                val message = if (cleared) R.string.diag_cleared else R.string.diag_clear_failed
                snackbar.showSnackbar(resources.getString(message))
            }
        },
        onRemoveAttachment = {
            scope.launch {
                val removed = withContext(Dispatchers.IO) { DiagScreenData.removeAttachment() }
                if (removed) withContext(Dispatchers.IO) { DiagReportShare.scheduleDeleteReports(context) }
                reload()
                val message = if (removed) R.string.diag_attachment_removed else R.string.diag_attachment_remove_failed
                snackbar.showSnackbar(resources.getString(message))
            }
        },
        onShare = {
            val text = snapshot?.text
            if (text != null) {
                scope.launch {
                    val shared = withContext(Dispatchers.IO) {
                        runCatching { DiagReportShare.share(context, text) }.isSuccess
                    }
                    if (!shared) snackbar.showSnackbar(resources.getString(R.string.diag_share_failed))
                }
            }
        },
        onSave = {
            val text = snapshot?.text
            if (text != null) {
                saveModel.beginSave(text)
                saveDocument.launch(ExportFile(DiagReportShare.SAVE_NAME, DiagReportShare.MIME))
            }
        },
    )
}

/**
 * Stateless screen: the logging switch, the attached-message row, Clear with a confirm, then every report line in a
 * LazyColumn. Share and Save sit in the overflow menu and always use the one [DiagReportSnapshot] shown.
 */
@Composable
private fun DiagnosticsScreen(
    snapshot: DiagReportSnapshot?,
    enabled: Boolean,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onClear: () -> Unit,
    onRemoveAttachment: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    UMessageScaffold(
        topBar = {
            UMessageTopBar(title = stringResource(R.string.diag_title), onBack = onBack) {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Symbols.MoreVert, contentDescription = stringResource(R.string.diag_more_options))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.diag_share)) },
                        leadingIcon = { Icon(Symbols.Upload, contentDescription = null) },
                        onClick = { menuOpen = false; onShare() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.diag_save)) },
                        leadingIcon = { Icon(Symbols.Description, contentDescription = null) },
                        onClick = { menuOpen = false; onSave() },
                    )
                }
            }
        },
        snackbarHostState = snackbarHostState,
    ) { padding ->
        val top = Modifier.padding(top = padding.calculateTopPadding())
        val report = snapshot
        if (report == null) {
            LoadingState(top)
        } else {
            val lines = remember(report.text) { reportLines(report.text) }
            Column(Modifier.fillMaxSize().then(top)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.diag_logging_title),
                    summary = stringResource(
                        if (enabled) R.string.diag_logging_on else R.string.diag_logging_off,
                    ),
                    icon = Symbols.Shield,
                    checked = enabled,
                    onCheckedChange = onToggle,
                )
                if (report.hasAttachment) {
                    SettingsRow(
                        title = stringResource(R.string.diag_remove_attachment),
                        summary = stringResource(R.string.diag_remove_attachment_summary),
                        icon = Symbols.Delete,
                        onClick = onRemoveAttachment,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.diag_report_heading),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { confirmClear = true }) {
                        Text(stringResource(R.string.diag_clear), color = MaterialTheme.colorScheme.error)
                    }
                }
                if (lines.isEmpty()) {
                    Text(
                        text = stringResource(R.string.diag_report_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = 16.dp + padding.calculateBottomPadding(),
                        ),
                    ) {
                        itemsIndexed(lines) { _, line ->
                            Text(
                                text = line,
                                // Left to right, but an attached Persian message keeps its own direction.
                                style = MaterialTheme.typography.bodySmall
                                    .copy(textDirection = TextDirection.ContentOrLtr),
                                textAlign = TextAlign.Left,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.diag_clear_title),
            message = stringResource(R.string.diag_clear_message),
            confirmLabel = stringResource(R.string.diag_clear_action),
            destructive = true,
            onConfirm = { confirmClear = false; onClear() },
            onDismiss = { confirmClear = false },
        )
    }
}

/** The report text as lines, with an empty report giving no lines rather than one blank one. */
internal fun reportLines(text: String): List<String> = if (text.isEmpty()) emptyList() else text.lines()
