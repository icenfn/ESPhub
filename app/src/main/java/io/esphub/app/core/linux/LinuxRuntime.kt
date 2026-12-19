package io.esphub.app.core.linux

import android.content.Context
import id.or.oo.pr.engine.PdnRuntime
import id.or.oo.pr.engine.ProotHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

internal class LinuxRuntime(context: Context) {
    private val app = context.applicationContext
    private val paths = LinuxPaths(app)
    private val pdnCache = File(app.cacheDir, "pdn")
    private val host = object : ProotHost {
        override val nativeLibDir = File(app.applicationInfo.nativeLibraryDir)
        override val prefixDir = paths.prefix
        override val homeDir = paths.home
        override val cacheDir = pdnCache
        override val packageName = app.packageName
    }

    val runtime = PdnRuntime(
        host = host,
        rootfsDir = paths.rootfs,
        projectDir = paths.workspace,
    )

    private val activeOperation = AtomicReference<Process?>(null)

    fun isUbuntuInstalled(): Boolean = File(paths.rootfs, "ubuntu/etc/os-release").isFile

    suspend fun installUbuntu(mirror: String, onOutput: (String) -> Unit) {
        runPdnOperation(runtime.install("ubuntu", mirror = mirror), onOutput)
        check(isUbuntuInstalled()) { "Ubuntu installation finished without a valid rootfs" }
    }

    suspend fun cloneGit(repositoryUrl: String, directoryName: String, onOutput: (String) -> Unit = {}) {
        check(isUbuntuInstalled()) { "请先安装 Linux 环境" }
        require(repositoryUrl.isNotBlank() && !repositoryUrl.any { it == '\n' || it == '\r' }) { "Git 地址无效" }
        require(directoryName.isNotBlank() && File(directoryName).name == directoryName) { "项目名称无效" }
        paths.workspace.mkdirs()
        val target = File(paths.workspace, directoryName).canonicalFile
        require(target.parentFile?.canonicalFile == paths.workspace.canonicalFile) { "项目路径无效" }
        check(!target.exists()) { "项目已存在：$directoryName" }

        val gitPath = runCatching {
            runPdnOperation(runtime.exec("ubuntu", listOf("/bin/sh", "-lc", "command -v git")))
        }.getOrElse { throw IllegalStateException("Linux 中未安装 git，请先安装 git", it) }
        check(gitPath.isNotBlank()) { "Linux 中未安装 git，请先安装 git" }
        runPdnOperation(
            runtime.exec("ubuntu", listOf("git", "clone", "--depth", "1", repositoryUrl, "/workspace/$directoryName")),
            onOutput,
        )
        check(target.isDirectory) { "Git 克隆完成，但没有找到项目目录" }
    }

    suspend fun removeEnvironment() = withContext(Dispatchers.IO) {
        activeOperation.getAndSet(null)?.let { process ->
            process.destroyForcibly()
            process.waitFor()
        }
        listOf(paths.rootfs, paths.prefix, paths.home, pdnCache).forEach { directory ->
            if (directory.exists() && !directory.deleteRecursively()) {
                throw IOException("Failed to remove Linux environment data: ${directory.name}")
            }
        }
    }

    private suspend fun runPdnOperation(builder: ProcessBuilder, onOutput: (String) -> Unit = {}): String {
        return withContext(Dispatchers.IO) {
            val process = builder.redirectErrorStream(true)
                .start()
            check(activeOperation.compareAndSet(null, process)) {
                process.destroyForcibly()
                "A Linux environment operation is already running"
            }
            try {
                val output = StringBuilder()
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        output.appendLine(line)
                        onOutput(line)
                    }
                }
                val exitCode = process.waitFor()
                check(exitCode == 0) { "Linux environment operation failed (exit code $exitCode)" }
                output.toString()
            } finally {
                activeOperation.compareAndSet(process, null)
                if (process.isAlive) process.destroyForcibly()
            }
        }
    }

    fun cancelInstall() {
        activeOperation.getAndSet(null)?.destroyForcibly()
    }

    companion object {
        const val MIRROR_OFFICIAL = "official"
        const val MIRROR_TUNA = "tuna"
        const val UBUNTU_ARCHIVE_SIZE = "约 29 MB（压缩包）；解压后需要额外存储空间"
    }
}
