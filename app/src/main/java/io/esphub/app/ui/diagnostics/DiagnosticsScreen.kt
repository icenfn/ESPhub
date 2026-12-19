package io.esphub.app.ui.diagnostics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.esphub.app.R
import io.esphub.app.core.diagnostics.ErrorEntry
import io.esphub.app.core.diagnostics.ErrorLogStore
import io.esphub.app.core.diagnostics.Level
import io.esphub.app.ui.components.SectionCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 错误日志页：闪退与操作失败都在这一页，点任意一条看完整堆栈，可复制或分享。
 * 自带标题栏，刷新 / 自检 / 清空三个动作放在 actions 里。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(ErrorLogStore.list(context)) }
    var selected by remember { mutableStateOf<ErrorEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var testDialog by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    LaunchedEffect(Unit) { entries = ErrorLogStore.list(context) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.label_diagnostics)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.label_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { entries = ErrorLogStore.list(context) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.label_refresh))
                    }
                    IconButton(onClick = { testDialog = true }) {
                        Icon(Icons.Filled.BugReport, contentDescription = stringResource(R.string.label_test_log))
                    }
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = stringResource(R.string.label_clear_logs))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (entries.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.Inbox,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.width(56.dp).heightIn(min = 56.dp),
                        )
                        Text(
                            stringResource(R.string.msg_no_error_logs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            } else {
                Text(
                    "${stringResource(R.string.label_recent_logs)} (${entries.size})",
                    style = MaterialTheme.typography.titleSmall,
                )
                SectionCard {
                    entries.forEachIndexed { index, entry ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                selected = entry
                                detail = ErrorLogStore.read(context, entry.name)
                            }.padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (entry.level == Level.Fatal.value || entry.level == "闪退") MaterialTheme.colorScheme.errorContainer
                                else MaterialTheme.colorScheme.tertiaryContainer,
                            ) {
                                Text(
                                    entry.level.ifBlank { stringResource(R.string.label_level_error) },
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(entry.scene, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                Text(
                                    entry.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                )
                            }
                            Text(
                                fmt.format(Date(entry.millis)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        if (index != entries.lastIndex) HorizontalDivider()
                    }
                }
            }
        }
    }

    selected?.let { entry ->
        ModalBottomSheet(onDismissRequest = { selected = null }, sheetState = sheetState) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) {
                Text(stringResource(R.string.label_error_detail), style = MaterialTheme.typography.titleMedium)
                Text(entry.scene, style = MaterialTheme.typography.bodyMedium)
                Text(
                    fmt.format(Date(entry.millis)) + "  ·  " + entry.level,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = {
                        runCatching {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("esphub", detail))
                        }
                    }) { Text(stringResource(R.string.label_copy_log)) }
                    TextButton(onClick = {
                        ErrorLogStore.delete(context, entry.name)
                        selected = null
                        entries = ErrorLogStore.list(context)
                    }) { Text(stringResource(R.string.label_delete)) }
                }
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                )
                Box(Modifier.fillMaxWidth().heightIn(min = 24.dp))
            }
        }
    }

    if (testDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { testDialog = false },
            title = { Text(stringResource(R.string.label_test_log)) },
            text = { Text(stringResource(R.string.msg_test_log_confirm)) },
            confirmButton = {
                Button(onClick = {
                    testDialog = false
                    ErrorLogStore.log(context, io.esphub.app.core.diagnostics.Level.Error, "Diagnostics self-test", "Test log entry created by the user.")
                    entries = ErrorLogStore.list(context)
                }) { Text(stringResource(R.string.label_confirm)) }
            },
            dismissButton = { TextButton(onClick = { testDialog = false }) { Text(stringResource(R.string.label_cancel)) } },
        )
    }

    if (confirmClear) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.label_clear_logs)) },
            text = { Text(stringResource(R.string.msg_clear_logs_confirm, entries.size)) },
            confirmButton = {
                Button(onClick = {
                    ErrorLogStore.clear(context)
                    confirmClear = false
                    selected = null
                    entries = ErrorLogStore.list(context)
                }) { Text(stringResource(R.string.label_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.label_cancel)) } },
        )
    }
}
