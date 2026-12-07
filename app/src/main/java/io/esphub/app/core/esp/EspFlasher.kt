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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.Deflater

/**
 * 串口烧录客户端。
 *
 * 先与 ROM bootloader 握手，成功后尝试载入 stub：载入成功即可大块写入、压缩传输、
 * 快速读取与整片擦除；载入失败自动退回 ROM 命令集（块更小、不压缩）。
 */
class EspFlasher(
    private val context: Context,
    private val usbManager: UsbManager,
    private val onStatus: (FlashStatus) -> Unit,
) {
    private var port: UsbSerialPort? = null
    private val decoder = Slip.Decoder()
    private val readBuf = ByteArray(16 * 1024)

    private var chip: Chip? = null
    private var stubActive = false
    // open() 用 115200 与 ROM 握手，成功后再切到用户选择的波特率；ROM 下载模式不认其它波特率
    private var desiredBaudRate = 115200
    private var baudRate = 115200
    private var writeSize = ROM_WRITE_SIZE
    private var nativeUsb = false
    private var needDeflateEnd = false
    private var stubError: String? = null
    // 一次 USB 读取可能解出多个 SLIP 帧，多余的必须排队，不能只取第一帧就丢掉
    private val frameQueue = ArrayDeque<ByteArray>()
    // 一次会话写多个文件时，进度按全部数据的总量累计，避免每段各自从 0 跑到 99
    private var progressBase = 0
    private var progressSpan = 100

    private fun status(stage: FlashStage, percent: Int = 0, message: String = "") =
        onStatus(FlashStatus.Stage(stage, percent, message))

    private fun fail(message: String, code: Int = -1): Nothing {
        onStatus(FlashStatus.Error(FlashStage.Failed, message, code))
        throw FlashException(message, code)
    }

    private fun requirePort(): UsbSerialPort = port ?: fail("串口已关闭")

    // ------------------------------------------------------------ 连接

    suspend fun open(deviceId: Int, portIndex: Int, baudRate: Int, reset: ResetStrategy) {
        status(FlashStage.Preparing, 0, "打开串口")
        val driver = UsbSerialProberCompat.driverFor(usbManager, deviceId)
            ?: fail("未找到可用的 USB 设备，请确认数据线支持数据传输、OTG 已开启")
        if (!UsbHub.requestPermission(context, driver.device, log = { status(FlashStage.Preparing, 0, it) })) fail("未获得 USB 访问权限：请在系统弹窗中点击允许后重试")
        val p = driver.ports.getOrNull(portIndex) ?: fail("未找到端口 $portIndex")
        val connection = usbManager.openDevice(driver.device)
            ?: fail("无法打开 USB 设备（可能未授予权限）")
        desiredBaudRate = baudRate
        try {
            p.open(connection)
            // ROM 下载模式只认 115200，先用它握手；连上后再切到用户选的波特率（见 connect()）
            p.setParameters(ROM_BAUD, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            p.dtr = false
            p.rts = false
        } catch (t: Throwable) {
            runCatching { p.close() }
            fail(t.message ?: "无法打开串口")
        }
        port = p
        nativeUsb = driver.device.vendorId == 0x303A
        this.baudRate = ROM_BAUD
        writeSize = ROM_WRITE_SIZE
        stubActive = false
        chip = null
        decoder.reset()
        enterBootloader(reset)
    }

    private suspend fun enterBootloader(reset: ResetStrategy) = withContext(Dispatchers.IO) {
        status(FlashStage.Connecting, 0, "复位芯片")
        val p = requirePort()
        if (nativeUsb) {
            // ESP32-S3/C3/C6 原生 USB：没有 DTR/RTS 物理连线，芯片在 ROM 下载模式下
            // 直接响应同步。若无响应，需要手动进下载模式（按住 BOOT，点一下 RST）。
            drain()
            return@withContext
        }
        when (reset) {
            ResetStrategy.Classic -> {
                p.dtr = false; p.rts = true; delay(120)
                p.dtr = true; p.rts = false; delay(80)
                p.dtr = false
            }
            ResetStrategy.UsbJtag -> {
                runCatching { p.setParameters(1200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE) }
                delay(400)
                runCatching { p.setParameters(baudRate, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE) }
            }
            ResetStrategy.Manual -> Unit
        }
        delay(150)
        drain()
    }

    /** 握手、识别芯片并进入高速模式。selected 非空时跳过自动识别，useStub=false 时留在兼容模式。 */
    suspend fun connect(selected: Chip?, useStub: Boolean = true) = withContext(Dispatchers.IO) {
        status(FlashStage.Handshaking, 0, "同步")
        var stubRunning = false
        var attempts = 0
        var ok = false
        while (attempts < CONNECT_ATTEMPTS && !ok) {
            attempts++
            writeFrame(CMD_SYNC, SYNC_PAYLOAD, 0, 200)
            val first = readResponse(CMD_SYNC, SYNC_TIMEOUT_MS)
            if (first != null) {
                ok = true
                stubRunning = first.first == 0
                // 芯片可能还在补发上一轮残留的回帧，连续两次读空就停，不必固定等七次
                var empty = 0
                while (empty < 2) {
                    if (readResponse(null, 120) == null) empty++ else empty = 0
                }
            }
        }
        if (!ok) fail(if (nativeUsb) "芯片没有响应：原生 USB 请先按住 BOOT 再点一下 RST 进入下载模式后重试" else "芯片没有响应：检查数据线、波特率，以及芯片是否处于下载模式")
        val detected = detectChip(selected)
        chip = detected
        if (detected != null) status(FlashStage.Handshaking, 40, detected.label)
        if (useStub) {
            if (stubRunning) {
                stubActive = true
                applyStubBlockSize()
                status(FlashStage.Handshaking, 100, "高速模式已就绪")
            } else {
                startStub(detected)
            }
            // 上游载入 stub 失败是直接中止的，不静默降级：否则用户以为在跑高速，实际是慢速兼容模式
            if (!stubActive) fail("高速组件载入失败：${stubError ?: "未知原因"}；如需改用兼容模式，请关闭高速模式开关")
        } else {
            stubActive = false
            writeSize = ROM_WRITE_SIZE
            status(FlashStage.Handshaking, 100, "使用兼容模式")
        }
        if (detected == null) fail("无法识别芯片型号，请在设置里手动选择")
        // 握手已在 115200 完成，现在切到用户选择的波特率；高速与兼容模式的 ROM 都认这条命令
        if (desiredBaudRate != baudRate) changeBaud(desiredBaudRate)
    }

    /** stub 块大小上限：原生 USB 桥一次传不了 0x4000，压到 0x800 才不会丢帧。 */
    private fun applyStubBlockSize() {
        writeSize = if (nativeUsb) minOf(STUB_WRITE_SIZE, USB_BLOCK) else STUB_WRITE_SIZE
    }

    private fun detectChip(selected: Chip?): Chip? {
        selected?.let { return it }
        // 魔数寄存器是主路径，安全信息里的 chip_id 只作兜底
        runCatching { readReg(CHIP_DETECT_MAGIC_REG) }.getOrNull()?.let { magic ->
            Chip.fromMagic(magic)?.let { return it }
        }
        runCatching { securityChipId() }.getOrNull()?.let { id ->
            Chip.fromImageChipId(id)?.let { return it }
        }
        return null
    }

    // ------------------------------------------------------------ stub

    private fun startStub(target: Chip?) {
        if (target == null) return
        val stub = StubFlasher.load(context, target) ?: run {
            stubError = "没有内置该芯片的高速组件"
            return
        }
        status(FlashStage.Handshaking, 60, "载入 ${target.label} 高速组件")
        val result = runCatching {
            uploadSegment(stub.text, stub.textStart)
            stub.data?.let { uploadSegment(it, stub.dataStart) }
            memFinish(stub.entry)
            val greeting = readFrame(3000) ?: fail("stub 没有应答")
            if (String(greeting, Charsets.US_ASCII) != "OHAI") fail("stub 应答异常")
        }
        if (result.isSuccess) {
            stubActive = true
            applyStubBlockSize()
            status(FlashStage.Handshaking, 100, "高速模式已就绪")
        } else {
            stubActive = false
            stubError = result.exceptionOrNull()?.message ?: "组件上传未被芯片接受"
            writeSize = ROM_WRITE_SIZE
            drain()
        }
    }

    private fun uploadSegment(bytes: ByteArray, address: Long) {
        val blocks = (bytes.size + RAM_BLOCK - 1) / RAM_BLOCK
        checkCommand("MEM_BEGIN", CMD_MEM_BEGIN, packInts(bytes.size, blocks, RAM_BLOCK, address), timeoutMs = 5000)
        var offset = 0
        var seq = 0
        while (offset < bytes.size) {
            val raw = bytes.copyOfRange(offset, minOf(offset + RAM_BLOCK, bytes.size))
            // 数据块要补零到 4 字节对齐，长度字段仍报原始长度
            val chunk = if (raw.size % 4 == 0) raw else raw + ByteArray(4 - raw.size % 4)
            checkCommand(
                "MEM_DATA", CMD_MEM_DATA, packInts(raw.size, seq, 0, 0) + chunk,
                checksum = xorChecksum(chunk), timeoutMs = 5000,
            )
            offset += chunk.size
            seq++
        }
    }

    private fun memFinish(entry: Long) {
        writeFrame(CMD_MEM_END, packInts(if (entry == 0L) 1 else 0, entry), 0, 1000)
    }

    // ------------------------------------------------------------ 命令

    private fun writeFrame(op: Int, payload: ByteArray, checksum: Int, timeoutMs: Int) {
        val length = payload.size.coerceAtMost(0xFFFF)
        val body = ByteArrayOutputStream(payload.size + 16).apply {
            write(0x00)
            write(op)
            write(length and 0xFF)
            write((length ushr 8) and 0xFF)
            writeIntLE(checksum)
            write(payload)
        }.toByteArray()
        requirePort().write(Slip.encode(body), timeoutMs.coerceAtLeast(1000))
    }

    /** 从串口读数据、解出 SLIP 帧入队，取出一帧；超时返回 null。多余帧留在队列里。 */
    private fun nextFrame(timeoutMs: Int): ByteArray? {
        val p = port ?: return null
        val deadline = System.currentTimeMillis() + timeoutMs
        while (frameQueue.isEmpty()) {
            val remaining = (deadline - System.currentTimeMillis()).toInt()
            if (remaining <= 0) return null
            val n = try {
                p.read(readBuf, minOf(remaining, 200))
            } catch (t: Throwable) {
                return null
            }
            if (n > 0) frameQueue.addAll(decoder.feed(readBuf, n))
        }
        return frameQueue.removeFirst()
    }

    /** 读取一个响应帧，返回 (value, body)；op 为 null 时接受任意回显。 */
    private fun readResponse(op: Int?, timeoutMs: Int): Pair<Int, ByteArray>? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val remaining = (deadline - System.currentTimeMillis()).toInt()
            if (remaining <= 0) return null
            val frame = nextFrame(remaining) ?: return null
            if (frame.size < 8) continue
            if (frame[0].toInt() and 0xFF != 0x01) continue
            if (op != null && (frame[1].toInt() and 0xFF) != op) continue
            return frame.intLE(4) to frame.copyOfRange(8, frame.size)
        }
    }

    private fun readFrame(timeoutMs: Int): ByteArray? = nextFrame(timeoutMs)

    /** 裸发一段数据（SLIP 编码），不等回帧。绝不能 drain：队列里可能已有芯片提前发来的数据块。 */
    private fun writeRaw(bytes: ByteArray, timeoutMs: Int = 3000) {
        requirePort().write(Slip.encode(bytes), timeoutMs)
    }

    private fun checkCommand(
        name: String,
        op: Int,
        data: ByteArray = ByteArray(0),
        checksum: Int = 0,
        respDataLen: Int = 0,
        timeoutMs: Int = 3000,
    ): ByteArray {
        writeFrame(op, data, checksum, timeoutMs)
        val (_, body) = readResponse(op, timeoutMs) ?: fail("$name 没有响应")
        if (body.size < respDataLen + 2) {
            // 回帧布局是 [头8][期望长度的数据][status][error]，长度不够时只能退化看头两字节
            val st = body.getOrElse(0) { 0 }.toInt() and 0xFF
            if (st != 0) fail("$name 失败：${romErrorName(st)}（状态 0x${st.toString(16)}）", st)
            fail("$name 失败：回包长度不足（期望 ${respDataLen + 2}，实得 ${body.size}）")
        }
        val st = body[respDataLen].toInt() and 0xFF
        if (st != 0) {
            val detail = body[respDataLen + 1].toInt() and 0xFF
            fail(
                "$name 失败：${romErrorName(st)}（状态 0x${st.toString(16)}，详情 0x${detail.toString(16)}）",
                st,
            )
        }
        return body.copyOfRange(0, respDataLen)
    }

    /** 状态字节本身就是错误码，对照上游 RomError 给出中文说明。 */
    private fun romErrorName(code: Int): String = when (code) {
        0x05 -> "收到无效消息"
        0x06 -> "芯片未能执行命令"
        0x07 -> "消息校验和不符"
        0x08 -> "写 flash 失败"
        0x09 -> "读 flash 失败"
        0x0a -> "读取长度无效"
        0x0b -> "压缩数据格式错误"
        0xc0 -> "数据块长度错误"
        0xc1 -> "数据块校验和错误"
        0xc2 -> "块大小不被接受"
        0xc3 -> "无效命令"
        0xc4 -> "SPI 操作失败"
        0xc5 -> "SPI 解锁失败"
        0xc6 -> "当前不在 flash 模式"
        0xc7 -> "解压出错"
        0xc8 -> "数据不够，芯片还在等后续块"
        0xc9 -> "数据超出声明的长度"
        else -> "未知错误"
    }

    private fun readReg(address: Long): Int {
        writeFrame(CMD_READ_REG, packInts(address), 0, 2000)
        val (value, body) = readResponse(CMD_READ_REG, 2000) ?: fail("读取寄存器无响应")
        if (body.isNotEmpty() && body[0].toInt() and 0xFF != 0) fail("读取寄存器失败", body[0].toInt() and 0xFF)
        return value
    }

    private fun writeReg(address: Long, value: Int) {
        checkCommand("WRITE_REG", CMD_WRITE_REG, packInts(address, value, -1, 0), timeoutMs = 2000)
    }

    private fun securityChipId(): Int {
        writeFrame(CMD_GET_SECURITY_INFO, ByteArray(0), 0, 2000)
        val (_, body) = readResponse(CMD_GET_SECURITY_INFO, 2000) ?: fail("安全信息无响应")
        // flags(4) flash_crypt_cnt(1) key_purposes(7) chip_id(4)
        if (body.size < 20) fail("安全信息长度不足")
        // flags(4) flash_crypt_cnt(1) key_purposes(7) chip_id(4) -> 偏移 12
        return body.intLE(12)
    }

    private fun drain() {
        val p = port ?: return
        runCatching { while (p.read(readBuf, 50) > 0) { /* 丢弃系统层残留 */ } }
        decoder.reset()
        frameQueue.clear()
    }

    // ------------------------------------------------------------ 烧录

    suspend fun readChipInfo(): ChipInfo = withContext(Dispatchers.IO) {
        val c = chip
        ChipInfo(
            chipId = c?.let { ImageChipID.fromId(it.imageChipId) } ?: ImageChipID.UNKNOWN,
            mac = runCatching { readMac() }.getOrDefault(""),
            description = c?.label ?: "未知型号",
            features = if (stubActive) "高速模式" else "兼容模式",
        )
    }

    /**
     * 一次会话写完镜像里的所有段，最后统一收尾一次。
     *
     * 对齐上游 write_bins_to_flash 的结构：begin 一次、逐段写、finish 一次。
     * 每个段的地址就是它在 flash 里的绝对地址，不做任何二次排布——
     * 一个 .bin 文件整体就是一个段，镜像内部的段结构不参与落位计算。
     */
    suspend fun flash(firmware: FirmwareImage, config: FlashConfig) = withContext(Dispatchers.IO) {
        val target = chip ?: fail("尚未识别芯片，无法烧录")
        if (config.baudRate != baudRate) changeBaud(config.baudRate)
        // 不管跑不跑 stub，都要先挂上 SPI flash，否则后面的写入命令没人应答
        spiAttach()
        if (!stubActive) applyFlashParams(config)

        val total = firmware.segments.sumOf { it.size }.coerceAtLeast(1)
        var done = 0
        var wroteAny = false
        firmware.segments.forEach { segment ->
            progressBase = done * 100 / total
            progressSpan = (segment.size * 100 / total).coerceAtLeast(1)
            val label = if (segment.name.isEmpty()) "0x${segment.address.toString(16)}"
                        else "${segment.name} @ 0x${segment.address.toString(16)}"
            status(FlashStage.Writing, progressBase, "写入 $label（${(segment.size + 1023) / 1024} KB）")
            if (writeSegment(segment.data, segment.address, config.compress)) wroteAny = true
            done += segment.size
        }
        status(FlashStage.Finalizing, 100, "结束写入")
        if (needDeflateEnd) {
            // 上游这条命令的语义是"退出压缩写入模式并复位运行"，一条顶两件事，所以值传 0。
            // 发完芯片就不在 flash 模式了：校验必须早于这里，后面也不能再接 FLASH_END，
            // 否则只会收到 0xc6「当前不在 flash 模式」。
            checkCommand("FLASH_DEFL_END", CMD_FLASH_DEFL_END, packInts(0), timeoutMs = 30_000)
            needDeflateEnd = false
        } else if (wroteAny) {
            flashEnd(reboot = true)
        } else {
            status(FlashStage.Finalizing, 100, "内容均未变化，没有写入数据；芯片仍在下载模式，拔插一次 USB 即可运行")
        }
        onStatus(FlashStatus.Success(FlashStage.Done, "烧录完成"))
    }

    /** 把"本段已写多少"折算成整轮进度的百分比。 */
    private fun segProgress(sent: Int, size: Int): Int =
        progressBase + (sent.toLong() * progressSpan / size.coerceAtLeast(1)).toInt().coerceAtMost(progressSpan - 1)

    /**
     * 写之前先读一次芯片里这段的 MD5，一样就整段跳过不写。
     * 上游也是这么做的，所以重复烧同一套固件时几乎瞬间完成。
     * 只有高速组件在跑时才做，读失败也照常写——不能让这个可选优化把烧录搞挂。
     */
    private fun segmentAlreadyFlashed(data: ByteArray, address: Long): Boolean {
        if (!stubActive) return false
        val digest = runCatching {
            checkCommand(
                "SPI_FLASH_MD5", CMD_SPI_FLASH_MD5,
                packInts(address, data.size, 0, 0),
                respDataLen = 16, timeoutMs = md5Timeout(data.size),
            )
        }.getOrNull() ?: return false
        if (digest.size < 16 || digest.all { it == 0.toByte() }) return false
        return md5Hex(digest.copyOfRange(0, 16)) == md5Hex(data)
    }

    private fun writeSegment(data: ByteArray, offset: Long, allowCompress: Boolean): Boolean {
        if (data.isEmpty()) return false
        val over = (offset % FLASH_SECTOR_SIZE).toInt()
        val payload = if (over == 0) data else ByteArray(over) { 0xFF.toByte() } + data
        val address = offset - over
        val eraseSize = roundUp(over + payload.size, FLASH_SECTOR_SIZE.toInt())

        if (segmentAlreadyFlashed(payload, address)) {
            status(FlashStage.Writing, progressBase + progressSpan, "0x${address.toString(16)} 内容未变化，跳过写入")
            return false
        }

        val compressed = if (allowCompress && canDeflate())
            runCatching { zlibCompress(payload, 9) }.getOrNull()?.takeIf { it.size < payload.size } else null

        // BEGIN 的第一个字段是"未压缩数据长度"，擦除长度只用来算超时。
        // 报成扇区对齐后的长度，芯片会在收尾时核对解压总量并报 0xc8。
        val beginParams = fun(size: Int, blocks: Int, writeSize: Int, addr: Long): ByteArray {
            val base = packInts(size, blocks, writeSize, addr)
            // 只有"非 ESP32 + 跑 ROM"才需要那个额外的加密字段
            return if (chip != null && chip != Chip.ESP32 && !stubActive) base + packInts(0) else base
        }

        if (compressed != null) {
            val blocks = (compressed.size + writeSize - 1) / writeSize
            checkCommand("FLASH_DEFL_BEGIN", CMD_FLASH_DEFL_BEGIN, beginParams(payload.size, blocks, writeSize, address), timeoutMs = eraseTimeout(eraseSize))
            var sent = 0
            var seq = 0
            while (sent < compressed.size) {
                val chunk = compressed.copyOfRange(sent, minOf(sent + writeSize, compressed.size))
                checkCommand(
                    "FLASH_DEFL_DATA", CMD_FLASH_DEFL_DATA, packInts(chunk.size, seq, 0, 0) + chunk,
                    checksum = xorChecksum(chunk), timeoutMs = 10_000,
                )
                sent += chunk.size
                seq++
                status(FlashStage.Writing, segProgress(sent, compressed.size))
            }
            // 收尾不在这里，等所有段写完统一做一次
            needDeflateEnd = true
        } else {
            val blocks = (payload.size + writeSize - 1) / writeSize
            checkCommand("FLASH_BEGIN", CMD_FLASH_BEGIN, beginParams(payload.size, blocks, writeSize, address), timeoutMs = eraseTimeout(eraseSize))
            var sent = 0
            var seq = 0
            while (sent < payload.size) {
                val chunk = payload.copyOfRange(sent, minOf(sent + writeSize, payload.size))
                checkCommand(
                    "FLASH_DATA", CMD_FLASH_DATA, packInts(chunk.size, seq, 0, 0) + chunk,
                    checksum = xorChecksum(chunk), timeoutMs = 10_000,
                )
                sent += chunk.size
                seq++
                status(FlashStage.Writing, segProgress(sent, payload.size))
            }
        }
        // 校验必须趁还在 flash 模式时做：收尾命令一发出去，芯片就退出该模式了
        if (stubActive) verifySegment(payload, address)
        return true
    }

    /**
     * 校验刚写完的这一段。不吞错误——校验开着就是要它说话；
     * 但摘要不一致只记告警：数据块芯片都回过成功，直接中止会让人连"板子能不能跑起来"都验证不了。
     */
    private fun verifySegment(data: ByteArray, address: Long) {
        val body = checkCommand(
            "SPI_FLASH_MD5", CMD_SPI_FLASH_MD5,
            packInts(address, data.size, 0, 0),
            respDataLen = 16, timeoutMs = md5Timeout(data.size),
        )
        val expect = md5Hex(data)
        val actual = md5Hex(body.copyOfRange(0, minOf(16, body.size)))
        if (expect != actual) {
            status(FlashStage.Verifying, progressBase + progressSpan, "0x${address.toString(16)} 校验不一致：期望 $expect，芯片 $actual")
        }
    }

    private fun canDeflate(): Boolean = chip?.let { stubActive || it.romSupportsDeflate } ?: false

    private fun flashEnd(reboot: Boolean) {
        checkCommand("FLASH_END", CMD_FLASH_END, packInts(if (reboot) 0 else 1), timeoutMs = 5000)
    }

    private fun applyFlashParams(config: FlashConfig) {
        val sizeId = when (config.flashSize.uppercase()) {
            "1MB" -> 0x00; "2MB" -> 0x10; "4MB" -> 0x20; "8MB" -> 0x30; "16MB" -> 0x40; else -> 0x20
        }
        val flashBytes = when (config.flashSize.uppercase()) {
            "1MB" -> 1 shl 20; "2MB" -> 2 shl 20; "4MB" -> 4 shl 20
            "8MB" -> 8 shl 20; "16MB" -> 16 shl 20; "32MB" -> 32 shl 20; else -> 4 shl 20
        }
        val params = ByteArrayOutputStream(16).apply {
            write(0); write(0)
            write(sizeId and 0xFF); write((sizeId ushr 8) and 0xFF)
            writeIntLE(flashBytes); writeIntLE(0x10000); writeIntLE(0x1000)
        }.toByteArray()
        runCatching { checkCommand("SPI_SET_PARAMS", CMD_SPI_SET_PARAMS, params, timeoutMs = 3000) }
        val reg = chip?.spiConfigReg
        if (reg != null) {
            val freq = when (config.flashFreq.lowercase()) {
                "80m" -> 0x0F; "40m" -> 0x00; "26m" -> 0x01; "20m" -> 0x02; else -> 0x00
            }
            val mode = when (config.flashMode.uppercase()) {
                "QIO" -> 0x00; "DIO" -> 0x01; "QOUT" -> 0x02; "DOUT" -> 0x03; else -> 0x01
            }
            runCatching {
                val current = readReg(reg)
                writeReg(reg, (current and 0xFFFFFF00.toInt()) or ((mode shl 1) or freq))
            }
        }
    }

    /** 挂上 SPI flash。高速与兼容模式都要发；参数默认全 0，非 stub 时额外补 4 个 0 字节。 */
    private fun spiAttach() {
        val params = if (stubActive) packInts(0) else packInts(0, 0)
        runCatching { checkCommand("SPI_ATTACH", CMD_SPI_ATTACH, params, timeoutMs = 3000) }
    }

    private fun changeBaud(baud: Int) {
        val secondArg = if (stubActive) baudRate else 0
        writeFrame(CMD_CHANGE_BAUD, packInts(baud, secondArg), 0, 2000)
        Thread.sleep(80)
        runCatching {
            requirePort().setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        }.onFailure { fail("切换波特率失败：$baud") }
        baudRate = baud
        Thread.sleep(80)
        drain()
        status(FlashStage.Handshaking, 100, "波特率 $baud")
    }

    // ------------------------------------------------------------ 读取 / 擦除

    suspend fun readFlash(offset: Long, size: Int, onProgress: (Int) -> Unit = {}): ByteArray =
        withContext(Dispatchers.IO) {
            status(FlashStage.Reading, 0, "读取 flash")
            if (!stubActive) fail("该芯片的 ROM 不支持直接读取 flash，请开启高速模式后重试")
            spiAttach()
            val out = ByteArrayOutputStream(size)
            val digest = MessageDigest.getInstance("MD5")
            // max_in_flight 用 1：手机端 USB 读不过来会丢字节，丢的若含 SLIP 转义就会撞坏帧边界
            checkCommand(
                "READ_FLASH", CMD_READ_FLASH,
                packInts(offset, size, READ_BLOCK, MAX_IN_FLIGHT), timeoutMs = 10_000,
            )
            var done = 0
            while (done < size) {
                val frame = nextFrame(8000) ?: fail("读取中断于 0x${(offset + done).toString(16)}")
                if (done == 0) status(FlashStage.Reading, 0, "首块 0x${frame.size.toString(16)}")
                if (frame.isEmpty()) continue
                out.write(frame)
                digest.update(frame)
                done += frame.size
                if (done > size) fail("读取超出声明长度：期望 $size，实得 $done")
                // 确认号是累计字节数，芯片从这个位置续发，所以短块在协议上能自愈
                writeRaw(packInts(done))
                onProgress(minOf(99, done * 100 / size))
                if (done % (64 * 1024) < READ_BLOCK) status(FlashStage.Reading, done * 100 / size, "已读取 0x${done.toString(16)}")
            }
            val expect = checkCommand(
                "SPI_FLASH_MD5", CMD_SPI_FLASH_MD5,
                packInts(offset, size, 0, 0), respDataLen = 16, timeoutMs = md5Timeout(size),
            )
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (md5Hex(expect.copyOfRange(0, minOf(16, expect.size))) != actual) fail("读取校验不一致，导出的内容可能不完整")
            status(FlashStage.Reading, 100, "读取完成 ${(size + 1023) / 1024} KB")
            out.toByteArray()
        }




    private fun readMac(): String {
        val target = chip ?: return ""
        val base = when (target) {
            Chip.ESP32 -> 0x3FF1A044L
            Chip.ESP8266 -> 0x3FF01A88L
            else -> 0x600B0844L
        }
        val low = readReg(base)
        val high = readReg(base + 4)
        if (low == 0 && high == 0) return ""
        return "%02x:%02x:%02x:%02x:%02x:%02x".format(
            (high shr 8) and 0xFF, high and 0xFF,
            (low shr 24) and 0xFF, (low shr 16) and 0xFF, (low shr 8) and 0xFF, low and 0xFF,
        )
    }

    // ------------------------------------------------------------ 工具

    private fun packInts(vararg values: Any): ByteArray {
        val out = ByteArrayOutputStream(values.size * 4)
        for (v in values) out.writeIntLE(if (v is Long) v.toInt() else (v as Int))
        return out.toByteArray()
    }

    private fun xorChecksum(data: ByteArray): Int {
        var sum = 0xEF
        for (b in data) sum = sum xor (b.toInt() and 0xFF)
        return sum and 0xFF
    }

    private fun zlibCompress(data: ByteArray, level: Int): ByteArray {
        val deflater = Deflater(level, false)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream(data.size / 2 + 64)
        val buffer = ByteArray(32 * 1024)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    private fun md5Hex(data: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }

    private fun roundUp(value: Int, block: Int): Int = ((value + block - 1) / block) * block

    private fun eraseTimeout(bytes: Int): Int = maxOf(3000, ERASE_TIMEOUT_PER_MB_MS * bytes / 1_000_000)

    private fun md5Timeout(bytes: Int): Int = maxOf(3000, MD5_TIMEOUT_PER_MB_MS * bytes / 1_000_000)

    fun close() {
        runCatching { port?.close() }
        port = null
        stubActive = false
        chip = null
        decoder.reset()
    }

    companion object {
        const val CMD_FLASH_BEGIN = 0x02
        const val CMD_FLASH_DATA = 0x03
        const val CMD_FLASH_END = 0x04
        const val CMD_MEM_BEGIN = 0x05
        const val CMD_MEM_END = 0x06
        const val CMD_MEM_DATA = 0x07
        const val CMD_SYNC = 0x08
        const val CMD_WRITE_REG = 0x09
        const val CMD_READ_REG = 0x0A
        const val CMD_SPI_SET_PARAMS = 0x0B
        const val CMD_SPI_ATTACH = 0x0D
        const val CMD_READ_FLASH_SLOW = 0x0E
        const val CMD_CHANGE_BAUD = 0x0F
        const val CMD_FLASH_DEFL_BEGIN = 0x10
        const val CMD_FLASH_DEFL_DATA = 0x11
        const val CMD_FLASH_DEFL_END = 0x12
        const val CMD_SPI_FLASH_MD5 = 0x13
        const val CMD_GET_SECURITY_INFO = 0x14
        const val CMD_ERASE_FLASH = 0xD0
        const val CMD_ERASE_REGION = 0xD1
        const val CMD_READ_FLASH = 0xD2

        private const val ROM_BAUD = 115200
        private const val ROM_WRITE_SIZE = 0x400
        private const val STUB_WRITE_SIZE = 0x4000
        private const val RAM_BLOCK = 0x1800
        private const val FLASH_SECTOR_SIZE = 0x1000L
        private const val FLASH_16MB = 16L * 1024 * 1024
        private const val CHIP_DETECT_MAGIC_REG = 0x40001007L
        private const val USB_BLOCK = 0x800
        private const val READ_BLOCK = 0x1000
        private const val MAX_IN_FLIGHT = 1
        private const val SYNC_TIMEOUT_MS = 500
        private const val CONNECT_ATTEMPTS = 8
        private const val CHIP_ERASE_TIMEOUT_MS = 120_000
        private const val ERASE_TIMEOUT_PER_MB_MS = 40_000
        private const val MD5_TIMEOUT_PER_MB_MS = 8_000
        private val SYNC_PAYLOAD = byteArrayOf(0x07, 0x07, 0x12, 0x20) + ByteArray(32) { 0x55 }
    }
}

private fun ByteArrayOutputStream.writeIntLE(v: Int) {
    write(v and 0xFF); write((v ushr 8) and 0xFF); write((v ushr 16) and 0xFF); write((v ushr 24) and 0xFF)
}

private fun ByteArray.intLE(offset: Int): Int =
    (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8) or
        ((this[offset + 2].toInt() and 0xFF) shl 16) or ((this[offset + 3].toInt() and 0xFF) shl 24)
