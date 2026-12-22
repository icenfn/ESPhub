package io.esphub.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.esphub.app.core.linux.LinuxRuntime
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.esphub.app.R
import io.esphub.app.data.prefs.AppSettings
import io.esphub.app.ui.components.ActionRow
import io.esphub.app.ui.components.GroupHeader
import io.esphub.app.ui.components.SectionCard
import io.esphub.app.ui.components.SwitchRow
import io.esphub.app.ui.theme.Accent
import io.esphub.app.ui.theme.currentAccentSeed
import kotlinx.coroutines.launch

private const val PAGE_ABOUT = 1

@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    settings: AppSettings,
    onThemeMode: (String) -> Unit,
    onAccentKey: (String) -> Unit,
    onAutoReset: (Boolean) -> Unit,
    onUseStub: (Boolean) -> Unit,
    onCompressFirmware: (Boolean) -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onOpenLicenses: () -> Unit = {},
    onOpenLinuxTerminal: () -> Unit = {},
    onOpenLinuxCommandTest: () -> Unit = {},
    onOpenWorkspaceFiles: () -> Unit = {},
    onDeleteLinuxEnvironment: suspend () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var themeDialog by remember { mutableStateOf(false) }
    var accentDialog by remember { mutableStateOf(false) }
    var aboutPage by remember { mutableStateOf(-1) }
    var removeEnvironmentDialog by remember { mutableStateOf(false) }
    var removingEnvironment by remember { mutableStateOf(false) }
    var environmentError by remember { mutableStateOf<String?>(null) }
    val linux = remember(context) { LinuxRuntime(context) }
    var linuxInstalled by remember { mutableStateOf(linux.isUbuntuInstalled()) }
    LifecycleResumeEffect(linux) {
        linuxInstalled = linux.isUbuntuInstalled()
        onPauseOrDispose { }
    }

    val versionName = remember {
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.1.0" }.getOrDefault("0.1.0")
    }
    val versionCode = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        }.getOrDefault(1L)
    }

    val themeLabel = when (settings.themeMode) {
        "light" -> stringResource(R.string.label_light)
        "dark" -> stringResource(R.string.label_dark)
        else -> stringResource(R.string.label_follow_system)
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GroupHeader(stringResource(R.string.label_appearance))
        SectionCard {
            ActionRow(
                label = stringResource(R.string.label_theme_mode),
                subtitle = stringResource(R.string.msg_theme_subtitle),
                value = themeLabel,
                icon = Icons.Filled.Brightness6,
            ) { themeDialog = true }
            AccentColorRow(
                label = stringResource(R.string.label_theme_color_name),
                subtitle = stringResource(R.string.msg_theme_color_subtitle),
                color = currentAccentSeed(settings.accentKey),
                icon = Icons.Filled.ColorLens,
            ) { accentDialog = true }
        }

        GroupHeader(stringResource(R.string.label_flash))
        SectionCard {
            SwitchRow(
                label = stringResource(R.string.label_auto_reset),
                subtitle = stringResource(R.string.msg_auto_reset_subtitle),
                checked = settings.resetStrategy != "No",
                icon = Icons.Filled.Refresh,
            ) { onAutoReset(it) }
            SwitchRow(
                label = stringResource(R.string.label_stub_mode),
                subtitle = stringResource(R.string.msg_stub_mode_introduce),
                checked = settings.useStub,
                icon = Icons.Filled.Speed,
            ) { onUseStub(it) }
            SwitchRow(
                label = stringResource(R.string.label_compress_firmware),
                subtitle = stringResource(R.string.msg_compress_firmware_introduce),
                checked = settings.useStub && settings.compressFirmware,
                enabled = settings.useStub,
                icon = Icons.Filled.Compress,
            ) { onCompressFirmware(it) }
        }

        GroupHeader(stringResource(R.string.label_build_environment))
        SectionCard {
            ActionRow(
                label = stringResource(R.string.label_linux_terminal),
                subtitle = stringResource(R.string.msg_linux_terminal_subtitle),
                icon = Icons.Filled.Terminal,
            ) { onOpenLinuxTerminal() }
            ActionRow(
                label = stringResource(R.string.label_linux_command_test),
                subtitle = stringResource(R.string.msg_linux_command_test_subtitle),
                icon = Icons.Filled.Code,
            ) { onOpenLinuxCommandTest() }
            ActionRow(
                label = stringResource(R.string.workspace_title),
                subtitle = stringResource(R.string.workspace_location),
                icon = Icons.Filled.FolderOpen,
            ) { onOpenWorkspaceFiles() }
            if (linuxInstalled) {
                ActionRow(
                    label = stringResource(R.string.label_delete_linux_environment),
                    subtitle = stringResource(R.string.msg_delete_linux_environment_subtitle),
                    icon = Icons.Filled.Delete,
                ) { removeEnvironmentDialog = true }
            }
        }

        GroupHeader(stringResource(R.string.label_about))
        SectionCard {
            ActionRow(
                label = stringResource(R.string.label_version),
                subtitle = stringResource(R.string.msg_version_subtitle),
                value = versionName,
                icon = Icons.Filled.Info,
            ) { aboutPage = PAGE_ABOUT }
            ActionRow(
                label = stringResource(R.string.label_licenses),
                subtitle = stringResource(R.string.msg_licenses_subtitle),
                icon = Icons.Filled.Description,
            ) { onOpenLicenses() }
            ActionRow(
                label = stringResource(R.string.label_diagnostics),
                subtitle = stringResource(R.string.msg_diagnostics_subtitle),
                icon = Icons.Filled.BugReport,
            ) { onOpenDiagnostics() }
        }
    }

    if (themeDialog) {
        val options = listOf(
            stringResource(R.string.label_follow_system) to "system",
            stringResource(R.string.label_light) to "light",
            stringResource(R.string.label_dark) to "dark",
        )
        AlertDialog(
            onDismissRequest = { themeDialog = false },
            title = { Text(stringResource(R.string.label_theme_mode)) },
            text = {
                Column {
                    options.forEach { (label, value) ->
                        Text(
                            label,
                            Modifier.fillMaxWidth().clickable { onThemeMode(value); themeDialog = false }
                                .padding(vertical = 12.dp),
                            color = if (settings.themeMode == value) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            },
            confirmButton = {},
        )
    }

    if (accentDialog) {
        // 弹窗内只做暂存，点"应用"才落库，取消则整次改动作废
        var pendingKey by remember { mutableStateOf(settings.accentKey) }
        AlertDialog(
            onDismissRequest = { accentDialog = false },
            title = { Text(stringResource(R.string.label_theme_color_name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Accent.entries.chunked(4).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            row.forEach { accent ->
                                AccentOption(
                                    accent = accent,
                                    selected = pendingKey == accent.key,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    pendingKey = accent.key
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onAccentKey(pendingKey)
                    accentDialog = false
                }) { Text(stringResource(R.string.label_apply)) }
            },
            dismissButton = {
                TextButton(onClick = { accentDialog = false }) { Text(stringResource(R.string.label_cancel)) }
            },
        )
    }

    if (removeEnvironmentDialog) {
        AlertDialog(
            onDismissRequest = { if (!removingEnvironment) removeEnvironmentDialog = false },
            title = { Text(stringResource(R.string.label_delete_linux_environment)) },
            text = { Text(stringResource(R.string.msg_delete_linux_environment_confirm)) },
            confirmButton = {
                TextButton(
                    enabled = !removingEnvironment,
                    onClick = {
                        removingEnvironment = true
                        environmentError = null
                        scope.launch {
                            runCatching { onDeleteLinuxEnvironment() }
                                .onSuccess {
                                    removeEnvironmentDialog = false
                                    linuxInstalled = linux.isUbuntuInstalled()
                                }
                                .onFailure {
                                    environmentError = it.message ?: context.getString(R.string.msg_delete_linux_environment_failed)
                                    removeEnvironmentDialog = false
                                }
                            removingEnvironment = false
                        }
                    },
                ) {
                    Text(stringResource(if (removingEnvironment) R.string.label_executing else R.string.label_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { removeEnvironmentDialog = false }, enabled = !removingEnvironment) {
                    Text(stringResource(R.string.label_cancel))
                }
            },
        )
    }

    environmentError?.let { message ->
        AlertDialog(
            onDismissRequest = { environmentError = null },
            title = { Text(stringResource(R.string.label_action_failure)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { environmentError = null }) { Text(stringResource(R.string.label_confirm)) } },
        )
    }


    if (aboutPage >= 0) {
        AlertDialog(
            onDismissRequest = { aboutPage = -1 },
            title = { Text(stringResource(R.string.label_version)) },
            text = { Text(stringResource(R.string.msg_version_body, versionName, versionCode.toString()), style = MaterialTheme.typography.bodyMedium) },
            confirmButton = { TextButton(onClick = { aboutPage = -1 }) { Text(stringResource(R.string.label_i_know)) } },
        )
    }
}

/** 主题色入口行：文字在左，当前生效颜色的色点靠右。 */
@Composable
private fun AccentColorRow(
    label: String,
    subtitle: String,
    color: Color,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Swatch(color = color, selected = false, size = 20)
    }
}

@Composable
private fun AccentOption(accent: Accent, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Swatch(color = accent.base, selected = selected, size = 34)
        Text(
            stringResource(accent.labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun Swatch(color: Color, selected: Boolean, size: Int = 26) {
    Box {
        Surface(
            shape = CircleShape,
            color = color,
            modifier = Modifier.size(size.dp),
            border = BorderStroke(
                if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {}
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size((size * 0.55f).dp),
            )
        }
    }
}
