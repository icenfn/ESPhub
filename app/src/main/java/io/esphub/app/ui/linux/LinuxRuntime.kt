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

    private val activeInstall = AtomicReference<Process?>(null)

    fun isUbuntuInstalled(): Boolean = File(rootfsParent, "ubuntu/etc/os-release").isFile

    suspend fun installUbuntu(mirror: String, onOutput: (String) -> Unit) {
        withContext(Dispatchers.IO) {
            val process = runtime.install("ubuntu", mirror = mirror)
                .redirectErrorStream(true)
                .start()
            check(activeInstall.compareAndSet(null, process)) {
                process.destroyForcibly()
                "Ubuntu installation is already running"
            }
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> onOutput(line) }
                }
                val exitCode = process.waitFor()
                check(exitCode == 0 && isUbuntuInstalled()) {
                    "Ubuntu installation failed (exit code $exitCode)"
                }
            } finally {
                activeInstall.compareAndSet(process, null)
                if (process.isAlive) process.destroyForcibly()
            }
        }
    }

    fun cancelInstall() {
        activeInstall.getAndSet(null)?.destroyForcibly()
    }

    companion object {
        const val MIRROR_OFFICIAL = "official"
        const val MIRROR_TUNA = "tuna"
        const val UBUNTU_ARCHIVE_SIZE = "约 29 MB（压缩包）；解压后需要额外存储空间"
    }
}
