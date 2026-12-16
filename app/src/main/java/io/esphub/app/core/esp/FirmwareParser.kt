package io.esphub.app.core.esp

import io.esphub.app.core.model.FirmwareImage
import io.esphub.app.core.model.FirmwareKind
import io.esphub.app.core.model.ImageChipID
import io.esphub.app.core.model.ImageSegment
import io.esphub.app.core.model.InvalidFirmwareException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Parser for the Espressif "firmware image" container (esp_image_format.h).
 *
 * Layout: 8-byte main header, 16-byte extended header, N segments of
 * (4-byte load address, 4-byte length, payload) and a trailing checksum byte.
 *
 * 扩展头字段序为 wp_pin / 驱动强度 x3 / chip_id(u16) / min_rev / min_rev_full / max_rev_full，
 * 所以 chip_id 落在整个文件的第 12、13 字节，不是段表之后。
 */
object FirmwareParser {

    private const val IMAGE_MAGIC = 0xE9
    private const val EXT_HEADER_LEN = 16
    private const val CHIP_ID_OFFSET = 12
    private const val APP_DESC_MAGIC = 0xABCD5432L
    private const val APP_DESC_OFFSET = 0x20
    private const val APP_DESC_MIN = APP_DESC_OFFSET + 256
    private const val PARTITION_MAGIC_LOW = 0xAA
    private const val PARTITION_MAGIC_HIGH = 0x50
    private const val PARTITION_TABLE_OFFSET = 0x8000
    private const val APP_IMAGE_OFFSET = 0x10000
    private const val OTA_MAGIC = 0xFE

