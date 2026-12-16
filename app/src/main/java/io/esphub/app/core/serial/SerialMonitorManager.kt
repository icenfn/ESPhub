package io.esphub.app.core.serial

import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import io.esphub.app.core.model.MonitorConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Serial monitor core.
 *
 * Remake notes vs. the original 1.3.8 monitor:
 *  - the read loop never blocks the writer (separate mutex) and uses a bounded drop-oldest channel,
 *    so a slow UI can no longer stall the UART;
 *  - a raw byte ring buffer + a line splitter are kept separately, so pausing the view does not
 *    lose bytes and switching between TEXT/HEX does not require re-reading the port;
 *  - every received line carries an optional timestamp and a monotonic sequence number, which is
 *    what the filter/search and the log export operate on.
 */
class SerialMonitorManager {

    data class Line(
        val seq: Long,
        val timestampMs: Long,
        val text: String,
        val bytes: ByteArray,
        val isRx: Boolean,
    ) {
        fun formatted(showTimestamp: Boolean, hex: Boolean): String {
            val body = if (hex) bytes.joinToString(" ") { String.format(Locale.US, "%02X", it) } else text
            if (!showTimestamp) return body
            val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(timestampMs))
            return "[$ts] $body"
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()
    private var readJob: Job? = null

    private var port: UsbSerialPort? = null

    private val _state = MutableStateFlow<MonitorConnectionState>(MonitorConnectionState.Disconnected)
    val state: StateFlow<MonitorConnectionState> = _state.asStateFlow()

    /** Bounded, drop-oldest stream of decoded lines. Never suspends the reader. */
    private val _lines = MutableSharedFlow<Line>(
        replay = 0,
        extraBufferCapacity = 2048,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val lines: SharedFlow<Line> = _lines.asSharedFlow()

    private val _rxBytes = MutableStateFlow(0L)
    val rxBytes: StateFlow<Long> = _rxBytes.asStateFlow()

    private val _txBytes = MutableStateFlow(0L)
    val txBytes: StateFlow<Long> = _txBytes.asStateFlow()

    private var seq = 0L
    private val pending = ByteArrayOutputStream()
    private var lastByteAt = 0L

    val isConnected: Boolean get() = port != null

    suspend fun connect(usbManager: UsbManager, deviceId: Int, portIndex: Int, baudRate: Int) {
        disconnect()
        _state.value = MonitorConnectionState.Connecting("$deviceId:$portIndex")
        val driver = UsbSerialProberCompat.driverFor(usbManager, deviceId)
            ?: run {
                _state.value = MonitorConnectionState.Error("Device $deviceId not found")
                return
            }
        val p = driver.ports.getOrNull(portIndex)
            ?: run {
                _state.value = MonitorConnectionState.Error("Port $portIndex not found")
                return
            }
        val connection = usbManager.openDevice(driver.device)
            ?: run {
                _state.value = MonitorConnectionState.Error("Cannot open USB device (permission denied?)")
                return
            }
        try {
            p.open(connection)
            p.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            p.dtr = true
            p.rts = true
        } catch (t: Throwable) {
            runCatching { p.close() }
            _state.value = MonitorConnectionState.Error(t.message ?: "open failed")
            return
        }
        port = p
        _state.value = MonitorConnectionState.Connected(driver.device.deviceName, baudRate)
        startReading()
    }

    fun setBaudRate(baudRate: Int) {
        val p = port ?: return
        runCatching { p.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE) }
        (_state.value as? MonitorConnectionState.Connected)?.let {
            _state.value = it.copy(baudRate = baudRate)
        }
    }

    fun setControlSignals(dtr: Boolean?, rts: Boolean?) {
        val p = port ?: return
        dtr?.let { runCatching { p.dtr = it } }
        rts?.let { runCatching { p.rts = it } }
    }

    private fun startReading() {
        readJob = scope.launch {
            val buffer = ByteArray(4096)
            while (isActive) {
                val p = port
                if (p == null) break
                val outcome = runCatching {
                    val read = p.read(buffer, 60)
                    if (read > 0) {
                        _rxBytes.value += read
                        synchronized(pending) { pending.write(buffer, 0, read) }
                        lastByteAt = System.currentTimeMillis()
                        splitLines()
                    } else {
                        flushPending(force = true)
                    }
                    read
                }
                if (outcome.isFailure) {
                    _state.value = MonitorConnectionState.Error(outcome.exceptionOrNull()?.message ?: "读取失败")
                    break
                }
                if (outcome.getOrDefault(0) < 0) break
            }
            flushPending(force = true)
        }
    }

    /** 按 CR/LF 切行；每切出一行就按该行实际长度从缓冲区扣掉，只扣一次。 */
    private fun splitLines() {
        while (true) {
            val bytes = snapshot()
            var cut = -1
            for (i in bytes.indices) {
                if (bytes[i] == '\n'.code.toByte()) { cut = i; break }
            }
            if (cut < 0) {
                if (bytes.size > MAX_LINE) {
                    emit(bytes.copyOfRange(0, MAX_LINE), force = true)
                    consume(MAX_LINE)
                }
                return
            }
            emit(bytes.copyOfRange(0, cut + 1), force = true)
            consume(cut + 1)
        }
    }

    private fun snapshot(): ByteArray = synchronized(pending) { pending.toByteArray() }

    /** 从缓冲区头部扣掉 n 个字节；扣多了也不会算成负数。 */
    private fun consume(n: Int) {
        if (n <= 0) return
        synchronized(pending) {
            val rest = pending.toByteArray()
            val drop = n.coerceAtMost(rest.size)
            pending.reset()
            if (drop < rest.size) pending.write(rest, drop, rest.size - drop)
        }
    }

    private fun flushPending(force: Boolean) {
        val bytes = snapshot()
        if (bytes.isNotEmpty() && (force || System.currentTimeMillis() - lastByteAt > 40)) {
            emit(bytes, force = true)
            consume(bytes.size)
        }
    }

    /** 只发布一行，不碰缓冲区——缓冲区的消费由调用方按实际字节数负责。 */
    private fun emit(bytes: ByteArray, force: Boolean) {
        if (bytes.isEmpty()) return
        val clean = bytes.toString(Charsets.UTF_8).trimEnd('\r', '\n')
        _lines.tryEmit(Line(++seq, System.currentTimeMillis(), clean, bytes, true))
    }

    suspend fun send(payload: ByteArray, appendNewline: Boolean) {
        val p = port ?: return
        val data = if (appendNewline) payload + "\r\n".toByteArray() else payload
        writeMutex.withLock {
            try {
                p.write(data, 2000)
                _txBytes.value += data.size
                _lines.tryEmit(
                    Line(++seq, System.currentTimeMillis(), data.toString(Charsets.UTF_8).trimEnd('\r', '\n'), data, false),
                )
            } catch (t: Throwable) {
                _state.value = MonitorConnectionState.Error(t.message ?: "write failed")
            }
        }
    }

    fun disconnect() {
        readJob?.cancel()
        readJob = null
        val p = port
        port = null
        if (p != null) runCatching { p.close() }
        _state.value = MonitorConnectionState.Disconnected
        synchronized(pending) { pending.reset() }
    }

    fun release() {
        disconnect()
        scope.cancel()
    }

    /** Pull any partial line sitting in the buffer (used by "pause" so nothing is lost). */
    fun flushNow() {
        flushPending(force = true)
    }

    private companion object {
        const val MAX_LINE = 64 * 1024
    }
}
