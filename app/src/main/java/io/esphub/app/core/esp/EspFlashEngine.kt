package io.esphub.app.core.esp

import android.content.Context
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialPort
import io.esphub.app.core.model.ChipInfo
import io.esphub.app.core.model.FirmwareImage
import io.esphub.app.core.model.FlashConfig
import io.esphub.app.core.model.FlashException
import io.esphub.app.core.model.FlashStage
import io.esphub.app.core.model.FlashStatus
import io.esphub.app.core.model.ImageChipID
import io.esphub.app.core.model.ResetStrategy
import io.esphub.app.core.serial.UsbHub
import io.esphub.app.core.serial.UsbSerialProberCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.zip.Deflater

/** Standalone ESP ROM/stub flashing session. Implements the Espressif serial protocol directly. */
class EspFlashEngine(
    private val context: Context,
    private val usbManager: UsbManager,
    private val onStatus: (FlashStatus) -> Unit,
) {
    private var port: UsbSerialPort? = null
    private var chip: Chip? = null
    private var targetBaud = 115200
    private var activeBaud = ROM_BAUD
    private var useStub = false
    private var nativeUsb = false
    private val pendingFrames = ArrayDeque<ByteArray>()
    private val rx = ByteArray(4096)
    private val slip = SlipReader()

    private fun emit(stage: FlashStage, percent: Int = 0, message: String = "") {
        onStatus(FlashStatus.Stage(stage, percent.coerceIn(0, 100), message))
    }

    private fun fail(message: String, code: Int = -1): Nothing {
        onStatus(FlashStatus.Error(FlashStage.Failed, message, code))
        throw FlashException(message, code)
    }

    suspend fun open(deviceId: Int, portIndex: Int, baudRate: Int, reset: ResetStrategy) {
        emit(FlashStage.Preparing, 0, "打开串口")
        val driver = UsbSerialProberCompat.driverFor(usbManager, deviceId)
            ?: fail("未找到可用的 USB 设备")
        if (!UsbHub.requestPermission(context, driver.device)) fail("未获得 USB 访问权限")
        val serial = driver.ports.getOrNull(portIndex) ?: fail("未找到端口 $portIndex")
        val connection = usbManager.openDevice(driver.device) ?: fail("无法打开 USB 设备")
        try {
            serial.open(connection)
            serial.setParameters(ROM_BAUD, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            serial.dtr = false
            serial.rts = false
        } catch (t: Throwable) {
            runCatching { serial.close() }
            throw t
        }
        port = serial
        nativeUsb = driver.device.vendorId == 0x303A
        targetBaud = baudRate
        activeBaud = ROM_BAUD
        emit(FlashStage.Connecting, 0, "进入下载模式")
        if (!nativeUsb) when (reset) {
            ResetStrategy.Classic -> {
                serial.dtr = false; serial.rts = true; delay(120)
                serial.dtr = true; serial.rts = false; delay(80)
                serial.dtr = false
            }
            ResetStrategy.UsbJtag -> {
                runCatching { serial.setParameters(1200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE) }
                delay(400)
                runCatching { serial.setParameters(ROM_BAUD, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE) }
            }
            ResetStrategy.Manual -> Unit
        }
        delay(150)
        drain()
    }

    suspend fun connect(selected: Chip?, enableStub: Boolean = true) = withContext(Dispatchers.IO) {
        emit(FlashStage.Handshaking, 0, "同步 ROM 下载器")
        val sync = byteArrayOf(7, 7, 0x12, 0x20) + ByteArray(32) { 0x55 }
        var synced = false
        repeat(10) {
            if (!synced) {
                runCatching { command(CMD_SYNC, sync, responseTimeout = 650) }
                    .onSuccess { synced = true }
            }
        }
        if (!synced) fail(if (nativeUsb) "芯片没有响应，请按住 BOOT 并点按 RST 后重试" else "芯片没有响应，请确认数据线和下载模式")
        chip = selected ?: identifyChip()
            ?: fail("无法识别芯片，请手动选择型号")
        emit(FlashStage.Handshaking, 35, "已识别 ${chip!!.label}")
        useStub = false
        if (enableStub) {
            val stub = if (chip!!.stubAsset.isNotBlank()) StubFlasher.load(context, chip!!) else null
            if (stub == null) {
                emit(FlashStage.Handshaking, 55, "${chip!!.label} 暂无内置高速组件，使用 ROM 兼容模式")
            } else {
                emit(FlashStage.Handshaking, 45, "加载 ${chip!!.label} 高速组件")
                uploadRam(stub.text, stub.textStart)
                stub.data?.let { uploadRam(it, stub.dataStart) }
                command(CMD_MEM_END, ints(0, stub.entry.toInt()), timeout = 3000)
                val greeting = nextFrame(4000) ?: fail("高速组件没有响应")
                if (!greeting.contentEquals(STUB_GREETING)) {
                    fail("高速组件启动握手无效：${greeting.toHex()}")
                }
                useStub = true
                emit(FlashStage.Handshaking, 85, "高速模式已启动")
            }
        }
        if (targetBaud != ROM_BAUD) setBaud(targetBaud)
        command(CMD_SPI_ATTACH, if (useStub) ints(0) else ints(0, 0))
        emit(FlashStage.Handshaking, 100, if (useStub) "高速模式就绪" else "ROM 兼容模式就绪")
    }

    suspend fun readChipInfo(): ChipInfo = ChipInfo(
        chipId = chip?.let { ImageChipID.fromId(it.imageChipId) } ?: ImageChipID.UNKNOWN,
        description = chip?.label ?: "未知型号",
        features = if (useStub) "高速模式" else "ROM 兼容模式",
    )

    suspend fun flash(image: FirmwareImage, config: FlashConfig) = withContext(Dispatchers.IO) {
        val target = chip ?: fail("尚未连接芯片")
        if (config.compress && !useStub && !target.romSupportsDeflate) fail("该芯片需要高速组件才能压缩传输")
        image.segments.forEach { segment ->
            if (segment.address < 0 || segment.address % SECTOR != 0L) fail("烧录地址必须按 4 KB 对齐：${segment.name}")
        }
        if (config.eraseAll) {
            if (!useStub) fail("全片擦除需要高速模式，请开启高速模式后重试")
            emit(FlashStage.Erasing, 0, "擦除整片 Flash")
            command(CMD_ERASE_FLASH, timeout = 180_000)
        }
        if (!useStub) configureRomFlash(config)
        val total = image.segments.sumOf { it.size }.coerceAtLeast(1)
        var completed = 0
        var compressedWrite = false
        image.segments.forEach { segment ->
            val raw = segment.data
            if (raw.isEmpty()) return@forEach
            val addr = segment.address.toInt()
            val compressed = if (config.compress && (useStub || target.romSupportsDeflate)) {
                deflate(raw).takeIf { it.size < raw.size }
            } else null
            val data = compressed ?: raw
            val deflated = compressed != null
            compressedWrite = compressedWrite || deflated
            val packetSize = if (useStub) if (nativeUsb) 0x800 else 0x4000 else 0x400
            val blocks = (data.size + packetSize - 1) / packetSize
            emit(FlashStage.Writing, completed * 100 / total, "写入 ${segment.name.ifBlank { "0x${addr.toString(16)}" }} (${raw.size / 1024} KB)")
            val beginSize = if (deflated && useStub) raw.size else ((raw.size + SECTOR.toInt() - 1) / SECTOR.toInt()) * SECTOR.toInt()
            val begin = ints(beginSize, blocks, packetSize, addr) +
                if (!useStub && target != Chip.ESP32) ints(0) else ByteArray(0)
            command(if (deflated) CMD_DEFL_BEGIN else CMD_FLASH_BEGIN, begin, timeout = maxOf(15_000, raw.size / 1024 * 150))
            var cursor = 0
            var sequence = 0
            while (cursor < data.size) {
                val end = minOf(cursor + packetSize, data.size)
                val source = data.copyOfRange(cursor, end)
                val pad = packetSize - source.size
                val chunk = if (pad == 0) source else source + ByteArray(pad) { 0xFF.toByte() }
                val body = ints(chunk.size, sequence, 0, 0) + chunk
                command(if (deflated) CMD_DEFL_DATA else CMD_FLASH_DATA, body, xor(chunk), timeout = 20_000)
                cursor = end
                sequence++
                val percent = ((completed + raw.size.toLong() * cursor / data.size) * 100 / total).toInt()
                emit(FlashStage.Writing, percent, "传输 ${if (deflated) "压缩" else "固件"}数据")
            }
            emit(FlashStage.Verifying, completed * 100 / total, "校验 0x${addr.toString(16)}")
            verify(addr, raw)
            completed += raw.size
        }
        emit(FlashStage.Finalizing, 98, "完成写入并重启")
        command(if (compressedWrite) CMD_DEFL_END else CMD_FLASH_END, ints(0), timeout = 30_000)
        onStatus(FlashStatus.Success(FlashStage.Done, "烧录完成"))
    }

    private fun identifyChip(): Chip? {
        // ESP32-S3 exposes chip_id in GET_SECURITY_INFO. It must precede the
        // legacy magic-register fallback used by older ROMs.
        runCatching {
            val info = command(CMD_GET_SECURITY_INFO, responseData = -1, timeout = 3000)
            if (info.size >= 16) {
                val id = readInt(info, 12)
                Chip.fromImageChipId(id)
            } else null
        }.getOrNull()?.let { return it }

        // Espressif's ROM chip-detection register starts at 0x40001000.
        val magic = runCatching { readRegister(0x40001000) }.getOrNull()
        return magic?.let(Chip::fromMagic)
    }

    private fun readRegister(address: Int): Int {
        val payload = ints(address)
        val frame = ByteArrayOutputStream(payload.size + 8).apply {
            write(0); write(CMD_READ_REG); write(payload.size); write(0)
            writeIntLE(0); write(payload)
        }.toByteArray()
        port?.write(slipEncode(frame), 3000) ?: fail("串口已关闭")
        val response = nextFrame(3000) ?: fail("芯片识别超时")
        if (response.size < 10 || (response[1].toInt() and 255) != CMD_READ_REG) fail("芯片识别回包无效")
        if (response[8].toInt() != 0) fail("芯片识别失败")
        return readInt(response, 4)
    }

    private fun configureRomFlash(config: FlashConfig?) {
        val sizeId = when (config?.flashSize?.uppercase()) {
            "1MB" -> 0; "2MB" -> 0x10; "8MB" -> 0x30; "16MB" -> 0x40; else -> 0x20
        }
        val sizeBytes = when (config?.flashSize?.uppercase()) {
            "1MB" -> 1 shl 20; "2MB" -> 2 shl 20; "8MB" -> 8 shl 20
            "16MB" -> 16 shl 20; "32MB" -> 32 shl 20; else -> 4 shl 20
        }
        val params = ByteArrayOutputStream(16).apply {
            write(0); write(0); write(sizeId); write(0)
            writeIntLE(sizeBytes); writeIntLE(0x10000); writeIntLE(0x1000)
        }.toByteArray()
        command(CMD_SPI_SET_PARAMS, params)
        val register = chip?.spiConfigReg?.toInt() ?: return
        val current = readRegister(register)
        val frequency = when (config?.flashFreq?.lowercase()) {
            "80m" -> 0x0F; "26m" -> 0x01; "20m" -> 0x02; else -> 0
        }
        val mode = when (config?.flashMode?.uppercase()) {
            "QIO" -> 0; "QOUT" -> 2; "DOUT" -> 3; else -> 1
        }
        val updated = (current and 0xFFFFFF00.toInt()) or (mode shl 1) or frequency
        command(CMD_WRITE_REG, ints(register, updated, -1, 0))
    }

    private fun uploadRam(bytes: ByteArray, address: Long) {
        val block = 0x1800
        val count = (bytes.size + block - 1) / block
        command(CMD_MEM_BEGIN, ints(bytes.size, count, block, address.toInt()))
        var pos = 0
        var seq = 0
        while (pos < bytes.size) {
            val part = bytes.copyOfRange(pos, minOf(pos + block, bytes.size))
            val padded = if (part.size % 4 == 0) part else part + ByteArray(4 - part.size % 4)
            command(CMD_MEM_DATA, ints(part.size, seq, 0, 0) + padded, xor(padded))
            pos += part.size
            seq++
        }
    }

    private fun verify(address: Int, data: ByteArray) {
        val response = command(CMD_FLASH_MD5, ints(address, data.size, 0, 0), responseData = -1,
            timeout = maxOf(10_000, data.size / 1024 * 100))
        val digest = when {
            response.size == 16 -> response
            response.size >= 32 -> response.copyOfRange(0, 32).toString(Charsets.US_ASCII).hexBytes()
            else -> fail("Flash 校验返回长度不足")
        }
        if (!MessageDigest.isEqual(digest, MessageDigest.getInstance("MD5").digest(data))) {
            fail("地址 0x${address.toString(16)} 的 Flash 校验失败")
        }
    }

    private fun setBaud(baud: Int) {
        command(CMD_CHANGE_BAUD, ints(baud, if (useStub) activeBaud else 0))
        Thread.sleep(80)
        port?.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            ?: fail("串口已关闭")
        activeBaud = baud
        Thread.sleep(80)
        drain()
    }

    private fun command(
        op: Int,
        payload: ByteArray = ByteArray(0),
        checksum: Int = 0,
        responseData: Int = 0,
        timeout: Int = 5000,
        responseTimeout: Int = timeout,
        expectResponse: Boolean = true,
    ): ByteArray {
        val frame = ByteArrayOutputStream(payload.size + 8).apply {
            write(0); write(op); write(payload.size and 0xFF); write(payload.size ushr 8)
            writeIntLE(checksum); write(payload)
        }.toByteArray()
        port?.write(slipEncode(frame), timeout) ?: fail("串口已关闭")
        if (!expectResponse) return ByteArray(0)
        val deadline = System.currentTimeMillis() + responseTimeout
        while (System.currentTimeMillis() < deadline) {
            val packet = nextFrame((deadline - System.currentTimeMillis()).toInt()) ?: break
            if (packet.size < 8 || packet[0].toInt() != 1 || (packet[1].toInt() and 0xFF) != op) continue
            val len = readU16(packet, 2)
            val payloadLength = if (responseData < 0) len - 2 else responseData
            if (payloadLength < 0 || len < payloadLength + 2 || packet.size < 8 + len) fail("命令 0x${op.toString(16)} 返回数据不完整")
            val data = packet.copyOfRange(8, 8 + payloadLength)
            val status = packet[8 + payloadLength].toInt() and 0xFF
            if (status != 0) fail("ESP ROM 命令失败 (0x${status.toString(16)})", status)
            return data
        }
        fail("ESP ROM 命令 0x${op.toString(16)} 超时")
    }

    private fun nextFrame(timeout: Int): ByteArray? {
        val end = System.currentTimeMillis() + timeout.coerceAtLeast(1)
        while (pendingFrames.isEmpty() && System.currentTimeMillis() < end) {
            val n = port?.read(rx, minOf(250, (end - System.currentTimeMillis()).toInt()).coerceAtLeast(1)) ?: return null
            if (n > 0) pendingFrames.addAll(slip.accept(rx, n))
        }
        return if (pendingFrames.isEmpty()) null else pendingFrames.removeFirst()
    }

    private fun drain() {
        val scratch = ByteArray(1024)
        repeat(4) { runCatching { port?.read(scratch, 30) } }
        pendingFrames.clear()
        slip.reset()
    }

    fun close() {
        runCatching { port?.close() }
        port = null
        chip = null
        useStub = false
        pendingFrames.clear()
        slip.reset()
    }

    private fun deflate(bytes: ByteArray): ByteArray {
        val encoder = Deflater(6, false)
        encoder.setInput(bytes)
        encoder.finish()
        val output = ByteArrayOutputStream(bytes.size)
        val buffer = ByteArray(8192)
        while (!encoder.finished()) {
            val count = encoder.deflate(buffer)
            if (count == 0 && encoder.needsInput()) break
            output.write(buffer, 0, count)
        }
        encoder.end()
        return output.toByteArray()
    }

    private fun ints(vararg values: Int): ByteArray = ByteArrayOutputStream(values.size * 4).apply {
        values.forEach { writeIntLE(it) }
    }.toByteArray()

    private fun xor(bytes: ByteArray): Int = bytes.fold(0xEF) { value, byte -> value xor (byte.toInt() and 0xFF) }

    private fun slipEncode(data: ByteArray): ByteArray = ByteArrayOutputStream(data.size + 8).apply {
        write(0xC0)
        data.forEach { value -> when (value.toInt() and 0xFF) {
            0xC0 -> { write(0xDB); write(0xDC) }
            0xDB -> { write(0xDB); write(0xDD) }
            else -> write(value.toInt())
        } }
        write(0xC0)
    }.toByteArray()

    private class SlipReader {
        private val buffer = ByteArrayOutputStream()
        private var inFrame = false
        private var escaped = false
        fun reset() { buffer.reset(); inFrame = false; escaped = false }
        fun accept(data: ByteArray, size: Int): List<ByteArray> {
            val frames = ArrayList<ByteArray>()
            repeat(size) { index ->
                val b = data[index].toInt() and 0xFF
                if (b == 0xC0) {
                    if (inFrame && buffer.size() > 0) frames += buffer.toByteArray()
                    buffer.reset(); inFrame = true; escaped = false
                } else if (inFrame && escaped) {
                    when (b) { 0xDC -> buffer.write(0xC0); 0xDD -> buffer.write(0xDB); else -> buffer.reset() }
                    escaped = false
                } else if (inFrame && b == 0xDB) escaped = true
                else if (inFrame) buffer.write(b)
            }
            return frames
        }
    }

    private fun readInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 255) or ((bytes[offset + 1].toInt() and 255) shl 8) or
            ((bytes[offset + 2].toInt() and 255) shl 16) or (bytes[offset + 3].toInt() shl 24)
    private fun readU16(bytes: ByteArray, offset: Int) = (bytes[offset].toInt() and 255) or ((bytes[offset + 1].toInt() and 255) shl 8)
    private fun ByteArrayOutputStream.writeIntLE(value: Int) {
        write(value); write(value ushr 8); write(value ushr 16); write(value ushr 24)
    }
    private fun String.hexBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.toHex(): String = take(48).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) } +
        if (size > 48) " … ($size bytes)" else ""

    companion object {
        private const val ROM_BAUD = 115200
        private const val SECTOR = 0x1000L
        private const val CMD_FLASH_BEGIN = 0x02
        private const val CMD_FLASH_DATA = 0x03
        private const val CMD_FLASH_END = 0x04
        private const val CMD_MEM_BEGIN = 0x05
        private const val CMD_MEM_END = 0x06
        private const val CMD_MEM_DATA = 0x07
        private const val CMD_SYNC = 0x08
        private const val CMD_READ_REG = 0x0A
        private const val CMD_WRITE_REG = 0x09
        private const val CMD_SPI_SET_PARAMS = 0x0B
        private const val CMD_SPI_ATTACH = 0x0D
        private const val CMD_CHANGE_BAUD = 0x0F
        private const val CMD_DEFL_BEGIN = 0x10
        private const val CMD_DEFL_DATA = 0x11
        private const val CMD_DEFL_END = 0x12
        private const val CMD_FLASH_MD5 = 0x13
        private const val CMD_GET_SECURITY_INFO = 0x14
        private const val CMD_ERASE_FLASH = 0xD0
        private val STUB_GREETING = "OHAI".toByteArray(Charsets.US_ASCII)
    }
}