    private val MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
    )

    fun parse(data: ByteArray, chipHint: ImageChipID = ImageChipID.UNKNOWN): FirmwareImage {
        if (data.size < 8 + EXT_HEADER_LEN) throw InvalidFirmwareException("File too small to be a firmware image")
        val magic = data[0].toInt() and 0xFF
        if (magic != IMAGE_MAGIC) {
            throw InvalidFirmwareException("Invalid magic 0x${magic.toString(16)} (expected 0xE9)")
        }
        val segmentCount = data[1].toInt() and 0xFF
        if (segmentCount == 0 || segmentCount > 16) {
            throw InvalidFirmwareException("Invalid segment count $segmentCount")
        }
        val spiMode = data[2].toInt() and 0xFF
        val spiSpeedSize = data[3].toInt() and 0xFF
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val entryPoint = buf.getInt(4).toLong() and 0xFFFFFFFFL

        val chipId = ImageChipID.fromId(chipIdOf(data) ?: -1).let {
            if (it == ImageChipID.UNKNOWN) chipHint else it
        }

        val segments = ArrayList<ImageSegment>(segmentCount)
        var offset = 8 + EXT_HEADER_LEN
        for (i in 0 until segmentCount) {
            if (offset + 8 > data.size) throw InvalidFirmwareException("Truncated segment header at $offset")
            val loadAddr = buf.getInt(offset).toLong() and 0xFFFFFFFFL
            val length = buf.getInt(offset + 4)
            offset += 8
            if (length < 0 || offset + length > data.size) {
                throw InvalidFirmwareException("Segment $i length $length exceeds file size")
            }
            segments.add(ImageSegment(loadAddr, data.copyOfRange(offset, offset + length)))
            offset += length
        }

        val desc = parseAppDescriptor(data)
        return FirmwareImage(
            segments = segments,
            chipId = chipId,
            flashMode = spiMode,
            flashSize = spiSpeedSize and 0x0F,
            flashFreq = (spiSpeedSize ushr 4) and 0x0F,
            entryPoint = entryPoint,
            projectName = desc?.second,
            appVersion = desc?.first,
            idfVersion = desc?.third,
            compileTime = desc?.fourth,
        )
    }

    /** 扩展头里的 chip_id，uint16 小端，位于文件偏移 12。 */
    fun chipIdOf(data: ByteArray): Int? {
        if (data.size < CHIP_ID_OFFSET + 2) return null
        if ((data[0].toInt() and 0xFF) != IMAGE_MAGIC) return null
        return (data[CHIP_ID_OFFSET].toInt() and 0xFF) or ((data[CHIP_ID_OFFSET + 1].toInt() and 0xFF) shl 8)
    }

    /** esp_app_desc_t sits at flash offset 0x20 of an application image. */
    fun parseAppDescriptor(data: ByteArray, base: Int = 0): Quadruple<String, String, String, String>? {
        val magicAt = base + APP_DESC_OFFSET
        if (data.size < magicAt + 256) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if ((buf.getInt(magicAt).toLong() and 0xFFFFFFFFL) != APP_DESC_MAGIC) return null
        val version = readCString(data, magicAt + 16, 32)
        val project = readCString(data, magicAt + 48, 32)
        val time = readCString(data, magicAt + 80, 16)
        val date = readCString(data, magicAt + 96, 16)
        val idf = readCString(data, magicAt + 112, 32)
        return Quadruple(version, project, idf, formatBuildStamp(date, time))
    }

    private fun readCString(data: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = minOf(offset + maxLen, data.size)
        while (end < limit && data[end] != 0.toByte()) end++
        return String(data, offset, end - offset, Charsets.UTF_8)
    }

    /**
     * 编译器宏 __DATE__ 是 "May  1 2024" 这种格式，列表里要的是 yyyy-MM-dd HH:mm:ss，
     * 已经带 ISO 日期的固件直接沿用。
     */
    private fun formatBuildStamp(date: String, time: String): String {
        val raw = date.trim()
        val parts = raw.split(Regex("\\s+"))
        var iso: String? = null
        if (parts.size == 3) {
            val month = MONTHS[parts[0].take(3).lowercase()]
            val day = parts[1].toIntOrNull()
            val year = parts[2].toIntOrNull()
            if (month != null && day != null && year != null) iso = "%04d-%02d-%02d".format(year, month, day)
        }
        if (iso == null && Regex("""\d{4}-\d{2}-\d{2}""").matches(raw)) iso = raw
        val stamp = iso ?: raw
        val tp = time.trim().split(":")
        val ts = if (tp.size == 3 && tp.all { it.toIntOrNull() != null }) {
            "%02d:%02d:%02d".format(tp[0].toInt(), tp[1].toInt(), tp[2].toInt())
        } else {
            time.trim()
        }
        return if (ts.isEmpty()) stamp else "$stamp $ts"
    }

    private fun isPartitionEntry(data: ByteArray, offset: Int): Boolean =
        data.size > offset + 1 &&
            (data[offset].toInt() and 0xFF) == PARTITION_MAGIC_LOW &&
            (data[offset + 1].toInt() and 0xFF) == PARTITION_MAGIC_HIGH

    /** 分区表：首条表项带 0xAA50，且类型字节在 app/data/factory 范围内。 */
    private fun isPartitionTable(data: ByteArray): Boolean {
        if (!isPartitionEntry(data, 0) || data.size < 16) return false
        val type = data[8].toInt() and 0xFF
        return type <= 3
    }

    /** otadata：单个 32 字节结构（或整扇区填充），magic 为 0xFE。 */
    private fun isOtaData(data: ByteArray): Boolean {
        if (data.size < 32 || data.size > 0x1000 || data.size % 32 != 0) return false
        val magic = (data[0].toInt() and 0xFF) or
            ((data[1].toInt() and 0xFF) shl 8) or
            ((data[2].toInt() and 0xFF) shl 16) or
            ((data[3].toInt() and 0xFF) shl 24)
        return magic == OTA_MAGIC
    }

    /** Guess what a firmware file is from its size and content. */
    fun detectKind(data: ByteArray): FirmwareKind {
        if (data.isEmpty()) return FirmwareKind.Unknown
        // 合并镜像里第一段是二级引导，分区表固定在 0x8000，应用镜像在 0x10000
        if (data.size > PARTITION_TABLE_OFFSET + 2 && isPartitionEntry(data, PARTITION_TABLE_OFFSET)) {
            return FirmwareKind.Factory
        }
        if (isPartitionTable(data)) return FirmwareKind.PartitionTable
        if (isOtaData(data)) return FirmwareKind.OtaData
        if ((data[0].toInt() and 0xFF) != IMAGE_MAGIC) return FirmwareKind.RawData
        return if (parseAppDescriptor(data) != null) FirmwareKind.App else FirmwareKind.Bootloader
    }

    data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    /** 只读头部，给出列表要显示的元信息；不要求整个文件合法。 */
    fun probe(data: ByteArray): io.esphub.app.core.model.FirmwareMeta {
        val kind = detectKind(data)
        // 合并镜像的应用段在 0x10000，那里的描述符才是真正跑起来的那份固件
        val descriptorBase = if (kind == FirmwareKind.Factory && data.size > APP_IMAGE_OFFSET + 0x20) APP_IMAGE_OFFSET else 0
        val appDesc = runCatching { parseAppDescriptor(data, descriptorBase) }.getOrNull()
            ?: runCatching { parseAppDescriptor(data, 0) }.getOrNull()
        val chip = chipIdOf(data)?.let { ImageChipID.fromId(it) }?.takeIf { it != ImageChipID.UNKNOWN }
        return io.esphub.app.core.model.FirmwareMeta(
            kind = kind,
            idfVersion = appDesc?.third?.takeIf { it.isNotBlank() },
            appVersion = appDesc?.first?.takeIf { it.isNotBlank() },
            buildTime = appDesc?.fourth?.takeIf { it.isNotBlank() && it != " " },
            target = chip?.label,
        )
    }
}
