package io.esphub.app.core.esp

import io.esphub.app.core.model.FirmwareImage
import io.esphub.app.core.model.ImageSegment
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Re-serialises a [FirmwareImage] into the on-flash byte layout.
 *
 * The ROM `FLASH_DATA` command writes raw contiguous bytes, so each parsed segment is written back
 * exactly as it was read; this class exists so the segment list can also be produced from the
 * partition-table workshop and from a dump.
 */
object EspImageWriter {

    fun toFlashBytes(image: FirmwareImage): List<Pair<Long, ByteArray>> =
        image.segments.map { it.address to it.data }

    fun build(segments: List<ImageSegment>, entryPoint: Long, chipId: Int, flashMode: Int, flashConfig: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0xE9)
        out.write(segments.size)
        out.write(flashMode)
        out.write(flashConfig)
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(entryPoint.toInt()).array())
        // extended header
        out.write(ByteArray(1)) // wp_pin
        out.write(ByteArray(3)) // drive settings
        out.write(ByteArray(2)) // chip id
        out.write(ByteArray(1)) // min chip rev
        out.write(ByteArray(1)) // min chip rev full
        out.write(ByteArray(4)) // reserved
        out.write(ByteArray(4)) // hash appended flag
        var checksum = 0xEF
        segments.forEach { seg ->
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(seg.address.toInt()).array())
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(seg.data.size).array())
            out.write(seg.data)
            seg.data.forEach { checksum = (checksum xor (it.toInt() and 0xFF)) }
        }
        out.write(checksum and 0xFF)
        return out.toByteArray()
    }
}
