package io.esphub.app.ui.monitor

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.core.model.MonitorConnectionState
import io.esphub.app.ui.flash.FlashViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class TerminalColors(
    val background: Color, val panel: Color, val border: Color,
    val text: Color, val muted: Color, val accent: Color,
    val error: Color = Color(0xFFE77676),
    val warning: Color = Color(0xFFE8B45E),
    val info: Color = Color(0xFF6AAEF5),
)
private val LocalTerminalColors = staticCompositionLocalOf {
    TerminalColors(Color(0xFF0D131C), Color(0xFF17212E), Color(0xFF2B394A), Color(0xFFE1E9F2), Color(0xFF91A3B8), Color(0xFF69DDB3))
}
private val Shape = RoundedCornerShape(8.dp)

@Composable
fun MonitorScreen(viewModel: MonitorViewModel, flashViewModel: FlashViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val flashState by flashViewModel.state.collectAsStateWithLifecycle()
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val colors = if (dark) LocalTerminalColors.current else TerminalColors(
        Color(0xFFF5F7FA), Color.White, Color(0xFFD5DEE8), Color(0xFF1C2C3D), Color(0xFF53677C), Color(0xFF087F63),
        Color(0xFFAD2C37), Color(0xFF825800), Color(0xFF2068AE),
    )
    CompositionLocalProvider(LocalTerminalColors provides colors, LocalContentColor provides colors.text) {
        TerminalWorkspace(viewModel, state, flashState.busy)
    }
}

