package io.esphub.app.ui.flash

import android.app.Application
import android.hardware.usb.UsbManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.esphub.app.R
import io.esphub.app.core.diagnostics.ErrorLogStore
import io.esphub.app.core.diagnostics.Level
import io.esphub.app.core.esp.EspFlasher
import io.esphub.app.core.serial.UsbHub
import io.esphub.app.core.serial.UsbSerialProberCompat
import io.esphub.app.core.esp.FirmwareParser
import io.esphub.app.core.esp.Chip
import io.esphub.app.core.model.ChipInfo
import io.esphub.app.core.model.FirmwareFile
import io.esphub.app.core.model.FirmwareImage
import io.esphub.app.core.model.FirmwareKind
import io.esphub.app.core.model.ImageSegment
import io.esphub.app.core.model.FlashConfig
import io.esphub.app.core.model.FlashStage
import io.esphub.app.core.model.FlashStatus
import io.esphub.app.core.model.ResetStrategy
import io.esphub.app.core.serial.SerialPortCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class FlashUiState(
    val devices: List<DeviceEntry> = emptyList(),
    val selectedDeviceId: Int? = null,
    val connected: Boolean = false,
    val chipInfo: ChipInfo = ChipInfo(),
    val baudRate: Int = 115200,
    val files: List<FirmwareFile> = emptyList(),
    val flashMode: String = "DIO",
    val flashFreq: String = "40m",
    val flashSize: String = "4MB",
    val eraseAll: Boolean = false,
    val compress: Boolean = true,
    val chip: Chip? = null,
    val useStub: Boolean = true,
    val resetStrategy: ResetStrategy = ResetStrategy.Classic,
    val status: FlashStatus = FlashStatus.Idle,
    val progress: Int = 0,
    val stageLabel: String = "",
    val message: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val dumpAddress: String = "0",
    val dumpSizeIndex: Int = 5,
    val dumpFile: File? = null,
    val logs: List<String> = emptyList(),
    val logsFailed: Boolean = false,
)

data class DeviceEntry(
    val deviceId: Int,
    val label: String,
    val subtitle: String,
    val supported: Boolean,
    val hasPermission: Boolean,
)

class FlashViewModel(app: Application) : AndroidViewModel(app) {

    private val appRef: Application = app

    private val _state = MutableStateFlow(FlashUiState())
    val state: StateFlow<FlashUiState> = _state.asStateFlow()

    private val usbManager: UsbManager =
        app.getSystemService(Application.USB_SERVICE) as UsbManager
    private var flasher: EspFlasher? = null

    private var unwatch: (() -> Unit)? = null

    init {
        refreshDevices()
        // 插拔与授权结果都要刷新列表，否则"先开应用再插线"永远看不到设备
        unwatch = UsbHub.watch(getApplication()) { refreshDevices() }
    }

    fun refreshDevices() {
        val manager = UsbHub.usbManager(getApplication())
        val entries = UsbHub.devices(getApplication()).map { device ->
            DeviceEntry(
                deviceId = device.deviceId,
                label = UsbSerialProberCompat.label(device),
                subtitle = UsbSerialProberCompat.describe(device),
                supported = UsbSerialProberCompat.isSupported(manager, device),
                hasPermission = manager.hasPermission(device),
            )
        }
        _state.update { it.copy(devices = entries) }
    }

    override fun onCleared() {
        unwatch?.invoke()
        unwatch = null
        super.onCleared()
    }

    fun selectDevice(deviceId: Int) = _state.update { it.copy(selectedDeviceId = deviceId) }
    fun setBaudRate(value: Int) = _state.update { it.copy(baudRate = value) }
    fun setFlashMode(value: String) = _state.update { it.copy(flashMode = value) }
    fun setFlashFreq(value: String) = _state.update { it.copy(flashFreq = value) }
    fun setFlashSize(value: String) = _state.update { it.copy(flashSize = value) }
    fun setEraseAll(value: Boolean) = _state.update { it.copy(eraseAll = value) }
    fun setChip(chip: Chip?) = _state.update { it.copy(chip = chip) }

    fun setCompress(value: Boolean) = _state.update { it.copy(compress = value) }
    fun setUseStub(value: Boolean) = _state.update { it.copy(useStub = value) }
    fun setResetStrategy(value: ResetStrategy) = _state.update { it.copy(resetStrategy = value) }
    fun clearError() = _state.update { it.copy(error = null) }

    fun reportError(message: String) = _state.update { it.copy(error = message) }
    fun setDumpAddress(value: String) = _state.update { it.copy(dumpAddress = value) }
    fun setDumpSizeIndex(value: Int) = _state.update { it.copy(dumpSizeIndex = value) }

