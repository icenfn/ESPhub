package io.esphub.app.ui.terminal

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import io.esphub.app.R
import io.esphub.app.core.linux.LinuxInstallService
import io.esphub.app.core.linux.LinuxRuntime
import io.esphub.app.ui.nav.SubScreen

private class TerminalRefs {
    var client: EsphubTerminalClient? = null
    var view: TerminalView? = null
    var session: TerminalSession? = null
}

/** 终端页：首次进入询问安装，就绪后挂载 proot bash 的交互式终端。 */
@Composable
fun TerminalScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val state by LinuxRuntime.state.collectAsStateWithLifecycle()
    val refs = remember { TerminalRefs() }
    val modifiers = remember { KeyModifiers() }

    var showPrompt by remember { mutableStateOf(false) }
    var ctrlOn by remember { mutableStateOf(false) }
    var altOn by remember { mutableStateOf(false) }
    var sessionEnded by remember { mutableStateOf(false) }
    var clientReady by remember { mutableStateOf(false) }
    var restartTick by remember { mutableIntStateOf(0) }
    var sessionTick by remember { mutableIntStateOf(0) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 拒绝也不影响前台服务运行，仅通知不显示 */ }

    LaunchedEffect(Unit) {
        if (!LinuxRuntime.isInstalled(context)) showPrompt = true
    }

    LaunchedEffect(ctrlOn, altOn) {
        modifiers.ctrl = ctrlOn
        modifiers.alt = altOn
    }

    // 环境就绪（或点重启）后再建会话；attachSession 由 AndroidView.update 完成。
    LaunchedEffect(state.status, restartTick, clientReady) {
        if (state.status == LinuxRuntime.Status.READY && clientReady && refs.session == null) {
            refs.client?.let { client ->
                runCatching { LinuxRuntime.createSession(context, client) }
                    .onSuccess { refs.session = it; sessionEnded = false; sessionTick++ }
                    .onFailure { sessionEnded = true }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { refs.session?.finishIfRunning() }
    }

    fun write(bytes: ByteArray) { refs.session?.write(bytes, 0, bytes.size) }

    SubScreen(
        titleRes = R.string.label_terminal,
        onBack = onBack,
        actions = {
            IconButton(onClick = {
                refs.session?.finishIfRunning()
                refs.session = null
                restartTick++
            }) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.terminal_restart),
                )
            }
        },
    ) { modifier ->
        // 读取 sessionTick 确保 attach 时触发 update。
        @Suppress("UNUSED_VARIABLE") val tick = sessionTick
        Column(modifier.fillMaxSize()) {
            if (state.status == LinuxRuntime.Status.READY) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        val view = TerminalView(ctx, null)
                        val client = EsphubTerminalClient(ctx, modifiers) { sessionEnded = true }
                        view.setTerminalViewClient(client)
                        client.bind(view)
                        refs.client = client
                        refs.view = view
                        clientReady = true
                        view.setTextSize(13)
                        view.isFocusable = true
                        view.isFocusableInTouchMode = true
                        view.requestFocus()
                        view
                    },
                    update = { view ->
                        val session = refs.session
                        if (session != null && view.getCurrentSession() !== session) {
                            view.attachSession(session)
                            view.requestFocus()
                        }
                    },
                )
                KeyBar(
                    ctrlOn = ctrlOn,
                    altOn = altOn,
                    onCtrl = { ctrlOn = !ctrlOn },
                    onAlt = { altOn = !altOn },
                    onEsc = { write(byteArrayOf(0x1B)) },
                    onTab = { write(byteArrayOf(0x09)) },
                    onArrow = { code -> write("\u001b[$code".toByteArray()) },
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.terminal_waiting),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showPrompt) {
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text(stringResource(R.string.terminal_install_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.terminal_install_message,
                        "%.1f MB".format(LinuxRuntime.ARCHIVE_BYTES / 1024f / 1024f),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    LinuxInstallService.start(context)
                    showPrompt = false
                }) { Text(stringResource(R.string.label_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = onBack) { Text(stringResource(R.string.label_cancel)) }
            },
        )
    }

    when (state.status) {
        LinuxRuntime.Status.DOWNLOADING,
        LinuxRuntime.Status.EXTRACTING,
        LinuxRuntime.Status.CONFIGURING
        -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.terminal_installing)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${state.stage} · ${state.progress}%", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = { LinuxRuntime.cancel(); onBack() }) {
                    Text(stringResource(R.string.label_cancel))
                }
            },
        )
        LinuxRuntime.Status.FAILED -> AlertDialog(
            onDismissRequest = onBack,
            title = { Text(stringResource(R.string.label_action_failure)) },
            text = { Text(state.message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    LinuxInstallService.start(context)
                }) { Text(stringResource(R.string.label_retry)) }
            },
            dismissButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.label_cancel)) } },
        )
        else -> Unit
    }

    if (sessionEnded && state.status == LinuxRuntime.Status.READY && !showPrompt) {
        AlertDialog(
            onDismissRequest = { sessionEnded = false },
            title = { Text(stringResource(R.string.terminal_session_ended)) },
            text = { Text(stringResource(R.string.terminal_session_ended_message)) },
            confirmButton = {
                TextButton(onClick = {
                    refs.session?.finishIfRunning()
                    refs.session = null
                    sessionEnded = false
                    restartTick++
                }) { Text(stringResource(R.string.terminal_restart)) }
            },
            dismissButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.label_cancel)) } },
        )
    }
}

@Composable
private fun KeyBar(
    ctrlOn: Boolean,
    altOn: Boolean,
    onCtrl: () -> Unit,
    onAlt: () -> Unit,
    onEsc: () -> Unit,
    onTab: () -> Unit,
    onArrow: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A/B/C/D 对应终端的上/下/右/左 CSI 序列。
        listOf("↑" to "A", "↓" to "B", "→" to "C", "←" to "D").forEach { (label, code) ->
            KeyButton(label, onClick = { onArrow(code) })
        }
        KeyButton("Esc", onEsc)
        KeyButton("Tab", onTab)
        KeyButton("Ctrl", onCtrl, active = ctrlOn)
        KeyButton("Alt", onAlt, active = altOn)
    }
}

@Composable
private fun KeyButton(label: String, onClick: () -> Unit, active: Boolean = false) {
    if (active) {
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) { Text(label, style = MaterialTheme.typography.labelSmall) }
    } else {
        OutlinedButton(onClick = onClick) {
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}