@Composable
private fun TerminalWorkspace(viewModel: MonitorViewModel, state: MonitorUiState, flashBusy: Boolean) {
    val c = LocalTerminalColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }
    val connected = state.connection is MonitorConnectionState.Connected
    val connecting = state.connection is MonitorConnectionState.Connecting
    var connectionOpen by rememberSaveable { mutableStateOf(false) }
    var commandsOpen by rememberSaveable { mutableStateOf(false) }
    var clearOpen by remember { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(SearchMode.Smart) }
    var matchCase by rememberSaveable { mutableStateOf(false) }
    var direction by rememberSaveable { mutableStateOf(LogDirection.All) }
    var level by rememberSaveable { mutableStateOf(LogLevel.All) }
    var include by rememberSaveable { mutableStateOf("") }
    var exclude by rememberSaveable { mutableStateOf("") }
    var onlyMatches by rememberSaveable { mutableStateOf(false) }
    var keywords by rememberSaveable { mutableStateOf("error,fail,panic,warn,ready,connected") }
    var sendHex by rememberSaveable { mutableStateOf(false) }
    var activeHit by remember { mutableStateOf<SearchHit?>(null) }
    var pendingExport by remember { mutableStateOf<String?>(null) }
    val query = MonitorQuery(state.search, mode, matchCase, direction, level, include, exclude, onlyMatches, keywords, state.hexMode)
    val result by produceState(MonitorQueryResult(), state.lines, query) {
        value = withContext(Dispatchers.Default) { MonitorLogTools.process(state.lines, query) }
    }
    val activeIndex = result.hits.indexOf(activeHit)
    val filterCount = listOf(direction != LogDirection.All, level != LogLevel.All, include.isNotBlank(), exclude.isNotBlank(), onlyMatches).count { it }

    fun logText(): String = result.rows.joinToString("\n") { row ->
        (if (state.showTimestamps) "[${timeFormat.format(Date(row.entry.timestampMs))}] " else "") +
            (if (row.entry.isRx) "RX " else "TX ") + row.body
    }
    fun navigate(step: Int) {
        if (result.hits.isEmpty()) return
        val index = if (activeIndex < 0) { if (step < 0) result.hits.lastIndex else 0 }
            else (activeIndex + step + result.hits.size) % result.hits.size
        activeHit = result.hits[index]
        if (state.autoScroll) viewModel.toggleAutoScroll()
        val row = result.rows.indexOfFirst { it.entry.id == activeHit?.lineId }
        if (row >= 0) scope.launch { listState.scrollToItem(row) }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri != null && text != null) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(text) } }.isSuccess
            }
            viewModel.notify(if (saved) "日志已导出" else "日志导出失败")
        }
    }
    LaunchedEffect(state.snackbar) {
        state.snackbar?.let { snackbar.showSnackbar(it); viewModel.consumeSnackbar() }
    }
    LaunchedEffect(state.search, mode, matchCase, direction, level, include, exclude, onlyMatches, state.hexMode) {
        activeHit = null
    }
    LaunchedEffect(result.hits) {
        if (activeHit != null && activeHit !in result.hits) activeHit = null
    }
    LaunchedEffect(result.rows.lastOrNull()?.entry?.id, state.autoScroll, state.paused, state.search) {
        if (state.autoScroll && !state.paused && state.search.isBlank() && result.rows.isNotEmpty()) listState.scrollToItem(result.rows.lastIndex)
    }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && state.autoScroll &&
            (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) < result.rows.lastIndex - 1) viewModel.toggleAutoScroll()
    }

    Box(Modifier.fillMaxSize().background(c.background).imePadding()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().background(c.panel).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(if (connected) c.accent else if (connecting) c.warning else c.muted))
                Column(Modifier.weight(1f).padding(horizontal = 9.dp, vertical = 10.dp)) {
                    TerminalText("SERIAL TERMINAL", color = c.muted, size = 10)
                    TerminalText(when (state.connection) {
                        is MonitorConnectionState.Connected -> "已连接 · ${state.baudRate} · 8N1"
                        is MonitorConnectionState.Connecting -> "正在连接…"
                        is MonitorConnectionState.Error -> "连接异常"
                        else -> "未连接 · USB 串口"
                    }, color = if (connected) c.accent else c.text)
                }
                Tool(if (connected) "断开" else "连接", selected = connected, enabled = !connecting && (connected || !flashBusy)) {
                    if (connected) viewModel.toggleConnection() else connectionOpen = true
                }
                ToolIcon(Icons.Filled.Settings, "串口配置") { connectionOpen = true }
            }
            if (state.connection is MonitorConnectionState.Error) {
                TerminalText(state.connection.message, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), c.error)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Tool("搜索${if (state.search.isNotBlank()) " · ${result.hits.size}" else ""}", panel == "search") { panel = if (panel == "search") "" else "search" }
                Tool("过滤${if (filterCount > 0) " · $filterCount" else ""}", panel == "filter" || filterCount > 0) { panel = if (panel == "filter") "" else "filter" }
                Tool("高亮", panel == "highlight") { panel = if (panel == "highlight") "" else "highlight" }
                Tool(if (state.hexMode) "HEX" else "TEXT", state.hexMode) { viewModel.toggleHexMode() }
                Tool("时间", state.showTimestamps) { viewModel.toggleTimestamps() }
            }
            if (panel in setOf("search", "filter", "highlight")) Column(
                Modifier.fillMaxWidth().heightIn(max = 205.dp).background(c.panel).verticalScroll(rememberScrollState()).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (panel) {
                    "search" -> {
                        Field(state.search, viewModel::setSearch, "搜索日志…", Modifier.fillMaxWidth())
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Tool("智能", mode == SearchMode.Smart) { mode = SearchMode.Smart }
                            Tool("文本", mode == SearchMode.Literal) { mode = SearchMode.Literal }
                            Tool("正则", mode == SearchMode.Regex) { mode = SearchMode.Regex }
                            Tool("Aa", matchCase) { matchCase = !matchCase }
                            Tool("仅匹配", onlyMatches) { onlyMatches = !onlyMatches }
                            Tool("清除") { viewModel.setSearch("") }
                        }
                        if (mode == SearchMode.Smart) {
                            TerminalText("空格=同时包含  | =任选  -词=排除  \"短语\"=完整匹配", color = c.muted, size = 11)
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Tool("崩溃") { viewModel.setSearch("panic | error | fail | assert | watchdog") }
                                Tool("网络") { viewModel.setSearch("wifi | network | mqtt | disconnect") }
                            }
                        }
                        result.error?.let { TerminalText("搜索表达式无效：$it", color = c.error, size = 11) }
                    }
                    "filter" -> {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(LogDirection.All to "全部", LogDirection.Rx to "RX", LogDirection.Tx to "TX").forEach { (value, label) -> Tool(label, direction == value) { direction = value } }
                            Tool("重置") { direction = LogDirection.All; level = LogLevel.All; include = ""; exclude = ""; onlyMatches = false }
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(LogLevel.All to "所有级别", LogLevel.Error to "ERROR", LogLevel.Warning to "WARN", LogLevel.Info to "INFO", LogLevel.Debug to "DEBUG").forEach { (value, label) -> Tool(label, level == value) { level = value } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Field(include, { include = it }, "包含任一词，逗号分隔", Modifier.weight(1f))
                            Field(exclude, { exclude = it }, "排除任一词，逗号分隔", Modifier.weight(1f))
                        }
                        TerminalText("条件叠加生效；级别依据日志内容识别。过滤不删除原始日志。", color = c.muted, size = 11)
                    }
                    "highlight" -> {
                        TerminalText("关键字高亮", color = c.accent)
                        Field(keywords, { keywords = it }, "多个关键词用逗号分隔", Modifier.fillMaxWidth())
                        TerminalText("关键词依次使用红 / 金 / 蓝色；搜索结果另以底色标记。", color = c.muted, size = 11)
                        Tool("清空高亮") { keywords = "" }
                    }
                }
            }
            HorizontalDivider(color = c.border)
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                TerminalText("${result.rows.size}/${state.lines.size} 行", Modifier.weight(1f), c.muted, 11)
                if (state.search.isNotBlank()) {
                    TerminalText("${if (activeIndex < 0) 0 else activeIndex + 1}/${result.hits.size}", color = c.accent, size = 11)
                    ToolIcon(Icons.Filled.KeyboardArrowUp, "上一个匹配", result.hits.isNotEmpty()) { navigate(-1) }
                    ToolIcon(Icons.Filled.KeyboardArrowDown, "下一个匹配", result.hits.isNotEmpty()) { navigate(1) }
                }
                ToolIcon(if (state.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (state.paused) "继续显示" else "冻结显示，串口继续接收") { viewModel.togglePause() }
                ToolIcon(Icons.Filled.MoreVert, "日志操作") { panel = if (panel == "actions") "" else "actions" }
            }
            if (panel == "actions") Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Tool("复制当前日志", enabled = result.rows.isNotEmpty()) {
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Serial log", logText()))
                    viewModel.notify("已复制当前过滤结果")
                }
                Tool("导出 TXT", enabled = result.rows.isNotEmpty()) {
                    pendingExport = logText()
                    export.launch("ESPhub-serial-${System.currentTimeMillis()}.txt")
                }
                Tool("清空") { clearOpen = true }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (result.rows.isEmpty()) Column(Modifier.align(Alignment.Center).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TerminalText(if (state.lines.isEmpty()) ">_" else "∅", color = c.accent, size = 28)
                    TerminalText(if (state.lines.isEmpty()) "等待串口数据" else "没有符合条件的日志")
                    TerminalText(if (state.lines.isEmpty()) "连接设备后，接收与发送的数据会显示在这里" else "调整搜索表达式或重置过滤条件", color = c.muted, size = 11)
                } else SelectionContainer {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
                        itemsIndexed(result.rows, key = { _, row -> row.entry.id }, contentType = { _, _ -> "log" }) { _, row ->
                            LogRow(row, state.showTimestamps, timeFormat, activeHit)
                        }
                    }
                }
                if (!state.autoScroll || state.paused) Row(Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
                    Tool(if (state.paused) "已冻结 · 继续" else "↓ 跟随最新", selected = true) {
                        if (state.paused) viewModel.togglePause()
                        if (!state.autoScroll) viewModel.toggleAutoScroll()
                        viewModel.setSearch("")
                        activeHit = null
                    }
                }
            }
            HorizontalDivider(color = c.border)
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TerminalText("RX ${state.rxBytes} B", color = c.accent, size = 10)
                TerminalText("TX ${state.txBytes} B", color = c.info, size = 10)
                TerminalText(if (state.paused) "显示已冻结 · 接收继续" else if (state.droppedLines > 0) "已轮替 ${state.droppedLines} 行" else "缓冲 5000 行", color = c.muted, size = 10)
            }
            Column(Modifier.fillMaxWidth().background(c.panel).padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Tool("＋ 指令") { commandsOpen = true }
                    state.quickCommands.forEach { cmd -> Tool(cmd.label, enabled = connected) { viewModel.send(cmd.payload, cmd.hex, cmd.appendNewline) } }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(state.input, viewModel::setInput, if (sendHex) "01 02 FF" else "输入发送内容…", Modifier.weight(1f), singleLine = false)
                    Tool("发送", selected = true, enabled = connected && state.input.isNotEmpty()) { viewModel.send(hex = sendHex) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Tool(if (sendHex) "发送 HEX" else "发送文本", sendHex) { sendHex = !sendHex }
                    Tool("追加 CRLF", state.newline) { viewModel.toggleNewline() }
                    Tool("跟随", state.autoScroll) { viewModel.toggleAutoScroll() }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
    if (connectionOpen) TerminalDialog("串口连接", { connectionOpen = false }) {
        var deviceMenu by remember { mutableStateOf(false) }
        TerminalText("USB 设备", color = c.muted)
        Box {
            Tool(state.devices.firstOrNull { it.first == state.selectedDeviceId }?.let { "${it.third} · ${it.first}" } ?: "未发现设备", enabled = !connected && !connecting) { deviceMenu = true }
            DropdownMenu(expanded = deviceMenu, onDismissRequest = { deviceMenu = false }, containerColor = c.panel) {
                state.devices.forEach { device -> DropdownMenuItem(
                    text = { TerminalText("${device.third} · ${device.first}") },
                    onClick = { viewModel.selectDevice(device.first); deviceMenu = false },
                    trailingIcon = { if (device.first == state.selectedDeviceId) Icon(Icons.Filled.Check, null, tint = c.accent) },
                ) }
            }
        }
        Tool("刷新设备", enabled = !connected && !connecting) { viewModel.refreshDevices() }
        TerminalText("波特率 · 8 数据位 / 无校验 / 1 停止位", color = c.muted, size = 11)
        Field(state.baudRateInput, viewModel::setBaudInput, "115200", Modifier.fillMaxWidth(), number = true)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(9600, 115200, 460800, 921600).forEach { baud -> Tool(baud.toString(), state.baudRateInput == baud.toString()) { viewModel.setBaudInput(baud.toString()) } }
        }
        Tool("应用波特率", enabled = !connecting) { viewModel.applyBaudRate() }
        Tool("DTR / RTS ${if (state.controlSignals) "高" else "低"}", state.controlSignals, enabled = connected) { viewModel.setControlSignals(!state.controlSignals) }
        if (flashBusy) TerminalText("烧录进行中，请等待烧录结束后连接监视器", color = c.warning)
        if (state.baudRateInput.toIntOrNull()?.let { it in 300..4_000_000 } != true) TerminalText("波特率应为 300–4000000 的整数", color = c.error)
        Tool(if (connected) "断开连接" else if (connecting) "正在连接…" else "连接设备", selected = true, enabled = !connecting && (connected || (!flashBusy && state.selectedDeviceId != null))) {
            if (state.baudRateInput.toIntOrNull()?.let { it in 300..4_000_000 } != true && !connected) {
                viewModel.notify("波特率应为 300–4000000 的整数")
            } else {
                if (!connected) viewModel.applyBaudRate()
                viewModel.toggleConnection()
                connectionOpen = false
            }
        }
    }
    if (commandsOpen) TerminalDialog("快捷指令", { commandsOpen = false }) {
        var label by rememberSaveable { mutableStateOf("") }
        var payload by rememberSaveable { mutableStateOf("") }
        var hex by rememberSaveable { mutableStateOf(false) }
        var newline by rememberSaveable { mutableStateOf(true) }
        state.quickCommands.forEach { cmd -> Row(verticalAlignment = Alignment.CenterVertically) {
            TerminalText(cmd.label, Modifier.weight(1f))
            ToolIcon(Icons.Filled.DeleteOutline, "删除 ${cmd.label}") { viewModel.deleteQuickCommand(cmd.id) }
        } }
        Field(label, { label = it }, "指令名称", Modifier.fillMaxWidth())
        Field(payload, { payload = it }, "指令内容", Modifier.fillMaxWidth(), singleLine = false)
        if (hex && payload.isNotEmpty() && runCatching { MonitorLogTools.parseHex(payload) }.isFailure) TerminalText("HEX 指令格式无效", color = c.error)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Tool("HEX", hex) { hex = !hex }
            Tool("追加 CRLF", newline) { newline = !newline }
        }
        Tool("保存指令", selected = true, enabled = label.isNotBlank() && payload.isNotEmpty()) {
            if (hex && runCatching { MonitorLogTools.parseHex(payload) }.isFailure) viewModel.notify("HEX 指令格式无效")
            else { viewModel.addQuickCommand(label.trim(), payload, hex, newline); label = ""; payload = "" }
        }
    }
    if (clearOpen) TerminalDialog("清空日志？", { clearOpen = false }) {
        TerminalText("将清空当前会话缓冲；串口连接继续保留。", color = c.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tool("取消") { clearOpen = false }
            Tool("清空", selected = true) { viewModel.clearBuffer(); activeHit = null; clearOpen = false }
        }
    }
}