    /** 批量导入固件：每个文件都解析元信息并按类型给出默认起始地址。 */
    fun addFiles(files: List<File>) {
        if (files.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val added = ArrayList<FirmwareFile>()
            for (file in files) {
                val bytes = runCatching { file.readBytes() }.getOrElse {
                    _state.update { st -> st.copy(error = "读取 ${file.name} 失败：${it.message}") }
                    continue
                }
                val head = bytes.copyOfRange(0, minOf(bytes.size, 0x8200))
                val meta = runCatching { FirmwareParser.probe(head) }.getOrNull()
                val kind = meta?.kind ?: FirmwareKind.Unknown
                val address = when (kind) {
                    FirmwareKind.Bootloader -> 0x0L
                    FirmwareKind.PartitionTable -> 0x8000L
                    FirmwareKind.OtaData -> 0xE000L
                    FirmwareKind.App -> 0x10000L
                    FirmwareKind.Factory -> 0x0L
                    else -> 0x0L
                }
                added += FirmwareFile(
                    name = file.name,
                    path = file.absolutePath,
                    size = file.length(),
                    address = address,
                    detectedKind = kind,
                    meta = meta,
                )
            }
            if (added.isNotEmpty()) {
                _state.update { st ->
                    val merged = st.files.associateBy { it.path } + added.associateBy { it.path }
                    st.copy(files = merged.values.sortedBy { it.address })
                }
            }
        }
    }

    fun addFile(file: File) = addFiles(listOf(file))

    fun removeFile(path: String) = _state.update { s -> s.copy(files = s.files.filterNot { it.path == path }) }

    fun setFileAddress(path: String, address: Long) =
        _state.update { s -> s.copy(files = s.files.map { if (it.path == path) it.copy(address = address) else it }.sortedBy { it.address }) }

