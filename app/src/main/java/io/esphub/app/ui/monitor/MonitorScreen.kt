package io.esphub.app.ui.monitor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Send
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.R
import io.esphub.app.core.model.MonitorConnectionState
import io.esphub.app.ui.components.DropdownField
import io.esphub.app.ui.components.GroupHeader
import io.esphub.app.ui.components.SpacerH
import io.esphub.app.ui.components.SwitchRow
import io.esphub.app.ui.theme.MonospaceStyle

private val BAUD_RATES = listOf(115200, 230400, 460800, 576000, 921600, 1152000)

/**
 */
@Composable
fun MonitorScreen(viewModel: MonitorViewModel, flashViewModel: io.esphub.app.ui.flash.FlashViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var menuOpen by remember { mutableStateOf(false) }
    var sheetOpen by remember { mutableStateOf(false) }

    LaunchedEffect(state.lines.size, state.autoScroll) {
        if (state.autoScroll && state.lines.isNotEmpty()) listState.scrollToItem(state.lines.lastIndex)
    }

    val connected = state.connection is MonitorConnectionState.Connected

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            shape = MaterialTheme.shapes.large,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.monitor_select_device), style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (val c = state.connection) {
                            is MonitorConnectionState.Connected -> stringResource(R.string.monitor_connected, c.name) + " · ${c.baudRate}"
                            is MonitorConnectionState.Connecting -> stringResource(R.string.monitor_connecting)
                            is MonitorConnectionState.Error -> c.message
                            else -> stringResource(R.string.monitor_disconnected)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { viewModel.toggleConnection() }) {
                    Icon(
                        if (connected) Icons.Filled.LinkOff else Icons.Filled.Link,
                        contentDescription = stringResource(if (connected) R.string.monitor_disconnect else R.string.monitor_connect),
                        tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.monitor_settings))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.monitor_settings)) },
                        onClick = { menuOpen = false; sheetOpen = true },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.monitor_clear)) },
                        onClick = { menuOpen = false; viewModel.clearBuffer() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.monitor_connect)) },
                        onClick = { menuOpen = false; viewModel.refreshDevices() },
                    )
                }
            }
            if (state.devices.size > 1) {
                Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                    DropdownField(
                        label = stringResource(R.string.label_board),
                        options = state.devices,
                        selected = state.devices.firstOrNull { it.first == state.selectedDeviceId } ?: state.devices.first(),
                        display = { it.third },
                        modifier = Modifier.fillMaxWidth(),
                    ) { viewModel.selectDevice(it.first) }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.lines.isEmpty()) {
                Text(
                    stringResource(R.string.monitor_no_data),
                    modifier = Modifier.fillMaxWidth().align(Alignment.Center),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(items = state.lines, key = { it.id }, contentType = { "log" }) { line ->
                        Text(
                            line.text,
                            style = MonospaceStyle,
                            color = if (line.isRx) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                        )
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.input,
                onValueChange = { viewModel.setInput(it) },
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(stringResource(if (state.hexMode) R.string.monitor_input_hint_hex else R.string.monitor_input_hint))
                },
                maxLines = 3,
            )
            Button(onClick = { viewModel.send() }) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                SpacerH(6)
                Text(stringResource(R.string.monitor_send))
            }
        }
    }

    if (sheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { sheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                GroupHeader(stringResource(R.string.monitor_connection_section))
                DropdownField(
                    label = stringResource(R.string.monitor_baud_rate),
                    options = BAUD_RATES,
                    selected = state.baudRate,
                ) { viewModel.setBaudInput(it.toString()); viewModel.applyBaudRate() }

                GroupHeader(stringResource(R.string.monitor_display_section))
                SwitchRow(stringResource(R.string.monitor_display_mode), checked = state.hexMode) { viewModel.toggleHexMode() }
                SwitchRow(stringResource(R.string.monitor_add_newline), checked = state.newline) { viewModel.toggleNewline() }
                SwitchRow(stringResource(R.string.monitor_auto_scroll), checked = state.autoScroll) { viewModel.toggleAutoScroll() }
                SwitchRow(stringResource(R.string.monitor_control_signals), checked = false) { viewModel.setControlSignals(it) }

                GroupHeader(stringResource(R.string.monitor_status))
                Text(
                    "RX ${state.rxBytes} B · TX ${state.txBytes} B",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.clearBuffer() }, modifier = Modifier.widthIn(min = 120.dp)) {
                        Text(stringResource(R.string.monitor_clear_buffer))
                    }
                }
            }
        }
    }
}
