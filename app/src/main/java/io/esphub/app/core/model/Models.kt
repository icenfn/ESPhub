package io.esphub.app.core.model

/** ESP chip family as reported by the ROM bootloader (ESP_IMAGE_CHIP_ID). */
enum class ImageChipID(val id: Int, val label: String) {
    ESP32(0x0000, "ESP32"),
    ESP32S2(0x0002, "ESP32-S2"),
    ESP32S3(0x0009, "ESP32-S3"),
    ESP32C3(0x0005, "ESP32-C3"),
    ESP32C2(0x000C, "ESP32-C2"),
    ESP32C6(0x000D, "ESP32-C6"),
    ESP32H2(0x0010, "ESP32-H2"),
    ESP32C5(0x0017, "ESP32-C5"),
    ESP32C61(0x0014, "ESP32-C61"),
    ESP32P4(0x0012, "ESP32-P4"),
    ESP32H21(0x0019, "ESP32-H21"),
    ESP32H4(0x001C, "ESP32-H4"),
    ESP32E22(0x001F, "ESP32-E22"),
    ESP32S31(0x0020, "ESP32-S31"),
    ESP8266(-1, "ESP8266"),
    UNKNOWN(-1, "Unknown");

    companion object {
        fun fromId(id: Int): ImageChipID = entries.firstOrNull { it.id == id } ?: UNKNOWN
    }
}

data class ChipInfo(
    val chipId: ImageChipID = ImageChipID.UNKNOWN,
    val mac: String = "",
    val description: String = "",
    val features: String = "",
)

enum class FirmwareType { BootableImage, RawData }

enum class FlashStage { Idle, Preparing, Connecting, Handshaking, Erasing, Writing, Reading, Verifying, Finalizing, Done, Failed }

data class ImageSegment(val address: Long, val data: ByteArray, val name: String = "") {
    val size: Int get() = data.size
    override fun equals(other: Any?): Boolean =
        other is ImageSegment && address == other.address && data.contentEquals(other.data)
    override fun hashCode(): Int = 31 * address.hashCode() + data.contentHashCode()
}

data class FirmwareImage(
    val segments: List<ImageSegment>,
    val chipId: ImageChipID,
    val flashMode: Int,
    val flashSize: Int,
    val flashFreq: Int,
    val entryPoint: Long,
    val projectName: String? = null,
    val appVersion: String? = null,
    val idfVersion: String? = null,
    val compileTime: String? = null,
) {
    val totalSize: Int get() = segments.sumOf { it.size }
}

data class FirmwareFile(
    val name: String,
    val path: String,
    val size: Long,
    val address: Long = 0L,
    val type: FirmwareType = FirmwareType.BootableImage,
    val detectedKind: FirmwareKind = FirmwareKind.Unknown,
    val meta: FirmwareMeta? = null,
)

/** 从镜像头与 esp_app_desc_t 读出的元信息，用于固件列表副标题。 */
data class FirmwareMeta(
    val kind: FirmwareKind = FirmwareKind.Unknown,
    val idfVersion: String? = null,
    val appVersion: String? = null,
    val buildTime: String? = null,
    val target: String? = null,
)

enum class FirmwareKind { App, Bootloader, PartitionTable, OtaData, Factory, RawData, Unknown }

data class FlashConfig(
    val baudRate: Int = 460800,
    val flashMode: String = "DIO",
    val flashFreq: String = "40m",
    val flashSize: String = "4MB",
    val eraseAll: Boolean = false,
    val compress: Boolean = true,
    val useStub: Boolean = true,
    val chipLabel: String = "auto",
    val resetStrategy: ResetStrategy = ResetStrategy.Classic,
)

enum class ResetStrategy(val label: String) {
    Classic("Classic"),
    UsbJtag("USB/JTAG"),
    Manual("No (Manual)"),
}

enum class JtagStatus { Disabled, Enabled, Unknown }

sealed interface FlashStatus {
    data object Idle : FlashStatus
    data class Stage(val stage: FlashStage, val percent: Int = 0, val message: String = "") : FlashStatus
    data class Success(val stage: FlashStage, val message: String = "") : FlashStatus
    data class Error(val stage: FlashStage, val message: String, val code: Int = -1) : FlashStatus
}

sealed interface MonitorConnectionState {
    data object Idle : MonitorConnectionState
    data class Connecting(val name: String) : MonitorConnectionState
    data class Connected(val name: String, val baudRate: Int) : MonitorConnectionState
    data object Disconnected : MonitorConnectionState
    data class Error(val message: String) : MonitorConnectionState
}

class PortOccupiedException(message: String) : Exception(message)

class FlashException(message: String, val code: Int = -1, cause: Throwable? = null) : Exception(message, cause)

class InvalidFirmwareException(message: String) : Exception(message)
