package io.esphub.app.ui.monitor

/** Shared by rendering, searching and export so HEX searches match what is on screen. */
fun monitorBody(line: LineEntry, hex: Boolean): String =
    if (hex) line.bytes.joinToString(" ") { "%02X".format(it.toInt() and 0xff) } else line.text

fun parseMonitorHex(text: String): ByteArray {
    val separated = Regex("[\\s,]").containsMatchIn(text.trim())
    val clean = if (separated) {
        val tokens = text.trim().split(Regex("[\\s,]+")).filter(String::isNotEmpty)
        require(tokens.isNotEmpty() && tokens.all { it.removePrefix("0x").removePrefix("0X").matches(Regex("[0-9a-fA-F]{2}")) }) {
            "HEX 必须按完整字节输入，例如 01 A0 FF；不会发送无效数据"
        }
        tokens.joinToString("") { it.removePrefix("0x").removePrefix("0X") }
    } else text.trim().removePrefix("0x").removePrefix("0X")
    require(clean.isNotEmpty() && clean.length % 2 == 0 && clean.all { it.digitToIntOrNull(16) != null }) {
        "HEX 必须是完整字节，例如 01 A0 FF；不会发送无效数据"
    }
    return clean.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

enum class MonitorEnding(val label: String, val suffix: String) {
    NONE("无换行", ""), LF("LF", "\n"), CR("CR", "\r"), CRLF("CRLF", "\r\n")
}

data class LogQuery(val text: String, val caseSensitive: Boolean = false, val regex: Boolean = false) {
    val expression: Regex? = if (text.isEmpty()) null else runCatching {
        Regex(if (regex) text else Regex.escape(text), if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE))
    }.getOrNull()
    val invalid: Boolean get() = text.isNotEmpty() && expression == null
    fun matches(body: String): Boolean = text.isEmpty() || expression?.containsMatchIn(body) == true
}
