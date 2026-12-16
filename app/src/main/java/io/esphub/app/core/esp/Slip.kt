package io.esphub.app.core.esp

import java.io.ByteArrayOutputStream

/** SLIP framing used by the Espressif ROM bootloader. */
object Slip {
    const val END = 0xC0
    const val ESC = 0xDB
    const val ESC_END = 0xDC
    const val ESC_ESC = 0xDD

    fun encode(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 8)
        out.write(END)
        for (b in payload) {
            val v = b.toInt() and 0xFF
            when (v) {
                END -> { out.write(ESC); out.write(ESC_END) }
                ESC -> { out.write(ESC); out.write(ESC_ESC) }
                else -> out.write(v)
            }
        }
        out.write(END)
        return out.toByteArray()
    }

    /** Incremental decoder: feed raw bytes, get back complete frames. */
    class Decoder {
        private val buffer = ByteArrayOutputStream()
        private var inFrame = false

        fun feed(data: ByteArray, length: Int): List<ByteArray> {
            val frames = ArrayList<ByteArray>()
            for (i in 0 until length) {
                val v = data[i].toInt() and 0xFF
                when (v) {
                    END -> {
                        if (inFrame && buffer.size() > 0) frames.add(buffer.toByteArray())
                        buffer.reset()
                        inFrame = true
                    }
                    ESC -> {
                        // handled by the next byte
                        pendingEscape = true
                    }
                    else -> {
                        if (pendingEscape) {
                            pendingEscape = false
                            when (v) {
                                ESC_END -> buffer.write(END)
                                ESC_ESC -> buffer.write(ESC)
                                else -> buffer.write(v)
                            }
                        } else {
                            buffer.write(v)
                        }
                    }
                }
            }
            return frames
        }

        private var pendingEscape = false

        fun reset() {
            buffer.reset()
            inFrame = false
            pendingEscape = false
        }
    }
}
