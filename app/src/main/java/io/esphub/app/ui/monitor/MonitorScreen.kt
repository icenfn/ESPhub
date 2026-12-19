package io.esphub.app.ui.monitor

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.R
import io.esphub.app.core.model.MonitorConnectionState
import io.esphub.app.ui.components.DropdownField
import io.esphub.app.ui.components.GroupHeader
import io.esphub.app.ui.components.SwitchRow
import io.esphub.app.ui.theme.MonospaceStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BAUD_RATES = listOf(115200, 230400, 460800, 576000, 921600, 1152000)

@Composable
fun MonitorScreen(viewModel: MonitorViewModel, flashViewModel: io.esphub.app.ui.flash.FlashViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }

    LaunchedEffect(state.lines.size, state.autoScroll, state.paused) {
        if (state.autoScroll && !state.paused && state.lines.isNotEmpty()) listState.scrollToItem(state.lines.lastIndex)
    }
    LaunchedEffect(state.snackbar) {
        state.snackbar?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeSnackbar()
        }
    }

    val connected = state.connection is MonitorConnectionState.Connected
    val filteredLines = remember(state.lines, state.search) {
        if (state.search.isBlank()) state.lines else state.lines.filter { it.text.contains(state.search, ignoreCase = true) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConnectionPanel(
                state = state,
                connected = connected,
                menuOpen = menuOpen,
                onMenu = { menuOpen = it },
                onConnect = viewModel::toggleConnection,
                onRefresh = viewModel::refreshDevices,
                onSelectDevice = viewModel::selectDevice,
                onOpenSettings = { settingsOpen = true },
                onClear = viewModel::clearBuffer,
            )

            Surface(
                Modifier.fillMaxWidth().weight(1f),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                tonalElevation = 1.dp,
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 5.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.monitor_log_title), style = MaterialTheme.typography.titleSmall)
                        Text("${filteredLines.size}/${state.lines.size}", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.droppedLines > 0) Text(" · ${state.droppedLines} dropped", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                            IconButton(onClick = { searchOpen = !searchOpen }) { Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.monitor_search)) }
                            IconButton(onClick = { viewModel.togglePause() }) {
                                Icon(if (state.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, contentDescription = stringResource(if (state.paused) R.string.monitor_resume else R.string.monitor_pause))
                            }
                            IconButton(onClick = {
                                viewModel.exportLog()?.let { text ->
                                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("serial log", text))
                                }
                            }) { Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.monitor_copy)) }
                            IconButton(onClick = viewModel::clearBuffer) { Icon(Icons.Filled.DeleteSweep, contentDescription = stringResource(R.string.monitor_clear)) }
                        }
                    }
                    if (searchOpen) {
                        OutlinedTextField(
                            value = state.search,
                            onValueChange = viewModel::setSearch,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                            singleLine = true,
                            label = { Text(stringResource(R.string.monitor_search)) },
                        )
                    }
                    if (filteredLines.isEmpty()) {
                        Box(Modifier.fillMaxSize().weight(1f), contentAlignment = Alignment.Center) {
                            Text(stringResource(if (state.lines.isEmpty()) R.string.monitor_no_data else R.string.monitor_no_match), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().weight(1f).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            items(filteredLines, key = { it.id }, contentType = { "serial-line" }) { line ->
                                MonitorLine(line, state.showTimestamps, state.hexMode)
                            }
                        }
                    }
                }
            }

            if (state.quickCommands.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.quickCommands.forEach { command ->
                        AssistChip(
                            onClick = { viewModel.send(command.payload, command.hex, command.appendNewline) },
                            label = { Text(command.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.input,
                    onValueChange = viewModel::setInput,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(if (state.hexMode) R.string.monitor_input_hint_hex else R.string.monitor_input_hint)) },
                    maxLines = 2,
                )
                Button(onClick = { viewModel.send() }, enabled = connected && state.input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                    Text(stringResource(R.string.monitor_send), Modifier.padding(start = 6.dp))
                }
            }
        }
    }

    if (settingsOpen) {
        ModalBottomSheet(onDismissRequest = { settingsOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.monitor_settings), style = MaterialTheme.typography.titleLarge)
                GroupHeader(stringResource(R.string.monitor_connection_section))
                DropdownField(label = stringResource(R.string.monitor_baud_rate), options = BAUD_RATES, selected = state.baudRate) {
                    viewModel.setBaudInput(it.toString())
                    viewModel.applyBaudRate()
                }
                GroupHeader(stringResource(R.string.monitor_display_section))
                SwitchRow(stringResource(R.string.monitor_display_mode), checked = state.hexMode) { viewModel.toggleHexMode() }
                SwitchRow(stringResource(R.string.monitor_timestamps), checked = state.showTimestamps) { viewModel.toggleTimestamps() }
                SwitchRow(stringResource(R.string.monitor_auto_scroll), checked = state.autoScroll) { viewModel.toggleAutoScroll() }
                SwitchRow(stringResource(R.string.monitor_add_newline), checked = state.newline) { viewModel.toggleNewline() }
                SwitchRow(stringResource(R.string.monitor_control_signals), checked = false) { viewModel.setControlSignals(it) }
                Text("RX ${state.rxBytes} B · TX ${state.txBytes} B", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 20.dp))
            }
        }
    }
}

@Composable
private fun ConnectionPanel(
    state: MonitorUiState,
    connected: Boolean,
    menuOpen: Boolean,
    onMenu: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onRefresh: () -> Unit,
    onSelectDevice: (Int) -> Unit,
    onOpenSettings: () -> Unit,
    onClear: () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.monitor_select_device), style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (val connection = state.connection) {
                            is MonitorConnectionState.Connected -> stringResource(R.string.monitor_connected, connection.name) + " · ${connection.baudRate} baud"
                            is MonitorConnectionState.Connecting -> stringResource(R.string.monitor_connecting)
                            is MonitorConnectionState.Error -> connection.message
                            else -> stringResource(R.string.monitor_disconnected)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.connection is MonitorConnectionState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.label_refresh)) }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.monitor_settings)) }
                IconButton(onClick = onConnect) {
                    Icon(if (connected) Icons.Filled.LinkOff else Icons.Filled.Link, contentDescription = stringResource(if (connected) R.string.monitor_disconnect else R.string.monitor_connect), tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { onMenu(true) }) { Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.monitor_settings)) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenu(false) }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.monitor_clear)) }, onClick = { onMenu(false); onClear() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.monitor_settings)) }, onClick = { onMenu(false); onOpenSettings() })
                }
            }
            if (state.devices.isNotEmpty()) {
                DropdownField(
                    label = stringResource(R.string.label_board),
                    options = state.devices,
                    selected = state.devices.firstOrNull { it.first == state.selectedDeviceId } ?: state.devices.first(),
                    display = { it.third },
                ) { onSelectDevice(it.first) }
            }
        }
    }
}

@Composable
private fun MonitorLine(line: LineEntry, showTimestamp: Boolean, hexMode: Boolean) {
    val accent = if (line.isRx) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(if (line.isRx) "RX" else "TX", modifier = Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelSmall, color = accent)
        if (showTimestamp) {
            Text(SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(line.timestampMs)), modifier = Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
        Text(if (hexMode) line.bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) } else line.text, style = MonospaceStyle, color = MaterialTheme.colorScheme.onSurface)
    }
}
