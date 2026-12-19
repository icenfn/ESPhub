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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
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
    val controlSignals: Boolean = true,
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
    private val visibleCap = maxLines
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
        _state.update { s -> s.copy(devices = list, selectedDeviceId = s.selectedDeviceId?.takeIf { id -> list.any { it.first == id } } ?: list.firstOrNull()?.first) }
    }

    fun selectDevice(deviceId: Int) = _state.update { it.copy(selectedDeviceId = deviceId) }
    fun setBaudInput(value: String) = _state.update { it.copy(baudRateInput = value) }
    fun applyBaudRate() {
        val v = _state.value.baudRateInput.toIntOrNull()?.takeIf { it in 300..4_000_000 } ?: run {
            notify("波特率应为 300–4000000 的整数")
            return
        }
        _state.update { it.copy(baudRate = v) }
        monitor.setBaudRate(v)
    }

    fun toggleConnection() {
        val s = _state.value
        if (s.connection is MonitorConnectionState.Connecting) return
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
                _state.update { it.copy(connection = MonitorConnectionState.Connecting(deviceId.toString())) }
                val device = UsbHub.devices(getApplication()).firstOrNull { it.deviceId == deviceId }
                if (device == null || !UsbHub.requestPermission(getApplication(), device)) {
                    _state.update { it.copy(connection = MonitorConnectionState.Disconnected, snackbar = "未获得 USB 访问权限") }
                    return@launch
                }
                withContext(Dispatchers.IO) { monitor.connect(usbManager, deviceId, 0, s.baudRate) }
                _state.update { it.copy(controlSignals = true) }
            } catch (t: CancellationException) {
                throw t
            } catch (t: PortOccupiedException) {
                _state.update { it.copy(connection = MonitorConnectionState.Error("串口被其他功能占用"), snackbar = "串口被其他功能占用：${t.message ?: ""}") }
            } catch (t: Throwable) {
                ErrorLogStore.log(getApplication(), Level.Error, "Serial monitor", t.message ?: "Serial monitor connection failed", t)
                _state.update { it.copy(connection = MonitorConnectionState.Error(t.message ?: "连接失败"), snackbar = t.message) }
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
    fun notify(message: String) = _state.update { it.copy(snackbar = message) }

    fun setControlSignals(high: Boolean) {
        monitor.setControlSignals(dtr = high, rts = high)
        _state.update { it.copy(controlSignals = high) }
    }

    fun clearBuffer() {
        synchronized(allLines) { allLines.clear(); pending.clear() }; dropped = 0
        _state.update { it.copy(lines = emptyList(), droppedLines = 0) }
    }

    fun send(text: String = _state.value.input, hex: Boolean = _state.value.hexMode, newline: Boolean = _state.value.newline) {
        if (text.isEmpty()) return
        if (!monitor.isConnected) { notify("请先连接串口"); return }
        viewModelScope.launch {
            try {
                val payload = if (hex) MonitorLogTools.parseHex(text) else text.toByteArray()
                withContext(Dispatchers.IO) { monitor.send(payload, newline) }
                if (monitor.state.value is MonitorConnectionState.Connected && text == _state.value.input) _state.update { it.copy(input = "") }
            } catch (t: CancellationException) {
                throw t
            } catch (t: IllegalArgumentException) {
                notify("HEX 格式无效，请输入完整的十六进制字节，例如 01 02 FF")
            }
        }
    }

    fun addQuickCommand(label: String, payload: String, hex: Boolean, appendNewline: Boolean = true) {
        viewModelScope.launch {
            db.quickCommandDao().upsert(
                QuickCommand(label = label, payload = payload, hex = hex, appendNewline = appendNewline, sortOrder = _state.value.quickCommands.size),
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
                ts + (if (line.isRx) "RX " else "TX ") + line.text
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
