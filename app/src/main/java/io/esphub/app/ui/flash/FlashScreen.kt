package io.esphub.app.ui.flash

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Description
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.R
import io.esphub.app.core.esp.Chip
import io.esphub.app.core.model.FirmwareFile
import io.esphub.app.core.model.FirmwareKind
import io.esphub.app.core.model.FlashStage
import io.esphub.app.core.model.FlashStatus
import io.esphub.app.ui.components.ActionRow
import io.esphub.app.ui.components.DevicePickerDialog
import io.esphub.app.ui.components.DropdownField
import io.esphub.app.ui.components.GroupHeader
import io.esphub.app.ui.components.MetaChip
import io.esphub.app.ui.components.ProgressSheet
import io.esphub.app.ui.components.SectionCard
import io.esphub.app.ui.monitor.MonitorViewModel
import io.esphub.app.ui.theme.HexInputKeyboard
import java.io.File

private val BAUD_RATES = listOf(115200, 230400, 460800, 576000, 921600, 1152000, 1500000, 2000000, 3000000)

/** 常用起始地址，单位字节；分区表 / 引导 / 应用 / 大容量分区。 */
private val ADDRESS_PRESETS = listOf(0x0L, 0x8000L, 0x10000L, 0xE0000L)

/**
 * 导入页：先选固件，再点烧录，此时才弹出设备选择。
 * 页面本身不常驻设备状态，避免插拔时整页重组。
 */
@Composable
fun FlashScreen(viewModel: FlashViewModel, monitorViewModel: MonitorViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pickerFor by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<FirmwareFile?>(null) }
    val autoText = stringResource(R.string.label_auto)
    val autoLabel: (Chip?) -> String = { it?.label ?: autoText }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val files = uris.orEmpty().mapNotNull { uri -> copyToCache(context, uri) }
        viewModel.addFiles(files)
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GroupHeader(stringResource(R.string.label_firmware_file))
            SectionCard(
                title = stringResource(R.string.label_firmware_file),
                // 列表为空时整张卡片可点，直接进入文件选择；已有文件时不绑点击，避免误触换掉列表
                modifier = if (state.files.isEmpty()) Modifier.clickable { pick.launch(arrayOf("*/*")) } else Modifier,
                trailing = {
                    IconButton(onClick = { pick.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.label_add_firmware))
                    }
                },
                subtitle = if (state.files.isEmpty()) {
                    stringResource(R.string.msg_pick_firmware_first)
                } else {
                    stringResource(R.string.label_firmware_count, state.files.size)
                },
            ) {
                state.files.forEach { file ->
                    FirmwareRow(
                        file = file,
                        onEdit = { editing = file },
                        onRemove = { viewModel.removeFile(file.path) },
                    )
                }
            }

            GroupHeader(stringResource(R.string.label_options))
            SectionCard {
                DropdownField(
                    label = stringResource(R.string.label_chip_model),
                    options = listOf<Chip?>(null) + Chip.entries,
                    selected = state.chip,
                    display = autoLabel,
                    onSelect = { viewModel.setChip(it) },
                )
                DropdownField(
                    label = stringResource(R.string.label_baudrate),
                    options = BAUD_RATES,
                    selected = state.baudRate,
                    display = { it.toString() },
                    onSelect = { viewModel.setBaudRate(it) },
                )
            }

        }

        // 只有选好固件才出现烧录入口
        if (state.files.isNotEmpty()) {
            ExtendedFloatingActionButton(
                onClick = { pickerFor = "flash" },
                icon = { Icon(Icons.Filled.Download, contentDescription = null) },
                text = { Text(stringResource(R.string.label_flash_now)) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            )
        }
    }

    if (pickerFor == "flash") {
        DevicePickerDialog(
            title = stringResource(R.string.label_select_device),
            devices = state.devices,
            onDismiss = { pickerFor = null },
            onPick = { deviceId ->
                pickerFor = null
                viewModel.selectDevice(deviceId)
                viewModel.connectAndFlash(deviceId)
            },
        )
    }

    editing?.let { file ->
        AddressDialog(
            file = file,
            onDismiss = { editing = null },
            onApply = { address ->
                viewModel.setFileAddress(file.path, address)
                editing = null
            },
        )
    }

    ProgressSheet(
        visible = state.busy,
        title = stringResource(R.string.label_executing),
        stageLabel = state.stageLabel,
        percent = state.progress,
        message = state.message,
        logs = state.logs,
    )

    state.error?.let { message ->
        AlertDialog(
            onDismissRequest = { viewModel.clearError() },
            title = { Text(stringResource(R.string.label_action_failure)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { viewModel.clearError() }) { Text(stringResource(R.string.label_confirm)) } },
        )
    }
}

