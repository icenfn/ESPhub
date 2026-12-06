package io.esphub.app.core.esp

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 片上烧录辅助程序（stub）：一段先载入 RAM 再运行的小程序，
 * 用于提高写入块大小、支持压缩传输与更快的 flash 读取。
 *
 * 资源格式为 JSON，字段：entry / text / text_start / data / data_start / bss_start，
 * 其中 text、data 为 base64。
 */
class StubFlasher private constructor(
    val entry: Long,
    val text: ByteArray,
    val textStart: Long,
    val data: ByteArray?,
    val dataStart: Long,
    val bssStart: Long,
) {
    companion object {
        private val cache = ConcurrentHashMap<String, StubFlasher?>()

        /** 读取 assets/stubs/<chip>.json；缺失或解析失败时返回 null（回退到 ROM 协议）。 */
        fun load(context: Context, chip: Chip): StubFlasher? = cache.getOrPut(chip.stubAsset) {
            runCatching {
                val json = JSONObject(
                    context.assets.open("stubs/${chip.stubAsset}.json").use {
                        it.readBytes().toString(Charsets.UTF_8)
                    },
                )
                StubFlasher(
                    entry = json.getLong("entry").toULong().toLong(),
                    text = Base64.decode(json.getString("text"), Base64.DEFAULT),
                    textStart = json.getLong("text_start").toULong().toLong(),
                    data = if (json.has("data")) Base64.decode(json.getString("data"), Base64.DEFAULT) else null,
                    dataStart = if (json.has("data_start")) json.getLong("data_start").toULong().toLong() else 0L,
                    bssStart = if (json.has("bss_start")) json.getLong("bss_start").toULong().toLong() else 0L,
                )
            }.getOrNull()
        }
    }
}
