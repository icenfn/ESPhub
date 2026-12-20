package io.esphub.app.core.esp

/**
 * 支持的芯片型号。
 *
 * @param stubAsset assets/stubs 下的 JSON 名（不含扩展名）
 * @param imageChipId 镜像头与 get-security-info 返回的芯片 ID
 * @param magicValues 旧 ROM 的芯片识别寄存器值，一个型号可能对应多个值
 */
enum class Chip(
    val label: String,
    val stubAsset: String,
    val imageChipId: Int,
    val magicValues: IntArray = IntArray(0),
    val spiConfigReg: Long? = null,
) {
    ESP32("ESP32", "esp32", 0, intArrayOf(0x00F01D83), 0x3FF00054L),
    ESP32S2("ESP32-S2", "esp32s2", 2, intArrayOf(0x000007C6), 0x3F402018L),
    ESP32S3("ESP32-S3", "esp32s3", 9, intArrayOf(0x9), 0x60002018L),
    ESP32C2("ESP32-C2", "esp32c2", 12, intArrayOf(0x6F51306F, 0x7C41A06F), 0x60002018L),
    ESP32C3("ESP32-C3", "esp32c3", 5, intArrayOf(0x6921506F, 0x1B31506F, 0x4881606F, 0x4361606F), 0x60002018L),
    ESP32C5("ESP32-C5", "esp32c5", 23, IntArray(0), 0x60002018L),
    ESP32C6("ESP32-C6", "esp32c6", 13, intArrayOf(0x2CE0806F), 0x60002018L),
    ESP32C61("ESP32-C61", "esp32c61", 20, IntArray(0), 0x60002018L),
    ESP32H2("ESP32-H2", "esp32h2", 16, intArrayOf(0xD7B73E80.toInt()), 0x60002018L),
    ESP32P4("ESP32-P4", "esp32p4", 18, intArrayOf(0x0ADDBAD0), 0x60002018L),
    ESP32H21("ESP32-H21", "", 25, IntArray(0)),
    ESP32H4("ESP32-H4", "", 28, IntArray(0)),
    ESP32S31("ESP32-S31", "", 32, IntArray(0)),
    ESP8266("ESP8266", "esp8266", -1, intArrayOf(0xFFF0C101.toInt()), 0x60000194L),
    ;

    /** ESP8266 的 ROM 不提供压缩写入命令，只能由 stub 承担。 */
    val romSupportsDeflate: Boolean get() = this != ESP8266

    companion object {
        fun fromImageChipId(id: Int): Chip? = entries.firstOrNull { it.imageChipId == id }
        fun fromMagic(value: Int): Chip? = entries.firstOrNull { it.magicValues.contains(value) }
    }
}
