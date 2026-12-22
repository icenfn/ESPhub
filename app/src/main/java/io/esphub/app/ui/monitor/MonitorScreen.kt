package io.esphub.app.ui.monitor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.esphub.app.core.model.MonitorConnectionState
import io.esphub.app.data.db.QuickCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TerminalBlue = Color(0xFF168BC5)
private val TerminalGreen = Color(0xFF298749)
private val TerminalRed = Color(0xFFDC625A)

/** A terminal workspace rather than a stack of Material settings cards. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun MonitorScreen(viewModel: MonitorViewModel, flashViewModel: io.esphub.app.ui.flash.FlashViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    var expanded by rememberSaveable { mutableStateOf(true) }
    var deviceMenu by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var commands by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf("") }
    var caseSensitive by rememberSaveable { mutableStateOf(false) }
    var regex by rememberSaveable { mutableStateOf(false) }
    var direction by rememberSaveable { mutableStateOf("ALL") }
    var matchIndex by remember { mutableIntStateOf(0) }
    var wrap by rememberSaveable { mutableStateOf(true) }
    var fontSize by rememberSaveable { mutableIntStateOf(13) }
    var historyMenu by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf("") }
    var clearConfirm by remember { mutableStateOf(false) }
    val connected = state.connection is MonitorConnectionState.Connected
    val connecting = state.connection is MonitorConnectionState.Connecting
    val filterQuery = remember(filter, caseSensitive, regex) { LogQuery(filter, caseSensitive, regex) }
    val searchQuery = remember(state.search, caseSensitive, regex) { LogQuery(state.search, caseSensitive, regex) }
    val visible = remember(state.lines, state.hexMode, filterQuery, direction) {
        state.lines.filter { (direction == "ALL" || it.isRx == (direction == "RX")) && filterQuery.matches(monitorBody(it, state.hexMode)) }
    }
    val matches = remember(visible, searchQuery, state.hexMode) {
        if (state.search.isEmpty() || searchQuery.invalid) emptyList() else visible.indices.filter { searchQuery.matches(monitorBody(visible[it], state.hexMode)) }
    }
    val selectedMatch = if (matches.isEmpty()) 0 else matchIndex.coerceIn(0, matches.lastIndex)
    fun jump(delta: Int) {
        if (matches.isEmpty()) return
        val next = (selectedMatch + delta + matches.size) % matches.size
        matchIndex = next
        if (state.autoScroll) viewModel.toggleAutoScroll()
        scope.launch { list.scrollToItem(matches[next]) }
    }
    val saveLog = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            val snapshot = pendingExport
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(snapshot) }
                } }
                snackbar.showSnackbar(if (result.isSuccess) "日志已保存" else "保存失败：${result.exceptionOrNull()?.message}")
            }
        }
    }
    LaunchedEffect(state.snackbar) { state.snackbar?.let { snackbar.showSnackbar(it); viewModel.consumeSnackbar() } }
    LaunchedEffect(visible.lastOrNull()?.id, state.autoScroll, state.paused, filter, direction) {
        if (state.autoScroll && !state.paused && visible.isNotEmpty()) list.scrollToItem(visible.lastIndex)
    }
    LaunchedEffect(state.search, filter, caseSensitive, regex, direction) {
        matchIndex = 0
        if (matches.isNotEmpty()) {
            if (state.autoScroll) viewModel.toggleAutoScroll()
            list.scrollToItem(matches.first())
        }
    }
    Column(Modifier.fillMaxSize().background(colors.surface).imePadding()) {
        // Device strip, collapsible to reclaim screen space while watching traffic.
        Row(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Tool(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, "折叠连接面板") { expanded = !expanded }
            Column(Modifier.weight(1f).clickable { deviceMenu = true }.padding(vertical = 8.dp)) {
                Text(state.devices.firstOrNull { it.first == state.selectedDeviceId }?.third ?: "USB 串口", fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                    color = if (connected) TerminalGreen else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when (val connection = state.connection) {
                    is MonitorConnectionState.Connected -> "● 已连接 · ${connection.baudRate} baud · 8N1"
                    is MonitorConnectionState.Connecting -> "正在连接…"
                    is MonitorConnectionState.Error -> connection.message
                    else -> "○ 未连接 · ${state.baudRate} baud · 8N1"
                }, fontSize = 11.sp, color = if (state.connection is MonitorConnectionState.Error) TerminalRed else colors.onSurfaceVariant, maxLines = 2)
                DropdownMenu(deviceMenu, { deviceMenu = false }) {
                    if (state.devices.isEmpty()) DropdownMenuItem(text = { Text("未发现设备，请连接 USB OTG") }, onClick = { deviceMenu = false })
                    state.devices.forEach { device -> DropdownMenuItem(text = { Text(device.third) }, enabled = !connected && !connecting,
                        onClick = { viewModel.selectDevice(device.first); deviceMenu = false }) }
                    DropdownMenuItem(text = { Text("重新扫描设备") }, onClick = { viewModel.refreshDevices(); deviceMenu = false })
                }
            }
            SmallAction(if (connected) "断开" else if (connecting) "连接中" else "连接", connected, !connecting) { viewModel.toggleConnection() }
        }
        if (expanded) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TerminalField(filter, { filter = it }, "过滤日志…", Icons.Default.FilterList, Modifier.weight(1f), filterQuery.invalid)
                SmallAction("Aa", caseSensitive) { caseSensitive = !caseSensitive }
                SmallAction(".*", regex) { regex = !regex }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TerminalField(state.search, viewModel::setSearch, "搜索并高亮…", Icons.Default.Search, Modifier.weight(1f), searchQuery.invalid,
                    "${if (matches.isEmpty()) 0 else selectedMatch + 1}/${matches.size}")
                Tool(Icons.Default.KeyboardArrowUp, "上一个匹配", matches.isNotEmpty()) { jump(-1) }
                Tool(Icons.Default.KeyboardArrowDown, "下一个匹配", matches.isNotEmpty()) { jump(1) }
            }
            if (filterQuery.invalid || searchQuery.invalid) Text("正则表达式无效，请检查括号或转义", color = TerminalRed, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 14.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Tool(if (state.paused) Icons.Default.PlayArrow else Icons.Default.Pause, if (state.paused) "恢复显示" else "暂停显示（继续接收）", active = state.paused) { viewModel.togglePause() }
                Tool(Icons.Default.VerticalAlignBottom, "自动跟随", active = state.autoScroll) { viewModel.toggleAutoScroll() }
                SmallAction("DTR", state.dtr, connected) { viewModel.setDtr(!state.dtr) }
                SmallAction("RTS", state.rts, connected) { viewModel.setRts(!state.rts) }
                Tool(Icons.Default.FileDownload, "导出全部缓冲日志", state.lines.isNotEmpty()) {
                    pendingExport = viewModel.exportLog().orEmpty()
                    saveLog.launch("ESPhub-${System.currentTimeMillis()}.txt")
                }
                SmallAction(direction, direction != "ALL") { direction = when (direction) { "ALL" -> "RX"; "RX" -> "TX"; else -> "ALL" } }
                SmallAction("时间", state.showTimestamps) { viewModel.toggleTimestamps() }
            }
        }
        Row(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
                Text("日志 (${visible.size})${if (state.paused) " · 已暂停" else ""}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("↓ ${state.rxBytes} B   ↑ ${state.txBytes} B" + if (state.droppedLines > 0) " · 淘汰 ${state.droppedLines} 行" else "", fontSize = 10.sp, color = colors.onSurfaceVariant)
            }
            SmallAction("HEX", state.hexMode) { viewModel.toggleHexMode() }
            Tool(Icons.Default.Settings, "终端设置") { settings = true }
            Tool(Icons.Default.DeleteSweep, "清空日志", state.lines.isNotEmpty()) { clearConfirm = true }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (visible.isEmpty()) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Terminal, null, tint = colors.outline, modifier = Modifier.size(34.dp))
                Spacer(Modifier.height(12.dp))
                Text(if (state.lines.isEmpty()) "等待串口数据" else "没有符合过滤条件的日志", fontSize = 15.sp)
                Text(if (connected) "设备输出将实时显示在这里" else "通过 USB OTG 连接设备，然后点击连接", fontSize = 12.sp, color = colors.onSurfaceVariant)
            } else {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))) {
                    itemsIndexed(visible, key = { _, line -> line.id }, contentType = { _, _ -> "log" }) { index, line ->
                        TerminalLine(line, index, state.showTimestamps, state.hexMode, searchQuery, fontSize,
                            matches.isNotEmpty() && index == matches[selectedMatch], wrap)
                    }
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallAction("＋ 指令", commands) { commands = true }
            state.quickCommands.forEach { command -> SmallAction(command.label, false, connected) {
                viewModel.send(command.payload, command.hex, ending = if (command.appendNewline) MonitorEnding.CRLF else MonitorEnding.NONE)
            } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SmallAction(if (state.sendHex) "HEX" else "TEXT", state.sendHex) { viewModel.toggleSendHex() }
            SmallAction(state.ending.label) { viewModel.setEnding(MonitorEnding.entries[(state.ending.ordinal + 1) % MonitorEnding.entries.size]) }
            Spacer(Modifier.weight(1f))
            Box {
                Tool(Icons.Default.History, "发送历史", state.history.isNotEmpty()) { historyMenu = true }
                DropdownMenu(historyMenu, { historyMenu = false }) {
                    state.history.forEach { text -> DropdownMenuItem(text = { Text(text, maxLines = 2) }, onClick = { viewModel.setInput(text); historyMenu = false }) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TerminalField(state.input, viewModel::setInput, if (state.sendHex) "输入 HEX：01 A0 FF" else "输入发送内容…", null, Modifier.weight(1f), singleLine = false)
            Tool(Icons.AutoMirrored.Filled.Send, "发送", connected && state.input.isNotEmpty(), active = true) { viewModel.send() }
        }
        SnackbarHost(snackbar)
    }
    if (clearConfirm) AlertDialog(onDismissRequest = { clearConfirm = false }, title = { Text("清空接收日志？") }, text = { Text("将清空内存缓冲，不会断开串口。建议先导出日志。") },
        confirmButton = { TextButton(onClick = { viewModel.clearBuffer(); clearConfirm = false }) { Text("清空") } }, dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("取消") } })
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Text("终端设置") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("USB · 8 数据位 / 无校验 / 1 停止位", fontSize = 12.sp)
            OutlinedTextField(state.baudRateInput, viewModel::setBaudInput, label = { Text("波特率（支持自定义）") }, singleLine = true)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf(9600, 38400, 57600, 115200, 230400, 460800, 921600).forEach { baud -> SmallAction(baud.toString(), state.baudRateInput == baud.toString()) { viewModel.setBaudInput(baud.toString()) } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("自动换行", Modifier.weight(1f)); Switch(wrap, { wrap = it }) }
            Text("日志字号：$fontSize sp")
            Slider(fontSize.toFloat(), { fontSize = it.toInt() }, valueRange = 10f..22f, steps = 11)
            Text("过滤决定显示哪些行；搜索只定位与高亮。Aa / .* 同时作用于两者。暂停仅冻结显示，缓冲上限 5000 行。", fontSize = 12.sp)
        }
    }, confirmButton = { TextButton(onClick = { viewModel.applyBaudRate(); settings = false }) { Text("应用") } }, dismissButton = { TextButton(onClick = { settings = false }) { Text("取消") } })
    if (commands) CommandManager(state.quickCommands, viewModel, onDismiss = { commands = false })
}

@Composable
private fun Tool(icon: ImageVector, label: String, enabled: Boolean = true, active: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled, modifier = Modifier.size(44.dp)) {
        Icon(icon, label, tint = if (!enabled) MaterialTheme.colorScheme.outline.copy(alpha = .4f) else if (active) TerminalBlue else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun SmallAction(label: String, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled, shape = RoundedCornerShape(4.dp), contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
        Text(label, color = if (!enabled) MaterialTheme.colorScheme.outline.copy(alpha = .5f) else if (active) TerminalBlue else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun TerminalField(value: String, onValue: (String) -> Unit, hint: String, icon: ImageVector?, modifier: Modifier = Modifier,
    error: Boolean = false, counter: String? = null, singleLine: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.padding(vertical = 3.dp).border(1.dp, if (error) TerminalRed else colors.outlineVariant, RoundedCornerShape(5.dp)).padding(horizontal = 10.dp).heightIn(min = 43.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(19.dp), tint = colors.onSurfaceVariant); Spacer(Modifier.width(9.dp)) }
        BasicTextField(value, onValue, Modifier.weight(1f).padding(vertical = 10.dp), textStyle = TextStyle(color = colors.onSurface, fontSize = 13.sp),
            cursorBrush = SolidColor(TerminalBlue), singleLine = singleLine, maxLines = if (singleLine) 1 else 3,
            decorationBox = { inner -> Box { if (value.isEmpty()) Text(hint, fontSize = 13.sp, color = colors.onSurfaceVariant); inner() } })
        if (counter != null) Text(counter, fontSize = 11.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun TerminalLine(line: LineEntry, index: Int, timestamps: Boolean, hex: Boolean, query: LogQuery, fontSize: Int, selected: Boolean, wrap: Boolean) {
    val colors = MaterialTheme.colorScheme
    val body = remember(line.id, hex) { monitorBody(line, hex) }
    val levelColor = when {
        !line.isRx -> TerminalBlue
        Regex("(?i)\\b(error|fail(?:ed)?|panic|fatal)\\b|^E[ (]").containsMatchIn(line.text) -> TerminalRed
        Regex("(?i)\\bwarn(?:ing)?\\b|^W[ (]").containsMatchIn(line.text) -> Color(0xFFBB861F)
        else -> colors.onSurface
    }
    val annotated = remember(body, query, levelColor) { buildAnnotatedString {
        append(body)
        query.expression?.findAll(body)?.take(1000)?.forEach { result ->
            if (result.value.isNotEmpty()) addStyle(SpanStyle(background = Color(0xFFFFD976), color = Color(0xFF272417)), result.range.first, result.range.last + 1)
        }
    } }
    Row(Modifier.fillMaxWidth().background(if (selected) TerminalBlue.copy(alpha = .12f) else if (index % 2 == 0) colors.surface else colors.surfaceContainerLow).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Text(if (line.isRx) "↓" else "↑", color = if (line.isRx) TerminalGreen else TerminalBlue, fontSize = 11.sp, modifier = Modifier.padding(end = 7.dp))
        Column {
            if (timestamps) Text(remember(line.timestampMs) { SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(line.timestampMs)) }, fontSize = 10.sp, color = colors.outline, fontFamily = FontFamily.Monospace)
            SelectionContainer { Text(annotated, fontSize = fontSize.sp, lineHeight = (fontSize + 5).sp, fontFamily = FontFamily.Monospace, color = levelColor, softWrap = wrap) }
        }
    }
}

@Composable
private fun CommandManager(commands: List<QuickCommand>, viewModel: MonitorViewModel, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<QuickCommand?>(null) }
    var label by remember { mutableStateOf("") }
    var payload by remember { mutableStateOf("") }
    var hex by remember { mutableStateOf(false) }
    var newline by remember { mutableStateOf(true) }
    val invalidHex = hex && payload.isNotEmpty() && runCatching { parseMonitorHex(payload) }.isFailure
    AlertDialog(onDismissRequest = onDismiss, title = { Text("自定义指令") }, text = {
        Column {
            LazyColumn(Modifier.heightIn(max = 180.dp)) {
                itemsIndexed(commands, key = { _, c -> c.id }) { _, command ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { editing = command; label = command.label; payload = command.payload; hex = command.hex; newline = command.appendNewline }.padding(vertical = 8.dp)) {
                            Text(command.label, fontWeight = FontWeight.SemiBold)
                            Text(command.payload.replace("\r", "\\r").replace("\n", "\\n"), maxLines = 1, fontSize = 11.sp)
                        }
                        Tool(Icons.Default.DeleteOutline, "删除 ${command.label}") { viewModel.deleteQuickCommand(command.id) }
                    }
                }
            }
            HorizontalDivider()
            Text(if (editing == null) "新增指令" else "编辑指令", modifier = Modifier.padding(top = 8.dp))
            OutlinedTextField(label, { label = it }, label = { Text("名称") }, singleLine = true)
            OutlinedTextField(payload, { payload = it }, label = { Text("发送内容") }, maxLines = 3, isError = invalidHex)
            if (invalidHex) Text("HEX 格式无效", color = TerminalRed, fontSize = 11.sp)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(hex, { hex = it }); Text("HEX"); Checkbox(newline, { newline = it }); Text("追加 CRLF", fontSize = 12.sp) }
        }
    }, confirmButton = { TextButton(enabled = label.isNotBlank() && payload.isNotEmpty() && !invalidHex, onClick = {
        viewModel.addQuickCommand(label, payload, hex, newline, editing?.id ?: 0)
        editing = null; label = ""; payload = ""
    }) { Text("保存指令") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("完成") } })
}
