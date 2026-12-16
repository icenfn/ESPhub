package io.esphub.app.core.diagnostics

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 记录级别：闪退来自未捕获异常，错误来自可恢复的操作失败。 */
enum class Level(val label: String, val tag: String) {
    Error("错误", "error"),
    Fatal("闪退", "fatal"),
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
    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private fun dir(context: Context): File =
        File(context.filesDir, "error_logs").apply { runCatching { mkdirs() } }

    fun install(context: Context) {
        runCatching {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                log(
                    context, Level.Fatal,
                    "未捕获异常（线程 ${thread.name}）",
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
                appendLine("时间: ${timeFmt.format(Date(millis))}")
                runCatching {
                    val pi = context.packageManager.getPackageInfo(context.packageName, 0)
                    appendLine("应用: ${pi.versionName} (${pi.longVersionCode})")
                }
                appendLine("机型: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                appendLine("系统: Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                appendLine("级别: ${level.label}")
                appendLine("场景: $scene")
                appendLine("信息: $message")
                if (stack.isNotEmpty()) {
                    appendLine("---- 堆栈 ----")
                    append(stack)
                }
            }
            File(dir(context), "${millis}_${level.tag}.log").writeText(body)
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
                var level = ""
                var scene = ""
                var message = ""
                f.bufferedReader().use { r ->
                    repeat(4) {
                        val line = r.readLine() ?: return@use
                        when {
                            line.startsWith("级别:") -> level = line.substringAfter(":").trim()
                            line.startsWith("场景:") -> scene = line.substringAfter(":").trim()
                            line.startsWith("信息:") -> message = line.substringAfter(":").trim()
                        }
                    }
                }
                out += ErrorEntry(
                    f.name,
                    f.name.substringBefore("_").toLongOrNull() ?: f.lastModified(),
                    level, scene, message,
                )
            }
        }
        out
    }.getOrDefault(emptyList())

    fun read(context: Context, name: String): String =
        runCatching { File(dir(context), name).readText() }.getOrDefault("无法读取日志文件：$name")

    fun delete(context: Context, name: String) { runCatching { File(dir(context), name).delete() } }

    fun clear(context: Context) { runCatching { dir(context).listFiles()?.forEach { it.delete() } } }
}