    fun connectAndFlash(deviceId: Int? = null) {
        val s = _state.value
        val deviceId = deviceId ?: s.selectedDeviceId ?: run {
            _state.update { it.copy(error = "未找到可用的 USB 设备，请确认数据线支持数据传输、OTG 已开启") }
            return
        }
        if (s.files.isEmpty()) {
            _state.update { it.copy(error = getApplication<io.esphub.app.MyApplication>().getString(R.string.msg_pick_firmware_first)) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, logs = emptyList(), logsFailed = false, status = FlashStatus.Stage(FlashStage.Preparing, 0, "准备连接")) }
                        try {
                SerialPortCoordinator.requestPort("flash-$deviceId", SerialPortCoordinator.PortOccupant.Flasher) {
                    val f = EspFlasher(getApplication(), usbManager) { st -> applyStatus(st) }
                    flasher = f
                    val reset = s.resetStrategy
                    f.open(deviceId, 0, s.baudRate, reset)
                    f.connect(s.chip, useStub = s.useStub)
                    val info = f.readChipInfo()
                    _state.update { it.copy(connected = true, chipInfo = info) }
                    val config = FlashConfig(
                        baudRate = s.baudRate,
                        flashMode = s.flashMode,
                        flashFreq = s.flashFreq,
                        flashSize = s.flashSize,
                        eraseAll = s.eraseAll,
                        compress = s.compress,
                        useStub = s.useStub,
                        resetStrategy = reset,
                    )
                    // 每个文件整体作为一个段，写进用户给它指定的地址；所有文件在同一次
                    // 会话里写完，收尾只做一次。上游对裸 bin 就是这个做法：不解析镜像
                    // 内部的段结构，也不按 4KB 重新铺开落位。
                    var lastError: String? = null
                    val segments = mutableListOf<ImageSegment>()
                    for (file in s.files) {
                        val bytes = withContext(Dispatchers.IO) {
                            runCatching { File(file.path).readBytes() }.getOrNull()
                        }
                        if (bytes == null || bytes.isEmpty()) {
                            lastError = "${file.name}：读取失败或文件为空"
                            break
                        }
                        segments += ImageSegment(file.address, bytes, file.name)
                    }
                    if (lastError == null) {
                        val image = FirmwareImage(
                            segments = segments,
                            chipId = info.chipId,
                            flashMode = 0,
                            flashSize = 0,
                            flashFreq = 0,
                            entryPoint = 0L,
                        )
                        f.flash(image, config)
                    }
                    f.close()
                    if (lastError != null) _state.update { it.copy(error = lastError) }
                }
            } catch (t: Throwable) {
                val reason = t.message ?: "烧录失败"
                appendLog("流程中断，可复制上面的日志")
                ErrorLogStore.log(getApplication(), Level.Error, "烧录失败", reason, t)
                _state.update { it.copy(error = reason, logsFailed = true, status = FlashStatus.Error(FlashStage.Failed, reason)) }
            } finally {
                flasher = null
                _state.update { it.copy(busy = false, connected = false) }
            }
        }
    }

    private var lastStatusAt = 0L
    private var lastPercent = -1

    private val logTime = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)

    /** 每条带回调的消息都进日志面板，不参与进度合并节流，否则会丢步骤。 */
    private fun appendLog(message: String) {
        if (message.isBlank()) return
        _state.update { it.copy(logs = (it.logs + "${logTime.format(java.util.Date())}  $message").takeLast(500)) }
    }

    private fun stageCn(stage: FlashStage): String = when (stage) {
        FlashStage.Preparing -> "准备"
        FlashStage.Connecting -> "复位"
        FlashStage.Handshaking -> "握手"
        FlashStage.Writing -> "写入"
        FlashStage.Finalizing -> "收尾"
        FlashStage.Verifying -> "校验"
        FlashStage.Reading -> "读取"
        FlashStage.Done -> "完成"
        else -> "失败"
    }

    private fun applyStatus(status: FlashStatus) {
        when (status) {
            is FlashStatus.Stage -> if (status.message.isNotBlank()) appendLog(status.message)
            is FlashStatus.Success -> appendLog(status.message)
            is FlashStatus.Error -> appendLog(status.message)
            else -> Unit
        }
        // 烧录时每收一块数据都会回调，按 80ms 合并，进度条足够顺滑又不会压垮重组
        if (status is FlashStatus.Stage) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastStatusAt < 80 && status.percent == lastPercent) return
            lastStatusAt = now
            lastPercent = status.percent
        }
        when (status) {
            is FlashStatus.Stage -> _state.update {
                it.copy(status = status, progress = status.percent, stageLabel = stageCn(status.stage), message = status.message)
            }
            is FlashStatus.Success -> _state.update {
                it.copy(status = status, progress = 100, stageLabel = stageCn(status.stage), message = status.message)
            }
            is FlashStatus.Error -> _state.update {
                it.copy(status = status, stageLabel = "失败", logsFailed = true, message = status.message, error = status.message)
            }
            FlashStatus.Idle -> _state.update { it.copy(status = FlashStatus.Idle, progress = 0) }
        }
    }
    /** 导出（Dump）：读取 flash 指定区间并保存为文件，供分享。 */
    fun startDump(deviceId: Int? = null) {
        val s = _state.value
        val deviceId = deviceId ?: s.selectedDeviceId ?: run {
            _state.update { it.copy(error = appRef.getString(io.esphub.app.R.string.msg_device_list_empty)) }
            return
        }
        val offset = s.dumpAddress.toLongOrNull() ?: 0L
        val size = dumpSizeBytes(s.dumpSizeIndex)
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, dumpFile = null) }
                        try {
                SerialPortCoordinator.requestPort("flash-$deviceId", SerialPortCoordinator.PortOccupant.Flasher) {
                    val f = EspFlasher(getApplication(), usbManager) { st -> applyStatus(st) }
                    flasher = f
                    f.open(deviceId, 0, s.baudRate, s.resetStrategy)
                    f.connect(s.chip, useStub = s.useStub)
                    val data = f.readFlash(offset, size) { percent ->
                        _state.update {
                            it.copy(
                                progress = percent,
                                stageLabel = appRef.getString(io.esphub.app.R.string.label_executing),
                                status = FlashStatus.Stage(FlashStage.Writing, percent, "dump"),
                            )
                        }
                    }
                    f.close()
                    val target = File(appRef.cacheDir, "dump_${offset.toString(16)}_${System.currentTimeMillis()}.bin")
                    withContext(Dispatchers.IO) { target.writeBytes(data) }
                    appendLog("已保存 %.1f KB 到 ${target.name}".format(target.length() / 1024.0))
                    _state.update { it.copy(dumpFile = target, progress = 100) }
                                    }
            } catch (t: Throwable) {
                _state.update { it.copy(error = t.message ?: appRef.getString(io.esphub.app.R.string.msg_unknown_error)) }
            } finally {
                flasher = null
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun dumpSizeBytes(index: Int): Int = when (index) {
        0 -> 128 * 1024
        1 -> 256 * 1024
        2 -> 512 * 1024
        3 -> 1024 * 1024
        4 -> 2 * 1024 * 1024
        5 -> 4 * 1024 * 1024
        6 -> 8 * 1024 * 1024
        7 -> 16 * 1024 * 1024
        else -> 32 * 1024 * 1024
    }

}
