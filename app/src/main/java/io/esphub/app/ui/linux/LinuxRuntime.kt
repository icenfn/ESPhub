package io.esphub.app.ui.linux

import android.content.Context
import id.or.oo.pr.engine.PdnRuntime
import id.or.oo.pr.engine.ProotHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** App-private paths for the embedded Ubuntu instance. */
internal class LinuxRuntime(context: Context) {
    private val app = context.applicationContext
    private val rootfsParent = File(app.filesDir, "linux/rootfs")
    private val host = object : ProotHost {
        override val nativeLibDir = File(app.applicationInfo.nativeLibraryDir)
        override val prefixDir = File(app.filesDir, "linux/usr")
        override val homeDir = File(app.filesDir, "linux/home")
        override val cacheDir = File(app.cacheDir, "pdn")
        override val packageName = app.packageName
    }

    val runtime = PdnRuntime(
        host = host,
        rootfsDir = rootfsParent,
        projectDir = File(app.filesDir, "linux/workspace"),
    )

    private val activeOperation = AtomicReference<Process?>(null)

    fun isUbuntuInstalled(): Boolean = File(rootfsParent, "ubuntu/etc/os-release").isFile

    suspend fun installUbuntu(mirror: String, onOutput: (String) -> Unit) {
        runPdnOperation(runtime.install("ubuntu", mirror = mirror), onOutput)
        check(isUbuntuInstalled()) { "Ubuntu installation finished without a valid rootfs" }
    }

    suspend fun reinstallUbuntu(mirror: String, onOutput: (String) -> Unit) {
        if (isUbuntuInstalled()) {
            runPdnOperation(runtime.remove("ubuntu"), onOutput)
            check(!isUbuntuInstalled()) { "The previous Ubuntu environment could not be removed" }
        }
        installUbuntu(mirror, onOutput)
    }

    private suspend fun runPdnOperation(builder: ProcessBuilder, onOutput: (String) -> Unit) {
        withContext(Dispatchers.IO) {
            val process = builder.redirectErrorStream(true)
                .start()
            check(activeOperation.compareAndSet(null, process)) {
                process.destroyForcibly()
                "A Linux environment operation is already running"
            }
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> onOutput(line) }
                }
                val exitCode = process.waitFor()
                check(exitCode == 0) { "Linux environment operation failed (exit code $exitCode)" }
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
