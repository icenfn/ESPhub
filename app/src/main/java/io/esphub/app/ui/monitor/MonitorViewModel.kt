package io.esphub.app.ui.monitor

import android.app.Application
import android.hardware.usb.UsbManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.esphub.app.core.model.MonitorConnectionState
import io.esphub.app.core.model.PortOccupiedException
import io.esphub.app.core.diagnostics.ErrorLogStore
import io.esphub.app.core.diagnostics.Level
import io.esphub.app.core.serial.SerialMonitorManager
import io.esphub.app.core.serial.UsbHub
import io.esphub.app.core.serial.UsbSerialProberCompat
import io.esphub.app.data.db.AppDatabase
import io.esphub.app.data.db.MonitorLog
import io.esphub.app.data.db.QuickCommand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MonitorUiState(
    val connection: MonitorConnectionState = MonitorConnectionState.Disconnected,
    val devices: List<Triple<Int, Int, String>> = emptyList(),
    val selectedDeviceId: Int? = null,
    val baudRate: Int = 115200,
    val baudRateInput: String = "115200",
    val lines: List<LineEntry> = emptyList(),
    val search: String = "",
    val paused: Boolean = false,
    val autoScroll: Boolean = true,
    val showTimestamps: Boolean = false,
    val hexMode: Boolean = false,
    val newline: Boolean = true,
    val input: String = "",
    val rxBytes: Long = 0,
    val txBytes: Long = 0,
    val droppedLines: Int = 0,
    val quickCommands: List<QuickCommand> = emptyList(),
    val snackbar: String? = null,
    val showSettings: Boolean = false,
    val sendHex: Boolean = false,
    val ending: MonitorEnding = MonitorEnding.CRLF,
    val dtr: Boolean = true,
    val rts: Boolean = true,
    val history: List<String> = emptyList(),
)

data class LineEntry(
    val id: Long,
    val text: String,
    val isRx: Boolean,
    val timestampMs: Long,
    val bytes: ByteArray = text.toByteArray(),
)

class MonitorViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(MonitorUiState())
    val state: StateFlow<MonitorUiState> = _state.asStateFlow()

    private val usbManager = app.getSystemService(Application.USB_SERVICE) as UsbManager
    private val monitor = SerialMonitorManager()
    private val db = AppDatabase.get(app)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private var idCounter = 0L
    private val allLines = ArrayDeque<LineEntry>()
    private val maxLines = 5000
    private val visibleCap = 5000
    private val pending = ArrayDeque<LineEntry>()
    private var dropped = 0
    private var flushScheduled = false

    /**
     * 日志按 120ms 合并成一批再进 state。
     * 逐行推 state 会让每一包数据都触发一次整页重组，是监视器卡顿的主因。
     */
    private fun scheduleFlush() {
        if (flushScheduled) return
        flushScheduled = true
        viewModelScope.launch {
            kotlinx.coroutines.delay(120)
            val batch = synchronized(allLines) {
                if (pending.isEmpty()) null else { val l = pending.toList(); pending.clear(); l }
            }
            flushScheduled = false
            if (batch == null) return@launch
            _state.update { st ->
                val base = if (st.paused) st.lines else st.lines + batch
                val trimmed = if (base.size > visibleCap) base.subList(base.size - visibleCap, base.size).toList() else base
                st.copy(
                    lines = trimmed,
                    rxBytes = monitor.rxBytes.value,
                    txBytes = monitor.txBytes.value,
                    droppedLines = dropped,
                )
            }
        }
    }

    private var unwatch: (() -> Unit)? = null

    init {
        refreshDevices()
        unwatch = UsbHub.watch(getApplication()) { refreshDevices() }
        viewModelScope.launch {
            monitor.lines.collect { line ->
                val entry = LineEntry(++idCounter, line.text, line.isRx, line.timestampMs, line.bytes)
                synchronized(allLines) {
                    allLines.addLast(entry)
                    if (allLines.size > maxLines) {
                        allLines.removeFirst()
                        dropped += 1
                    }
                    pending.addLast(entry)
                }
                scheduleFlush()
            }
        }
        viewModelScope.launch {
            monitor.state.collect { st -> _state.update { it.copy(connection = st) } }
        }
        viewModelScope.launch {
            db.quickCommandDao().observeAll().collect { cmds -> _state.update { it.copy(quickCommands = cmds) } }
        }
        viewModelScope.launch { seedQuickCommands() }
    }

    private suspend fun seedQuickCommands() {
        if (db.quickCommandDao().count() > 0) return
        listOf(
            QuickCommand(label = "AT", payload = "AT", hex = false, sortOrder = 0),
            QuickCommand(label = "AT+RST", payload = "AT+RST", hex = false, sortOrder = 1),
            QuickCommand(label = "\\r\\n", payload = "\r\n", hex = false, appendNewline = false, sortOrder = 2),
            QuickCommand(label = "0x00", payload = "00", hex = true, appendNewline = false, sortOrder = 3),
        ).forEach { db.quickCommandDao().upsert(it) }
    }

    /** 当前串口是否已被监视器占用（烧录前需要判断冲突）。 */
    val isConnected: Boolean
        get() = _state.value.connection is MonitorConnectionState.Connected ||
            _state.value.connection is MonitorConnectionState.Connecting

    fun disconnectForFlash() {
        if (_state.value.isConnected()) {
            toggleConnection()
        }
    }

    private fun MonitorUiState.isConnected(): Boolean =
        connection is MonitorConnectionState.Connected || connection is MonitorConnectionState.Connecting

    fun refreshDevices() {
        val withDriver = UsbSerialProberCompat.knownDrivers(usbManager).flatMap { driver ->
            driver.ports.map { port -> Triple(driver.device.deviceId, port.portNumber, UsbSerialProberCompat.label(driver.device)) }
        }
        val byId = withDriver.associateBy { it.first }
        // 以系统枚举为准，没匹配到驱动的也列出来（原生 USB 走内置 bulk 驱动）
        val list = UsbHub.devices(getApplication()).map { device ->
            byId[device.deviceId] ?: Triple(device.deviceId, 0, UsbSerialProberCompat.label(device))
        }
        _state.update { st -> st.copy(devices = list, selectedDeviceId = st.selectedDeviceId?.takeIf { id -> list.any { it.first == id } } ?: list.firstOrNull()?.first) }
    }

    fun selectDevice(deviceId: Int) = _state.update { it.copy(selectedDeviceId = deviceId) }
    fun setBaudInput(value: String) = _state.update { it.copy(baudRateInput = value) }
    fun applyBaudRate() {
        val v = _state.value.baudRateInput.toIntOrNull()?.takeIf { it > 0 } ?: run {
            _state.update { it.copy(snackbar = "请输入有效的正整数波特率") }; return
        }
        _state.update { it.copy(baudRate = v) }
        monitor.setBaudRate(v)
    }

    fun toggleConnection() {
        val s = _state.value
        if (monitor.isConnected) {
            monitor.disconnect()
            return
        }
        val deviceId = s.selectedDeviceId ?: run {
            _state.update { it.copy(snackbar = "没有可用的 USB 串口设备，请确认数据线已连接") }
            return
        }
        viewModelScope.launch {
            try {
                val device = usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId }
                    ?: throw IllegalStateException("USB 设备已断开，请重新扫描")
                if (!UsbHub.requestPermission(getApplication(), device)) {
                    _state.update { it.copy(snackbar = "未获得 USB 权限。请在系统弹窗中允许 ESPhub 访问设备后重试。") }
                    refreshDevices()
                    return@launch
                }
                monitor.connect(usbManager, deviceId, 0, s.baudRate)
                monitor.setControlSignals(s.dtr, s.rts)
            } catch (t: PortOccupiedException) {
                _state.update { it.copy(snackbar = "串口被其他功能占用：${t.message ?: ""}") }
            } catch (t: Throwable) {
                ErrorLogStore.log(getApplication(), Level.Error, "Serial monitor", t.message ?: "Serial monitor connection failed", t)
                _state.update { it.copy(snackbar = t.message) }
            }
        }
    }

    fun setSearch(value: String) = _state.update { it.copy(search = value) }
    fun togglePause() {
        val paused = !_state.value.paused
        _state.update { it.copy(paused = paused, lines = if (paused) it.lines else synchronized(allLines) { allLines.takeLast(visibleCap).toList() }) }
    }
    fun toggleAutoScroll() = _state.update { it.copy(autoScroll = !it.autoScroll) }
    fun toggleTimestamps() = _state.update { it.copy(showTimestamps = !it.showTimestamps) }
    fun toggleHexMode() = _state.update { it.copy(hexMode = !it.hexMode) }
    fun toggleNewline() = _state.update { it.copy(newline = !it.newline) }
    fun setInput(value: String) = _state.update { it.copy(input = value) }
    fun setShowSettings(value: Boolean) = _state.update { it.copy(showSettings = value) }
    fun consumeSnackbar() = _state.update { it.copy(snackbar = null) }

    fun setControlSignals(high: Boolean) {
        monitor.setControlSignals(dtr = high, rts = high)
        _state.update { it.copy(dtr = high, rts = high) }
    }

    fun setDtr(high: Boolean) { monitor.setControlSignals(high, null); _state.update { it.copy(dtr = high) } }
    fun setRts(high: Boolean) { monitor.setControlSignals(null, high); _state.update { it.copy(rts = high) } }
    fun toggleSendHex() = _state.update { it.copy(sendHex = !it.sendHex) }
    fun setEnding(ending: MonitorEnding) = _state.update { it.copy(ending = ending) }

    fun clearBuffer() {
        synchronized(allLines) { allLines.clear(); pending.clear() }; dropped = 0
        _state.update { it.copy(lines = emptyList(), droppedLines = 0) }
    }

    fun send(text: String = _state.value.input, hex: Boolean = _state.value.sendHex, newline: Boolean = false, ending: MonitorEnding = _state.value.ending) {
        if (!monitor.isConnected) { _state.update { it.copy(snackbar = "请先连接串口") }; return }
        if (text.isEmpty()) return
        val payload = try { if (hex) parseMonitorHex(text) else text.toByteArray() }
        catch (e: IllegalArgumentException) { _state.update { it.copy(snackbar = e.message) }; return }
        val suffix = if (newline) MonitorEnding.CRLF.suffix else ending.suffix
        viewModelScope.launch {
            monitor.send(payload + suffix.toByteArray(), false)
            _state.update { it.copy(input = if (text == it.input) "" else it.input, history = (listOf(text) + it.history.filterNot { old -> old == text }).take(30)) }
        }
    }

    fun addQuickCommand(label: String, payload: String, hex: Boolean, appendNewline: Boolean = true, id: Long = 0) {
        if (label.isBlank() || payload.isEmpty()) return
        if (hex) try { parseMonitorHex(payload) } catch (e: IllegalArgumentException) { _state.update { it.copy(snackbar = e.message) }; return }
        viewModelScope.launch {
            db.quickCommandDao().upsert(
                QuickCommand(id = id, label = label.trim(), payload = payload, hex = hex, appendNewline = appendNewline, sortOrder = _state.value.quickCommands.firstOrNull { it.id == id }?.sortOrder ?: _state.value.quickCommands.size),
            )
        }
    }

    fun deleteQuickCommand(id: Long) {
        viewModelScope.launch { db.quickCommandDao().delete(id) }
    }

    fun exportLog(): String? {
        val s = _state.value
        val body = synchronized(allLines) {
            allLines.joinToString("\n") { line ->
                val ts = if (s.showTimestamps) "[${timeFormat.format(Date(line.timestampMs))}] " else ""
                ts + (if (line.isRx) "RX " else "TX ") + monitorBody(line, s.hexMode)
            }
        }
        if (body.isEmpty()) return null
        viewModelScope.launch {
            runCatching { db.monitorLogDao().insert(MonitorLog(name = "Serial ${Date()}", content = body, lineCount = allLines.size)) }
        }
        return body
    }

    override fun onCleared() {
        unwatch?.invoke()
        unwatch = null
        monitor.release()
        super.onCleared()
    }
}