@Composable
private fun LogRow(row: RenderedLogLine, timestamps: Boolean, format: SimpleDateFormat, active: SearchHit?) {
    val c = LocalTerminalColors.current
    val current = active?.lineId == row.entry.id
    val text = remember(row, active, c) {
        buildAnnotatedString {
            append(row.body.ifEmpty { " " })
            row.keywords.forEach { span -> addStyle(SpanStyle(color = listOf(c.error, c.warning, c.info)[span.color], fontWeight = FontWeight.SemiBold), span.start, span.end) }
            row.matches.forEach { span -> addStyle(SpanStyle(background = c.warning.copy(alpha = 0.28f)), span.start, span.end) }
            if (current) active?.span?.let { span -> if (span.end > span.start) addStyle(SpanStyle(background = c.warning, color = c.panel, fontWeight = FontWeight.Bold), span.start, span.end) }
        }
    }
    Row(Modifier.fillMaxWidth().background(if (current) c.accent.copy(alpha = 0.10f) else Color.Transparent).padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.width(if (timestamps) 88.dp else 32.dp)) {
            TerminalText(if (row.entry.isRx) "RX" else "TX", color = if (row.entry.isRx) c.accent else c.info, size = 10)
            if (timestamps) TerminalText(format.format(Date(row.entry.timestampMs)), color = c.muted, size = 9)
        }
        Text(text, color = when (row.level) { LogLevel.Error -> c.error; LogLevel.Warning -> c.warning; else -> c.text }, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 18.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun TerminalText(text: String, modifier: Modifier = Modifier, color: Color = LocalTerminalColors.current.text, size: Int = 12) {
    Text(text, modifier, color = color, fontSize = size.sp, fontFamily = FontFamily.Monospace)
}

@Composable
private fun Tool(text: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalTerminalColors.current
    Box(Modifier.defaultMinSize(minHeight = 42.dp).clip(Shape).background(if (selected) c.accent.copy(alpha = 0.14f) else c.panel)
        .border(1.dp, if (selected) c.accent.copy(alpha = 0.45f) else c.border, Shape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, color = (if (selected) c.accent else c.text).copy(alpha = if (enabled) 1f else 0.38f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ToolIcon(icon: ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalTerminalColors.current
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(44.dp)) { Icon(icon, description, tint = c.muted.copy(alpha = if (enabled) 1f else 0.3f), modifier = Modifier.size(19.dp)) }
}

@Composable
private fun Field(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, singleLine: Boolean = true, number: Boolean = false) {
    val c = LocalTerminalColors.current
    BasicTextField(value, onValue, modifier.defaultMinSize(minHeight = 44.dp).clip(Shape).background(c.background).border(1.dp, c.border, Shape).padding(horizontal = 10.dp, vertical = 10.dp),
        textStyle = TextStyle(color = c.text, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
        singleLine = singleLine, maxLines = if (singleLine) 1 else 3, cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
        decorationBox = { inner -> Box { if (value.isEmpty()) TerminalText(hint, color = c.muted, size = 12); inner() } },
    )
}

@Composable
private fun TerminalDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalTerminalColors.current
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 580.dp).clip(RoundedCornerShape(14.dp)).background(c.panel).border(1.dp, c.border, RoundedCornerShape(14.dp)).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TerminalText(title, Modifier.weight(1f), c.accent, 16)
                ToolIcon(Icons.Filled.Close, "关闭", onClick = onDismiss)
            }
            content()
        }
    }
}
