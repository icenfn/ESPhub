package io.esphub.app.ui.linux

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.esphub.app.core.linux.LinuxRuntime
import id.or.oo.pr.engine.PdnEvent
import id.or.oo.pr.engine.PdnListener
import id.or.oo.pr.engine.PdnOperations
import id.or.oo.pr.engine.PdnResult
import id.or.oo.pr.engine.PdnTask
import java.nio.charset.StandardCharsets

@Composable
fun LinuxCommandTestScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val linux = remember(context) { LinuxRuntime(context) }
    val operations = remember(linux) { PdnOperations(linux.runtime) }
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val logs = remember { mutableStateListOf<String>() }
    val listState = rememberLazyListState()
    var command by remember { mutableStateOf("uname -a && echo --- && cat /etc/os-release | head -n 5") }
    var runningTask by remember { mutableStateOf<PdnTask?>(null) }
    var status by remember { mutableStateOf("空闲") }
    val isArm64 = remember { Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "aarch64" } }
    val installed = remember { mutableStateOf(linux.isUbuntuInstalled()) }

    fun append(line: String) {
        if (line.isBlank()) return
        logs.add(line.trimEnd())
        while (logs.size > 400) logs.removeAt(0)
    }

    DisposableEffect(Unit) {
        onDispose { runningTask?.cancel() }
    }

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) listState.animateScrollToItem(logs.lastIndex)
    }

    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("无终端异步执行（PdnOperations.start）", style = MaterialTheme.typography.titleSmall)
        Text(
            "用于测试后台执行 Linux 命令，不打开 PTY 终端页面。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        when {
            !isArm64 -> Text("当前设备不是 ARM64，内嵌 Linux 不可用。", color = MaterialTheme.colorScheme.error)
            !installed.value -> Text("未检测到 Ubuntu。请先在“Linux 终端”中完成安装。", color = MaterialTheme.colorScheme.error)
        }

        BasicTextField(
            value = command,
            onValueChange = { command = it },
            modifier = Modifier.fillMaxWidth().background(
                MaterialTheme.colorScheme.surfaceVariant,
                RoundedCornerShape(10.dp),
            ).padding(horizontal = 12.dp, vertical = 12.dp),
            enabled = runningTask == null,
            textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace),
            decorationBox = { inner ->
                if (command.isEmpty()) Text("输入要执行的 shell 命令…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                inner()
            },
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    val cmd = command.trim()
                    if (cmd.isEmpty() || runningTask != null) return@Button
                    installed.value = linux.isUbuntuInstalled()
                    if (!installed.value) {
                        status = "未安装 Ubuntu"
                        append("[错误] 未检测到 Ubuntu，请先安装。")
                        return@Button
                    }
                    logs.clear()
                    status = "运行中…"
                    append("$ $cmd")
                    val task = operations.start(
                        linux.runtime.exec("ubuntu", listOf("/bin/sh", "-lc", cmd)),
                        object : PdnListener {
                            override fun onEvent(event: PdnEvent) {
                                val msg = when (event.type) {
                                    "stage" -> "[阶段] ${event.stage ?: ""}"
                                    "progress" -> {
                                        val percent = event.percent?.let { " $it%" } ?: ""
                                        "[进度]${percent} ${event.message ?: ""}".trim()
                                    }
                                    "error" -> "[事件错误] ${event.message ?: event.code ?: "unknown"}"
                                    else -> null
                                }
                                if (!msg.isNullOrBlank()) append(msg)
                            }

                            override fun onStdout(data: ByteArray) {
                                String(data, StandardCharsets.UTF_8).lines()
                                    .filter { it.isNotEmpty() }
                                    .forEach { append(it) }
                            }

                            override fun onStderr(data: ByteArray) {
                                String(data, StandardCharsets.UTF_8).lines()
                                    .filter { it.isNotEmpty() }
                                    .forEach { append("[stderr] $it") }
                            }

                            override fun onComplete(result: PdnResult) {
                                val ok = result.isSuccess
                                status = if (ok) "完成" else "失败（exit=${result.exitCode}）"
                                append("[完成] success=$ok exit=${result.exitCode} outcome=${result.outcome ?: "-"}")
                                result.message?.takeIf { it.isNotBlank() }?.let { append("[消息] $it") }
                                result.suggestion?.takeIf { it.isNotBlank() }?.let { append("[建议] $it") }
                                runningTask = null
                            }

                            override fun onFailure(failure: Exception) {
                                status = "失败"
                                append("[异常] ${failure.message ?: failure.javaClass.simpleName}")
                                runningTask = null
                            }
                        },
                        120_000L,
                        mainExecutor,
                    )
                    runningTask = task
                },
                enabled = isArm64 && runningTask == null && command.isNotBlank(),
            ) { Text("运行") }
            OutlinedButton(
                onClick = {
                    runningTask?.cancel()
                    append("[已请求取消]")
                },
                enabled = runningTask != null,
            ) { Text("取消") }
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(12.dp)) {
                if (logs.isEmpty()) item { Text("输出会显示在这里。", fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                items(logs) { line ->
                    Text(
                        text = line,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
