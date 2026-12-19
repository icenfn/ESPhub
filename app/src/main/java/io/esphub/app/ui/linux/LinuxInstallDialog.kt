package io.esphub.app.ui.linux

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.esphub.app.core.linux.LinuxRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Shared install flow. Callers resume their own action after a successful installation. */
@Composable
fun LinuxInstallDialog(onInstalled: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val linux = remember(context) { LinuxRuntime(context) }
    val scope = rememberCoroutineScope()
    val supported = remember { Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "aarch64" } }
    var mirror by remember { mutableStateOf(LinuxRuntime.MIRROR_OFFICIAL) }
    var installing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("正在下载并安装 Ubuntu…") }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(linux) {
        onDispose { linux.cancelInstall() }
    }

    AlertDialog(
        onDismissRequest = { if (!installing) onDismiss() },
        title = { Text(if (installing) "正在准备 Ubuntu" else "需要安装 Linux 环境") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    !supported -> Text("内嵌 Linux 目前需要 ARM64（arm64-v8a）设备。")
                    installing -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(message)
                    }
                    else -> {
                        Text("需下载 Ubuntu 24.04 ARM64 Base，${LinuxRuntime.UBUNTU_ARCHIVE_SIZE}。安装后将继续刚才的操作。")
                        listOf("Ubuntu 官方源" to LinuxRuntime.MIRROR_OFFICIAL,
                            "清华大学 TUNA 镜像" to LinuxRuntime.MIRROR_TUNA).forEach { (label, value) ->
                            Row(
                                Modifier.fillMaxWidth().selectable(selected = mirror == value,
                                    role = Role.RadioButton, onClick = { mirror = value }),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = mirror == value, onClick = null)
                                Text(label)
                            }
                        }
                        error?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = {
            if (supported && !installing) {
                TextButton(onClick = {
                    installing = true
                    error = null
                    job = scope.launch {
                        try {
                            linux.installUbuntu(mirror) { line ->
                                val lower = line.lowercase()
                                val stage = when {
                                    "download" in lower || "下载" in lower -> "正在下载 Ubuntu Base…"
                                    "extract" in lower || "unpack" in lower || "解压" in lower -> "正在解压并安装 Ubuntu…"
                                    "verif" in lower || "校验" in lower -> "正在校验 Ubuntu Base…"
                                    else -> null
                                }
                                if (stage != null) scope.launch(Dispatchers.Main) { message = stage }
                            }
                            installing = false
                            onInstalled()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            installing = false
                            error = failure.message ?: "Ubuntu 安装失败"
                        }
                    }
                }) { Text(if (error == null) "确认并安装" else "重试") }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                job?.cancel()
                linux.cancelInstall()
                onDismiss()
            }) { Text(if (supported) "取消" else "返回") }
        },
    )
}
