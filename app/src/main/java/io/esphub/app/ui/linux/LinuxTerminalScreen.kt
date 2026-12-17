package io.esphub.app.ui.linux

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import id.or.oo.pr.engine.PdnEvent
import id.or.oo.pr.engine.PdnResult
import id.or.oo.pr.engine.PdnTerminal
import id.or.oo.pr.engine.PdnTerminalListener
import id.or.oo.pr.engine.PdnTerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LinuxTerminalScreen(modifier: Modifier = Modifier, onExit: () -> Unit) {
    val context = LocalContext.current
    val linux = remember(context) { LinuxRuntime(context) }
    val scope = rememberCoroutineScope()
    val terminalView = remember { mutableStateOf<PdnTerminalView?>(null) }
    val pendingOutput = remember { ArrayDeque<ByteArray>() }
    var mirror by remember { mutableStateOf(LinuxRuntime.MIRROR_OFFICIAL) }
    var needsInstall by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("正在启动…") }
    var error by remember { mutableStateOf<String?>(null) }
    var sessionStarting by remember { mutableStateOf(false) }
    var terminalSession by remember { mutableStateOf<PdnTerminalSession?>(null) }
    val currentTerminalSession by rememberUpdatedState(terminalSession)
    var controlModifier by remember { mutableStateOf(false) }
    var altModifier by remember { mutableStateOf(false) }
    val isArm64 = remember { Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "aarch64" } }

    fun startTerminal() {
        if (terminalSession != null || sessionStarting || !linux.isUbuntuInstalled()) return
        sessionStarting = true
        status = "正在启动 Ubuntu…"
        scope.launch(Dispatchers.IO) {
            try {
                val session = PdnTerminal(linux.runtime).start(
                    linux.runtime.login("ubuntu"),
                    32,
                    100,
                    object : PdnTerminalListener {
                        override fun onOutput(data: ByteArray) {
                            val copy = data.copyOf()
                            scope.launch(Dispatchers.Main) {
                                val view = terminalView.value
                                if (view == null) {
                                    if (pendingOutput.sumOf { it.size } + copy.size <= 256 * 1024) pendingOutput.addLast(copy)
                                } else view.feed(copy)
                            }
                        }

                        override fun onEvent(event: PdnEvent) = Unit

                        override fun onComplete(result: PdnResult) {
                            scope.launch(Dispatchers.Main) {
                                status = "会话已结束"
                                terminalSession = null
                            }
                        }

                        override fun onFailure(failure: Exception) {
                            scope.launch(Dispatchers.Main) {
                                status = "启动失败"
                                error = failure.message ?: "Linux 终端启动失败"
                                terminalSession = null
                            }
                        }
                    },
                )
                withContext(Dispatchers.Main) {
                    terminalSession = session
                    sessionStarting = false
                    status = "Ubuntu · ARM64"
                    terminalView.value?.attach(session)
                }
            } catch (failure: Exception) {
                withContext(Dispatchers.Main) {
                    status = "启动失败"
                    error = failure.message ?: "Linux 终端启动失败"
                    sessionStarting = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!isArm64) error = "内嵌 Linux 目前需要 ARM64（arm64-v8a）设备。"
        else if (!linux.isUbuntuInstalled()) needsInstall = true
        else startTerminal()
    }

    DisposableEffect(linux) {
        onDispose {
            linux.cancelInstall()
            terminalView.value?.detach()
            currentTerminalSession?.let { session ->
                Thread({ runCatching { session.close() } }, "esphub-linux-terminal-close").start()
            }
            terminalSession = null
        }
    }

    Column(modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(50)) {
                Text("●", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), color = MaterialTheme.colorScheme.onPrimary)
            }
            Text(status, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text("Ubuntu 24.04", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color(0xFF0F1319), RoundedCornerShape(10.dp)),
            factory = { viewContext ->
                PdnTerminalView(viewContext).also { view ->
                    terminalView.value = view
                    terminalSession?.let(view::attach)
                    while (pendingOutput.isNotEmpty()) view.feed(pendingOutput.removeFirst())
                }
            },
            update = { view ->
                terminalView.value = view
                terminalSession?.let(view::attach)
                if (pendingOutput.isNotEmpty()) {
                    while (pendingOutput.isNotEmpty()) view.feed(pendingOutput.removeFirst())
                }
            },
        )

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 7.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KeyChip("ESC") { terminalView.value?.sendEscape() }
            KeyChip("TAB") { terminalView.value?.sendTab() }
            KeyChip("CTRL", selected = controlModifier) {
                controlModifier = !controlModifier
                terminalView.value?.toggleControl()
            }
            KeyChip("ALT", selected = altModifier) {
                altModifier = !altModifier
                terminalView.value?.toggleAlt()
            }
            KeyChip("↑") { terminalView.value?.sendArrow("up") }
            KeyChip("↓") { terminalView.value?.sendArrow("down") }
            KeyChip("←") { terminalView.value?.sendArrow("left") }
            KeyChip("→") { terminalView.value?.sendArrow("right") }
            KeyChip("粘贴") { terminalView.value?.pasteFromClipboard() }
        }
    }

    if (needsInstall) {
        AlertDialog(
            onDismissRequest = { needsInstall = false; onExit() },
            title = { Text("需要安装 Ubuntu Base") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("首次使用需下载 Ubuntu 24.04 ARM64 Base，${LinuxRuntime.UBUNTU_ARCHIVE_SIZE}。还需要预留解压空间。请选择下载源：")
                    SourceChoice("Ubuntu 官方源", LinuxRuntime.MIRROR_OFFICIAL, mirror) { mirror = it }
                    SourceChoice("清华大学 TUNA 镜像", LinuxRuntime.MIRROR_TUNA, mirror) { mirror = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    needsInstall = false
                    installing = true
                    status = "正在下载并安装…"
                    scope.launch {
                        try {
                            linux.installUbuntu(mirror) { }
                            installing = false
                            startTerminal()
                        } catch (failure: Exception) {
                            installing = false
                            error = failure.message ?: "Ubuntu 安装失败"
                        }
                    }
                }) { Text("确认并安装") }
            },
            dismissButton = { TextButton(onClick = { needsInstall = false; onExit() }) { Text("取消并退出") } },
        )
    }

    if (installing || sessionStarting) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(if (installing) "正在准备 Ubuntu" else "正在启动终端") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(if (installing) "下载、校验并解压 Ubuntu Base…" else "正在启动交互式 shell…")
                }
            },
            confirmButton = {
                if (installing) {
                    TextButton(onClick = { linux.cancelInstall(); installing = false; onExit() }) { Text("取消") }
                }
            },
        )
    }

    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null; if (!isArm64) onExit() },
            title = { Text("Linux 终端") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    error = null
                    if (!isArm64) onExit()
                    else if (!linux.isUbuntuInstalled()) needsInstall = true
                    else startTerminal()
                }) { Text(if (isArm64) "重试" else "返回") }
            },
        )
    }
}

@Composable
private fun SourceChoice(label: String, value: String, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.RadioButton(selected = selected == value, onClick = { onSelect(value) })
        Text(label)
    }
}

@Composable
private fun KeyChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.background(
        if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        RoundedCornerShape(7.dp),
    )) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
