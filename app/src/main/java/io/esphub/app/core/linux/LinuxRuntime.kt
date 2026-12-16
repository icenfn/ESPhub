package io.esphub.app.core.linux

import android.content.Context
import android.os.Build
import android.system.Os
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * 内嵌 Linux 运行时：把官方 Ubuntu Base rootfs 解压进 App 私有目录，用 proot 提供假 root，
 * 再交给 Termux 终端模拟器起一个交互式 bash。
 *
 * 这里不负责 ESP-IDF 的安装与构建（见 TODO.md 后续项）。
 */
object LinuxRuntime {

    enum class Status { NOT_INSTALLED, DOWNLOADING, EXTRACTING, CONFIGURING, READY, FAILED }

    data class State(
        val status: Status = Status.NOT_INSTALLED,
        val progress: Int = 0,
        val stage: String = "",
        val message: String = "",
    )

    private const val VERSION = "24.04.5"
    private const val ARCHIVE = "ubuntu-base-$VERSION-base-arm64.tar.gz"
    /** 官方 SHA256SUMS 中 24.04.5 的 arm64 条目。 */
    private const val SHA256 = "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2"
    const val ARCHIVE_BYTES = 29_936_675L

    /** 原站优先，镜像兜底；都指向同一份官方 tarball，校验和相同。 */
    private val SOURCES = listOf(
        "https://cdimage.ubuntu.com/ubuntu-base/releases/$VERSION/release/$ARCHIVE",
        "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/$VERSION/release/$ARCHIVE",
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    private var cancelled = false

    fun cancel() { cancelled = true }

    fun resetCancellation() { cancelled = false }

    private fun baseDir(context: Context) = File(context.filesDir, "linux").apply { mkdirs() }

    private fun archiveFile(context: Context) = File(baseDir(context), ARCHIVE)

    private fun rootfsDir(context: Context) = File(baseDir(context), "rootfs")

    private fun markerFile(context: Context) = File(baseDir(context), "installed-$VERSION")

    private fun tmpDir(context: Context) = File(baseDir(context), "tmp").apply { mkdirs() }

    private fun binDir(context: Context) = File(context.filesDir, "bin").apply { mkdirs() }

    private fun launcherFile(context: Context) = File(binDir(context), "esphub-shell.sh")

    /** 当前 ABI 对应的内置 proot 资源目录。 */
    private fun prootAssetAbi(): String? {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: return null
        return when {
            abi.startsWith("arm64") -> "aarch64"
            abi.startsWith("armeabi") -> "armv7"
            abi.contains("x86_64") -> "x86_64"
            abi.contains("x86") -> "x86"
            else -> null
        }
    }

    /** proot 必须放在内部存储（外部存储常挂载 noexec），从 assets 释放一次。 */
    private fun prepareProot(context: Context): File {
        val assetAbi = prootAssetAbi() ?: throw IOException("不支持的设备架构：${Build.SUPPORTED_ABIS.firstOrNull()}")
        val target = File(binDir(context), "proot")
        if (!target.exists() || target.length() < 100_000L) {
            context.assets.open("proot/$assetAbi").use { input ->
                FileOutputStream(target).use(input::copyTo)
            }
        }
        if (!target.setExecutable(true, false)) throw IOException("无法给 proot 赋可执行权限")
        return target
    }

    fun isInstalled(context: Context): Boolean =
        markerFile(context).exists() &&
            File(rootfsDir(context), "bin/bash").exists() &&
            File(binDir(context), "proot").exists()

    /** 下载 → 校验 → 解压 → 初始化，进度写入 [state]。 */
    suspend fun install(context: Context): Boolean = withContext(Dispatchers.IO) {
        resetCancellation()
        try {
            prepareProot(context)
            val archive = archiveFile(context)
            if (!archive.exists() || !sha256Matches(archive, SHA256)) download(context, archive)
            if (cancelled) { _state.value = State(Status.NOT_INSTALLED, message = "已取消"); return@withContext false }

            update(Status.EXTRACTING, 60, "解压 Ubuntu Base")
            extract(archive, rootfsDir(context))
            if (cancelled) { _state.value = State(Status.NOT_INSTALLED, message = "已取消"); return@withContext false }

            update(Status.CONFIGURING, 95, "初始化环境")
            configure(context)
            markerFile(context).writeText(VERSION)
            writeLauncher(context)
            update(Status.READY, 100, "就绪")
            true
        } catch (e: IOException) {
            _state.value = State(Status.FAILED, message = e.message ?: "安装失败")
            false
        } catch (e: Exception) {
            _state.value = State(Status.FAILED, message = e.message ?: "安装失败")
            false
        }
    }

    private fun update(status: Status, progress: Int, stage: String) {
        _state.value = State(status, progress, stage)
    }

    private fun sha256Matches(file: File, expected: String): Boolean {
        if (!file.exists()) return false
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expected
    }

    /** 支持断点续传：服务端不支持 Range 时从头重下。 */
    private fun download(context: Context, archive: File) {
        var lastError: IOException? = null
        for (source in SOURCES) {
            if (cancelled) return
            try {
                var offset = if (archive.exists()) archive.length() else 0L
                if (offset >= ARCHIVE_BYTES) offset = 0L
                val connection = URL(source).openConnection() as HttpURLConnection
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                if (offset > 0) connection.setRequestProperty("Range", "bytes=$offset-")
                connection.connect()
                val code = connection.responseCode
                if (code !in 200..299 && code != HttpURLConnection.HTTP_PARTIAL) {
                    throw IOException("HTTP $code")
                }
                val append = code == HttpURLConnection.HTTP_PARTIAL && offset > 0
                if (!append) { archive.delete(); offset = 0 }
                val contentLength = connection.contentLengthLong
                val total = if (contentLength > 0 && append) offset + contentLength else ARCHIVE_BYTES
                connection.inputStream.use { input ->
                    FileOutputStream(archive, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = offset
                        var lastProgress = -1
                        while (true) {
                            if (cancelled) return
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            val p = (done * 60 / total).toInt().coerceIn(0, 60)
                            if (p != lastProgress) {
                                lastProgress = p
                                update(Status.DOWNLOADING, p, "下载 Ubuntu Base · ${done / 1024 / 1024} MB")
                            }
                        }
                    }
                }
                connection.disconnect()
                if (!sha256Matches(archive, SHA256)) throw IOException("校验和不匹配，已更换下载源重试")
                return
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw IOException("下载失败：${lastError?.message ?: "未知错误"}")
    }

    /** 解 tar.gz；把绝对路径与越界链接限制在 rootfs 内，避免 tar 路径穿越。 */
    private fun extract(archive: File, rootfs: File) {
        rootfs.mkdirs()
        val root = rootfs.canonicalFile.toPath()
        GZIPInputStream(BufferedInputStream(FileInputStream(archive))).use { gz ->
            TarArchiveInputStream(gz).use { tar ->
                var entry: TarArchiveEntry?
                var done = 0L
                var lastProgress = -1
                while (tar.nextEntry.also { entry = it } != null) {
                    if (cancelled) return
                    val e = entry!!
                    val name = safeName(e.name) ?: continue
                    val target = File(rootfs, name).canonicalFile
                    if (!target.toPath().startsWith(root)) continue
                    when {
                        e.isDirectory -> target.mkdirs()
                        e.isSymbolicLink || e.isLink -> {
                            val link = safeLink(e.linkName, name) ?: continue
                            target.parentFile?.mkdirs()
                            if (target.exists() && !target.delete()) continue
                            Os.symlink(link, target.path)
                        }
                        e.isFile -> {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { out -> tar.copyTo(out, 64 * 1024) }
                        }
                        else -> continue
                    }
                    runCatching { Os.chmod(target.path, e.mode and 0x0FFF) }
                    done++
                    val p = (60 + done * 35 / 2600).toInt().coerceIn(60, 95)
                    if (p != lastProgress) { lastProgress = p; update(Status.EXTRACTING, p, "解压 Ubuntu Base") }
                }
            }
        }
    }

    /** 去掉 ./ 与开头的 /，并拒绝向上越界。 */
    private fun safeName(raw: String): String? {
        val trimmed = raw.removePrefix("./").trimStart('/')
        if (trimmed.isEmpty() || trimmed == ".") return null
        val parts = trimmed.split('/').filter { it.isNotEmpty() }
        var depth = 0
        for (part in parts) {
            if (part == "..") { depth--; if (depth < 0) return null } else depth++
        }
        return parts.joinToString("/")
    }

    /**
     * 链接目标校验：绝对路径去掉开头的 / 变成 rootfs 内绝对路径；
     * 相对路径保留原始写法（符号链接按所在目录解析），只校验越界。
     */
    private fun safeLink(raw: String, entryPath: String): String? {
        if (raw.startsWith("/")) return safeName(raw)
        if (raw.isEmpty()) return null
        val parent = entryPath.substringBeforeLast('/', "")
        val combined = if (parent.isEmpty()) raw else "$parent/$raw"
        var depth = 0
        for (part in combined.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> { depth--; if (depth < 0) return null }
                else -> depth++
            }
        }
        return raw
    }

    private fun configure(context: Context) {
        val root = rootfsDir(context)
        listOf("dev/pts", "dev/shm", "proc", "sys", "tmp", "root", "home", "mnt", "media").forEach {
            File(root, it).mkdirs()
        }
        File(root, "etc").mkdirs()
        // android-base 的 resolv.conf 指向不存在的 systemd 路径，直接写入公共 DNS。
        File(root, "etc/resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        File(root, "etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
        File(root, "root/.bashrc").writeText(
            "PS1='\\[\\e[32m\\]esphub\\[\\e[0m\\]:\\w\\$ '\n" +
                "export TERM=xterm-256color\nalias ll='ls -alF'\n"
        )
        tmpDir(context)
    }

    private fun writeLauncher(context: Context) {
        val script = """
            #!/system/bin/sh
            exec "${binDir(context).absolutePath}/proot" \
              -0 --link2symlink \
              -r "${rootfsDir(context).absolutePath}" \
              -b /proc -b /sys -b /dev \
              -w /root \
              /bin/bash -i
        """.trimIndent() + "\n"
        val file = launcherFile(context)
        file.writeText(script)
        if (!file.setExecutable(true, false)) throw IOException("无法写入终端启动脚本")
    }

    /** 创建连接到 proot bash 的终端会话；会话在 TerminalView attachSession 时才真正启动。 */
    fun createSession(context: Context, client: TerminalSessionClient): TerminalSession {
        if (!isInstalled(context)) throw IOException("Ubuntu Base 尚未安装")
        val env = arrayOf(
            "PROOT_TMP_DIR=${tmpDir(context).absolutePath}",
            "HOME=/root",
            "TERM=xterm-256color",
            "TZ=Asia/Shanghai",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/system/bin",
        )
        // shellPath / cwd / args / transcriptRows 在 Kotlin 侧可传 null。
        return TerminalSession(launcherFile(context).absolutePath, null, null, env, null, client)
    }
}
