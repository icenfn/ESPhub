package io.esphub.app.ui.dump

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.R
import io.esphub.app.core.esp.Chip
import io.esphub.app.ui.components.DevicePickerDialog
import io.esphub.app.ui.components.DropdownField
import io.esphub.app.ui.components.GroupHeader
import io.esphub.app.ui.components.ProgressSheet
import io.esphub.app.ui.components.SectionCard
import io.esphub.app.ui.components.SpacerH
import io.esphub.app.ui.components.SwitchRow
import io.esphub.app.ui.flash.FlashViewModel

private val BAUD_RATES = listOf(115200, 230400, 460800, 576000, 921600, 1152000)
private val PRESET_ADDRESSES = listOf("0", "8000", "10000", "e0000")
private val PRESET_SIZES = listOf("128K", "256K", "512K", "1024K", "2M", "4M", "8M", "16M", "32M")

/**
 * 导出页：填好参数点导出，此时才弹出设备选择；导出结果在原地下架为可分享文件。
 */
@Composable
fun DumpScreen(viewModel: FlashViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pickDevice by remember { mutableStateOf(false) }
    val autoText = stringResource(R.string.label_auto)

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GroupHeader(stringResource(R.string.label_dump))
            SectionCard {
                DropdownField(
                    label = stringResource(R.string.dump_address),
                    options = PRESET_ADDRESSES,
                    selected = state.dumpAddress,
                    display = { "0x${it.uppercase()}" },
                ) { viewModel.setDumpAddress(it) }
                DropdownField(
                    label = stringResource(R.string.dump_size),
                    options = PRESET_SIZES.indices.toList(),
                    selected = state.dumpSizeIndex,
                    display = { PRESET_SIZES[it] },
                ) { viewModel.setDumpSizeIndex(it) }
            }

            SectionCard {
                DropdownField(
                    label = stringResource(R.string.label_chip_model),
                    options = listOf<Chip?>(null) + Chip.entries,
                    selected = state.chip,
                    display = { it?.label ?: autoText },
                    onSelect = { viewModel.setChip(it) },
                )
                DropdownField(
                    label = stringResource(R.string.label_baudrate),
                    options = BAUD_RATES,
                    selected = state.baudRate,
                ) { viewModel.setBaudRate(it) }
                SwitchRow(
                    label = stringResource(R.string.label_stub_mode),
                    subtitle = stringResource(R.string.msg_stub_mode_introduce),
                    checked = state.useStub,
                ) { viewModel.setUseStub(it) }
            }

            state.dumpFile?.let { file ->
                SectionCard(
                    title = file.name,
                    subtitle = "%,d B".format(file.length()),
                    trailing = {
                        TextButton(onClick = {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "application/octet-stream"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, context.getString(R.string.label_share)))
                        }) {
                            Icon(Icons.Filled.Share, contentDescription = null)
                            SpacerH(4)
                            Text(stringResource(R.string.label_share))
                        }
                    },
                ) {
                    Text(stringResource(R.string.label_action_done), style = MaterialTheme.typography.bodySmall)
                }
            }

            SpacerH(72)
        }

        ExtendedFloatingActionButton(
            onClick = { if (!state.busy) pickDevice = true },
            icon = { Icon(Icons.Filled.Upload, contentDescription = null) },
            text = { Text(stringResource(R.string.label_dump)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        )
    }

    if (pickDevice) {
        DevicePickerDialog(
            title = stringResource(R.string.label_select_device),
            devices = state.devices,
            onDismiss = { pickDevice = false },
            onPick = { deviceId ->
                pickDevice = false
                viewModel.selectDevice(deviceId)
                viewModel.startDump()
            },
        )
    }

    ProgressSheet(
        visible = (state.busy || state.logs.isNotEmpty()) && state.error == null,
        title = stringResource(R.string.label_dumping),
        stageLabel = state.stageLabel,
        percent = state.progress,
        message = state.message,
        logs = state.logs,
        failed = state.logsFailed,
        onDismiss = { viewModel.clearError() },
    )

    state.error?.let { message ->
        AlertDialog(
            onDismissRequest = { viewModel.clearError() },
            title = { Text(stringResource(R.string.label_action_failure)) },
            text = { Text(stringResource(R.string.msg_error_see_log)) },
            confirmButton = { TextButton(onClick = { viewModel.clearError() }) { Text(stringResource(R.string.label_confirm)) } },
        )
    }
}
