package io.esphub.app.core.diagnostics

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** 应用侧严重程度分类；异常对象本身不提供 ERROR/FATAL 级别。 */
enum class Level(val value: String, val fileTag: String) {
    Error("ERROR", "error"),
    Fatal("FATAL", "fatal"),
}

data class ErrorEntry(
    val name: String,
    val millis: Long,
    val level: String,
    val scene: String,
    val message: String,
)

/**
 * 本地错误日志：闪退与操作失败都落到应用私有目录，供"错误日志"页查看与复制。
 * 所有磁盘操作都包住异常——记录错误这件事本身不能成为新的崩溃点。
 */
object ErrorLogStore {
    private const val MAX_FILES = 100
    private const val MAX_STACK = 20_000
    private val timeFmt = DateTimeFormatter
        .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US)
        .withZone(ZoneId.systemDefault())

    private fun dir(context: Context): File =
        File(context.filesDir, "error_logs").apply { runCatching { mkdirs() } }

    fun install(context: Context) {
        runCatching {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                log(
                    context, Level.Fatal,
                    "Uncaught exception on thread ${thread.name}",
                    error.message ?: error.javaClass.simpleName, error,
                )
                previous?.uncaughtException(thread, error)
            }
        }
    }

    fun log(context: Context, level: Level, scene: String, message: String, throwable: Throwable? = null) {
        runCatching {
            val millis = System.currentTimeMillis()
            val stack = throwable?.let {
                val sw = StringWriter()
                it.printStackTrace(PrintWriter(sw))
                sw.toString().take(MAX_STACK)
            }.orEmpty()
            val body = buildString {
                appendLine("Timestamp: ${timeFmt.format(Instant.ofEpochMilli(millis))}")
                runCatching {
                    val pi = context.packageManager.getPackageInfo(context.packageName, 0)
                    appendLine("App: ${pi.versionName} (${pi.longVersionCode})")
                }
                appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                appendLine("OS: Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                appendLine("Level: ${level.value}")
                appendLine("Level source: Application classification")
                appendLine("Scene: $scene")
                appendLine("Message: $message")
                throwable?.let { appendLine("Exception: ${it.javaClass.name}") }
                if (stack.isNotEmpty()) {
                    appendLine("Stack trace:")
                    append(stack)
                }
            }
            File(dir(context), "${millis}_${level.fileTag}_${UUID.randomUUID()}.log").writeText(body)
            trim(context)
        }
    }

    private fun trim(context: Context) {
        val files = dir(context).listFiles()?.sortedByDescending { it.name } ?: return
        files.drop(MAX_FILES).forEach { runCatching { it.delete() } }
    }

    fun list(context: Context): List<ErrorEntry> = runCatching {
        val out = ArrayList<ErrorEntry>()
        dir(context).listFiles()?.sortedByDescending { it.name }?.forEach { f ->
            runCatching {
                val fields = LinkedHashMap<String, String>()
                f.bufferedReader().use { r ->
                    r.lineSequence().forEach { line ->
                        val separator = line.indexOf(':')
                        if (separator <= 0) return@forEach
                        val key = line.substring(0, separator).trim()
                        val value = line.substring(separator + 1).trim()
                        val normalizedKey = when (key) {
                            "级别" -> "Level"
                            "场景" -> "Scene"
                            "信息" -> "Message"
                            else -> key
                        }
                        fields[normalizedKey] = value
                    }
                }
                out += ErrorEntry(
                    f.name,
                    f.name.substringBefore("_").toLongOrNull() ?: f.lastModified(),
                    fields["Level"] ?: "",
                    fields["Scene"] ?: "",
                    fields["Message"] ?: "",
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    fun read(context: Context, name: String): String =
        runCatching { File(dir(context), name).readText() }.getOrDefault("Unable to read log file: $name")

    fun delete(context: Context, name: String) { runCatching { File(dir(context), name).delete() } }

    fun clear(context: Context) { runCatching { dir(context).listFiles()?.forEach { it.delete() } } }
}