/** 每个文件独立成卡，元信息与可编辑地址分层展示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FirmwareRow(file: FirmwareFile, onEdit: () -> Unit, onRemove: () -> Unit) {
    val kind = file.meta?.kind ?: file.detectedKind
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Icon(Icons.Filled.Description, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(7.dp).size(18.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        file.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        file.size.humanSize(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.label_delete))
                }
            }
            Surface(
                onClick = onEdit,
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("0x" + file.address.toString(16).uppercase(), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelMedium)
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.label_edit_address), modifier = Modifier.size(14.dp))
                }
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MetaChip(kindLabel(kind))
                file.meta?.target?.let { MetaChip(it) }
                file.meta?.idfVersion?.let { MetaChip("IDF $it") }
                file.meta?.buildTime?.let { MetaChip(it) }
            }
        }
    }
}

/** 修改起始地址：十六进制输入 + 常用地址快捷选择。 */
@Composable
private fun AddressDialog(file: FirmwareFile, onDismiss: () -> Unit, onApply: (Long) -> Unit) {
    var text by remember { mutableStateOf(file.address.toString(16)) }
    var invalid by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.label_edit_address)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(file.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it.filter { c -> c.isDigit() || c in 'a'..'f' || c in 'A'..'F' }
                        invalid = false
                    },
                    label = { Text(stringResource(R.string.label_address_hex)) },
                    singleLine = true,
                    isError = invalid,
                    supportingText = if (invalid) ({ Text(stringResource(R.string.msg_invalid_flash_address)) }) else null,
                    keyboardOptions = HexInputKeyboard,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ADDRESS_PRESETS.forEach { preset ->
                        Surface(
                            onClick = {
                                text = preset.toString(16)
                                invalid = false
                            },
                            shape = CircleShape,
                            border = BorderStroke(
                                1.dp,
                                if (text.equals(preset.toString(16), true)) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                            ),
                        ) {
                            Text(
                                "0x" + preset.toString(16).uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = text.toLongOrNull(16)
                if (value == null || value > 0x1F_FF_FF_FF || value % 0x1000L != 0L) {
                    invalid = true
                } else {
                    onApply(value)
                }
            }) { Text(stringResource(R.string.label_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.label_cancel)) } },
    )
}

/** 把选中的文档复制到缓存，烧录时按路径读取，不受 SAF 临时授权过期影响。 */
private fun copyToCache(context: android.content.Context, uri: Uri): File? = runCatching {
    val dir = File(context.cacheDir, "firmware/").apply { mkdirs() }
    val name = queryDisplayName(context, uri) ?: "firmware.bin"
    // 同名文件各自放进独立目录，展示名保持用户看到的原始文件名
    val target = File(File(dir, java.util.UUID.randomUUID().toString()), name)
    target.parentFile?.mkdirs()
    context.contentResolver.openInputStream(uri)?.use { input ->
        target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
    } ?: return null
    target
}.getOrNull()

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
}.getOrNull()

/** 类型标签固定用英文，固件本身是跨平台的构建产物，翻译反而容易造成歧义。 */
private fun kindLabel(kind: FirmwareKind): String = when (kind) {
    FirmwareKind.App -> "App"
    FirmwareKind.Bootloader -> "Bootloader"
    FirmwareKind.PartitionTable -> "Partition Table"
    FirmwareKind.OtaData -> "OTA Data"
    FirmwareKind.Factory -> "Factory"
    FirmwareKind.RawData -> "Raw Data"
    FirmwareKind.Unknown -> "Unknown"
}

private fun Long.humanSize(): String = when {
    this >= 16 * 1024 * 1024 -> "%.1f MB".format(this / 1048576f)
    this >= 1024 * 1024 -> "%.2f MB".format(this / 1048576f)
    this >= 1024 -> "%d KB".format(this / 1024)
    else -> "$this B"
}

@Composable
private fun BusyDot() = CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
