package io.esphub.app.ui.linux

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.or.oo.pr.engine.PdnEvent
import id.or.oo.pr.engine.PdnResult
import id.or.oo.pr.engine.PdnTerminal
import id.or.oo.pr.engine.PdnTerminalListener
import id.or.oo.pr.engine.PdnTerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

private val ansiEscape = Regex("\\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\\u0007]*(?:\\u0007|\\u001B\\\\))")

@Composable
fun LinuxTerminalScreen(modifier: Modifier = Modifier, onExit: () -> Unit) {
    val context = LocalContext.current
    val linux = remember(context) { LinuxRuntime(context) }
    val scope = rememberCoroutineScope()
    val output = remember { mutableStateListOf<String>() }
    val listState = rememberLazyListState()
    var command by remember { mutableStateOf("") }
    var mirror by remember { mutableStateOf(LinuxRuntime.MIRROR_OFFICIAL) }
    var needsInstall by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var terminalSession by remember { mutableStateOf<PdnTerminalSession?>(null) }
    var sessionStarting by remember { mutableStateOf(false) }
    val isArm64 = remember {
        Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "aarch64" }
    }

    fun appendOutput(text: String) {
        val clean = text.replace(ansiEscape, "").replace('\u0000', ' ').trimEnd()
        if (clean.isNotEmpty()) {
            output.add(clean)
            while (output.sumOf { it.length } > 48_000 && output.isNotEmpty()) output.removeAt(0)
        }
    }

    fun startTerminal() {
        if (terminalSession != null || sessionStarting || !linux.isUbuntuInstalled()) return
        sessionStarting = true
        scope.launch(Dispatchers.IO) {
            try {
                val session = PdnTerminal(linux.runtime).start(
                    linux.runtime.login("ubuntu"),
                    32,
                    100,
                    object : PdnTerminalListener {
                        override fun onOutput(data: ByteArray) {
                            val text = String(data, StandardCharsets.UTF_8)
                            scope.launch(Dispatchers.Main) { appendOutput(text) }
                        }

                        override fun onEvent(event: PdnEvent) = Unit

                        override fun onComplete(result: PdnResult) {
                            scope.launch(Dispatchers.Main) {
                                appendOutput("\n[终端会话已结束]")
                                terminalSession = null
                            }
                        }

                        override fun onFailure(failure: Exception) {
                            scope.launch(Dispatchers.Main) {
                                error = failure.message ?: "Linux 终端启动失败"
                            }
                        }
                    },
                )
                withContext(Dispatchers.Main) {
                    terminalSession = session
                    sessionStarting = false
                }
            } catch (failure: Exception) {
                withContext(Dispatchers.Main) {
                    error = failure.message ?: "Linux 终端启动失败"
                    sessionStarting = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!isArm64) {
            error = "内嵌 Linux 目前需要 ARM64（arm64-v8a）设备。"
        } else if (!linux.isUbuntuInstalled()) {
            needsInstall = true
        } else {
            startTerminal()
        }
    }

    DisposableEffect(linux) {
        onDispose {
            linux.cancelInstall()
            terminalSession?.let { session ->
                Thread({ runCatching { session.close() } }, "esphub-linux-terminal-close").start()
            }
            terminalSession = null
        }
    }

    LaunchedEffect(output.size) {
        if (output.isNotEmpty()) listState.animateScrollToItem(output.lastIndex)
    }

    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            if (installing) {
                Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator()
                        Text("正在下载并安装 Ubuntu 24.04…")
                    }
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(output.size) { index -> TerminalLine(output[index]) }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(12.dp),
                ) {
                    if (output.isEmpty()) item { TerminalLine("Ubuntu 24.04 · ARM64") }
                    items(output.size) { index -> TerminalLine(output[index]) }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicTextField(
                value = command,
                onValueChange = { command = it },
                modifier = Modifier.weight(1f).background(
                    MaterialTheme.colorScheme.surfaceVariant,
                    RoundedCornerShape(10.dp),
                ).padding(horizontal = 12.dp, vertical = 12.dp),
                enabled = terminalSession != null,
                singleLine = true,
                textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { sendCommand(command, terminalSession, scope) { command = "" } }),
                decorationBox = { inner ->
                    Box {
                        if (command.isEmpty()) Text("输入命令…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        inner()
                    }
                },
            )
            OutlinedButton(onClick = {
                terminalSession?.let { session ->
                    scope.launch(Dispatchers.IO) { runCatching { writeAll(session, byteArrayOf(3)) } }
                }
            }, enabled = terminalSession != null) { Text("Ctrl+C") }
            Button(
                onClick = { sendCommand(command, terminalSession, scope) { command = "" } },
                enabled = terminalSession != null && command.isNotBlank(),
            ) { Text("发送") }
        }
        if (sessionStarting) Text("正在启动 Ubuntu…", style = MaterialTheme.typography.bodySmall)
        if (installing) {
            TextButton(
                onClick = {
                    linux.cancelInstall()
                    installing = false
                    onExit()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("取消安装") }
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
                    output.clear()
                    scope.launch {
                        try {
                            linux.installUbuntu(mirror) { line ->
                                scope.launch(Dispatchers.Main) { appendOutput(line) }
                            }
                            installing = false
                            startTerminal()
                        } catch (failure: Exception) {
                            installing = false
                            error = failure.message ?: "Ubuntu 安装失败"
                        }
                    }
                }) { Text("确认并安装") }
            },
            dismissButton = {
                TextButton(onClick = { needsInstall = false; onExit() }) { Text("取消并退出") }
            },
        )
    }

    error?.let { message ->
        AlertDialog(
            onDismissRequest = {
                error = null
                if (!isArm64) onExit()
                else if (!linux.isUbuntuInstalled()) needsInstall = true
                else startTerminal()
            },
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
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected == value, onClick = { onSelect(value) })
        Text(label, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun TerminalLine(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    )
}

private fun sendCommand(
    value: String,
    session: PdnTerminalSession?,
    scope: kotlinx.coroutines.CoroutineScope,
    clear: () -> Unit,
) {
    val activeSession = session ?: return
    if (value.isBlank()) return
    val bytes = (value + "\n").toByteArray(StandardCharsets.UTF_8)
    scope.launch(Dispatchers.IO) { runCatching { writeAll(activeSession, bytes) } }
    clear()
}

private suspend fun writeAll(session: PdnTerminalSession, bytes: ByteArray) {
    var offset = 0
    while (offset < bytes.size) {
        val count = session.write(bytes.copyOfRange(offset, bytes.size))
        if (count > 0) offset += count else kotlinx.coroutines.delay(10)
    }
}
