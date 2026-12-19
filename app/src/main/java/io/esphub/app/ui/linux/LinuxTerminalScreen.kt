package io.esphub.app.ui.linux

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardTab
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import io.esphub.app.core.linux.LinuxRuntime
import id.or.oo.pr.engine.PdnEvent
import id.or.oo.pr.engine.PdnResult
import id.or.oo.pr.engine.PdnTerminal
import id.or.oo.pr.engine.PdnTerminalListener
import id.or.oo.pr.engine.PdnTerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LinuxTerminalScreen(
    modifier: Modifier = Modifier,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val interactionView = LocalView.current
    val linux = remember(context) { LinuxRuntime(context) }
    val scope = rememberCoroutineScope()
    val terminalView = remember { mutableStateOf<PdnTerminalView?>(null) }
    val pendingOutput = remember { ArrayDeque<ByteArray>() }
    var mirror by remember { mutableStateOf(LinuxRuntime.MIRROR_OFFICIAL) }
    var needsInstall by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var installMessage by remember { mutableStateOf("正在准备 Ubuntu…") }
    var error by remember { mutableStateOf<String?>(null) }
    var sessionStarting by remember { mutableStateOf(false) }
    var terminalSession by remember { mutableStateOf<PdnTerminalSession?>(null) }
    val currentTerminalSession by rememberUpdatedState(terminalSession)
    var controlModifier by remember { mutableStateOf(false) }
    var altModifier by remember { mutableStateOf(false) }
    val isArm64 = remember { Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "aarch64" } }

    val activityWindow = remember(context) { context.findActivity()?.window }
    DisposableEffect(activityWindow) {
        val window = activityWindow
        if (window == null) return@DisposableEffect onDispose {}
        val oldStatusBarColor = window.statusBarColor
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        val oldLightStatusBars = insetsController.isAppearanceLightStatusBars
        window.statusBarColor = AndroidColor.rgb(15, 19, 25)
        insetsController.isAppearanceLightStatusBars = false
        onDispose {
            window.statusBarColor = oldStatusBarColor
            insetsController.isAppearanceLightStatusBars = oldLightStatusBars
        }
    }

    BackHandler(enabled = true) { confirmExit = true }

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
                                terminalSession = null
                            }
                        }

                        override fun onFailure(failure: Exception) {
                            scope.launch(Dispatchers.Main) {
                                error = failure.message ?: "Linux 终端启动失败"
                                terminalSession = null
                            }
                        }
                    },
                )
                withContext(Dispatchers.Main) {
                    terminalSession = session
                    sessionStarting = false
                    terminalView.value?.attach(session)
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

    Column(
        modifier.fillMaxSize()
            .background(Color(0xFF0F1319))
            .imePadding()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
    ) {
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color(0xFF0F1319)),
            factory = { viewContext ->
                PdnTerminalView(viewContext).also { view ->
                    terminalView.value = view
                    view.onModifiersChanged = { controlActive, altActive ->
                        controlModifier = controlActive
                        altModifier = altActive
                    }
                    terminalSession?.let(view::attach)
                    while (pendingOutput.isNotEmpty()) view.feed(pendingOutput.removeFirst())
                }
            },
            update = { view ->
                terminalView.value = view
                view.onModifiersChanged = { controlActive, altActive ->
                    controlModifier = controlActive
                    altModifier = altActive
                }
                terminalSession?.let(view::attach)
                if (pendingOutput.isNotEmpty()) {
                    while (pendingOutput.isNotEmpty()) view.feed(pendingOutput.removeFirst())
                }
            },
        )

        Column(
            Modifier.fillMaxWidth()
                .background(androidx.compose.ui.graphics.Color(0xFF171C23))
                .padding(horizontal = 3.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyChip("退出", icon = Icons.Filled.Close) { confirmExit = true }
                KeyChip("Esc", icon = Icons.Filled.Keyboard, label = "Esc") { terminalView.value?.sendEscape() }
                KeyChip("Tab", icon = Icons.Filled.KeyboardTab) { terminalView.value?.sendTab() }
                KeyChip("Ctrl", label = "Ctrl", selected = controlModifier, onLongClick = {
                    interactionView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    controlModifier = terminalView.value?.toggleControl() ?: !controlModifier
                    terminalView.value?.ensureSoftInputVisible()
                }) {
                    controlModifier = terminalView.value?.toggleControl() ?: !controlModifier
                    terminalView.value?.ensureSoftInputVisible()
                }
                KeyChip("Alt", label = "Alt", selected = altModifier, onLongClick = {
                    interactionView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    altModifier = terminalView.value?.toggleAlt() ?: !altModifier
                    terminalView.value?.ensureSoftInputVisible()
                }) {
                    altModifier = terminalView.value?.toggleAlt() ?: !altModifier
                    terminalView.value?.ensureSoftInputVisible()
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyChip("退格", label = "⌫") { terminalView.value?.sendBackspace() }
                KeyChip("Home", label = "Home") { terminalView.value?.sendHome() }
                KeyChip("左", icon = Icons.AutoMirrored.Filled.ArrowBack, onRepeat = { terminalView.value?.sendArrow("left") }) { terminalView.value?.sendArrow("left") }
                KeyChip("下", icon = Icons.Filled.ArrowDownward, onRepeat = { terminalView.value?.sendArrow("down") }) { terminalView.value?.sendArrow("down") }
                KeyChip("上", icon = Icons.Filled.ArrowUpward, onRepeat = { terminalView.value?.sendArrow("up") }) { terminalView.value?.sendArrow("up") }
                KeyChip("右", icon = Icons.Filled.ArrowForward, onRepeat = { terminalView.value?.sendArrow("right") }) { terminalView.value?.sendArrow("right") }
                KeyChip("End", label = "End") { terminalView.value?.sendEnd() }
                KeyChip("粘贴", icon = Icons.Filled.ContentPaste) { terminalView.value?.pasteFromClipboard() }
            }
        }
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("退出终端？") },
            text = { Text("退出后当前 Linux shell 会话将关闭。") },
            confirmButton = {
                TextButton(onClick = { confirmExit = false; onExit() }) { Text("退出") }
            },
            dismissButton = {
                TextButton(onClick = { confirmExit = false }) { Text("继续使用") }
            },
        )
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
                    installMessage = "正在下载并安装 Ubuntu…"
                    scope.launch {
                        try {
                            linux.installUbuntu(mirror) { line ->
                                val text = line.lowercase()
                                val stage = when {
                                    "download" in text || "下载" in text -> "正在下载 Ubuntu Base…"
                                    "extract" in text || "unpack" in text || "解压" in text -> "正在解压并安装 Ubuntu…"
                                    "verif" in text || "sha256" in text || "校验" in text -> "正在校验 Ubuntu Base…"
                                    else -> null
                                }
                                if (stage != null) {
                                    scope.launch(Dispatchers.Main) { installMessage = stage }
                                }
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
            dismissButton = { TextButton(onClick = { needsInstall = false; onExit() }) { Text("取消并退出") } },
        )
    }

    if (installing || sessionStarting) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(if (installing) "正在准备 Ubuntu" else "正在启动终端") },
            text = {
                if (installing) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(installMessage)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("正在启动交互式 shell…")
                    }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeyChip(
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    label: String? = null,
    selected: Boolean = false,
    onRepeat: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnRepeat by rememberUpdatedState(onRepeat)
    val pressed by interactionSource.collectIsPressedAsState()
    val color by animateColorAsState(
        when {
            selected -> MaterialTheme.colorScheme.primary
            pressed -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
            else -> Color.Transparent
        },
        label = "terminal-key-background",
    )
    val contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else Color(0xFFE4EAF2)
    val interactionModifier = if (onRepeat != null) {
        Modifier.pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    val press = PressInteraction.Press(Offset.Zero)
                    interactionSource.emit(press)
                    var repeated = false
                    val released = coroutineScope {
                        val repeatJob = launch {
                            delay(450)
                            repeated = true
                            currentOnRepeat?.invoke()
                            while (isActive) {
                                delay(90)
                                currentOnRepeat?.invoke()
                            }
                        }
                        val wasReleased = tryAwaitRelease()
                        repeatJob.cancel()
                        wasReleased
                    }
                    interactionSource.emit(if (released) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                    if (released && !repeated) currentOnClick()
                },
            )
        }
    } else {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    }
    androidx.compose.material3.Surface(
        modifier = Modifier.padding(horizontal = 1.dp)
            .semantics { contentDescription = description }
            .then(interactionModifier),
        color = color,
        contentColor = contentColor,
        shape = RoundedCornerShape(6.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                    tint = contentColor,
                )
            }
            if (label != null) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
