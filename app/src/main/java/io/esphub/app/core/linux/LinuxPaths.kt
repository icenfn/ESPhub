package io.esphub.app.core.linux

import android.content.Context
import java.io.File

internal class LinuxPaths(context: Context) {
    private val base = File(context.filesDir, "linux")
    val rootfs = File(base, "rootfs")
    val prefix = File(base, "usr")
    val home = File(base, "home")
    val workspace = File(base, "workspace")
}
