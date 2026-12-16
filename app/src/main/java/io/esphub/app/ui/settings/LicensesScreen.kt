package io.esphub.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.esphub.app.R

/** 第三方组件：名称、许可、用途，点任意一行打开上游主页。 */
private data class Dependency(val name: String, val license: String, val usage: String, val url: String)

private val DEPENDENCIES = listOf(
    Dependency("Jetpack Compose / Material 3", "Apache-2.0", "界面框架与组件", "https://developer.android.com/jetpack/androidx"),
    Dependency("AndroidX Navigation 3 (runtime / UI)", "Apache-2.0", "Compose 页面导航", "https://developer.android.com/jetpack/androidx/releases/navigation3"),
    Dependency("androidx-lifecycle", "Apache-2.0", "生命周期与 ViewModel", "https://developer.android.com/jetpack/androidx/releases"),
    Dependency("androidx-room", "Apache-2.0", "本地数据库", "https://developer.android.com/training/data-storage/room"),
    Dependency("androidx-datastore", "Apache-2.0", "设置持久化", "https://developer.android.com/topic/libraries/datastore"),
    Dependency("androidx.compose.material.icons", "Apache-2.0", "应用内图标", "https://developer.android.com/develop/ui/compose/graphics/icons"),
    Dependency("kotlinx-coroutines", "Apache-2.0", "异步与并发", "https://github.com/Kotlin/kotlinx.coroutines"),
    Dependency("kotlinx.serialization", "Apache-2.0", "导航状态序列化", "https://github.com/Kotlin/kotlinx.serialization"),
    Dependency("Kotlin 标准库", "Apache-2.0", "语言运行时", "https://github.com/JetBrains/kotlin"),
    Dependency("usb-serial-for-android", "MIT", "USB 串口通信", "https://github.com/mik3y/usb-serial-for-android"),
    Dependency("esptool（烧录高速组件）", "GPL-2.0-or-later", "芯片高速烧录组件", "https://github.com/espressif/esptool"),
    Dependency("Termux terminal-view / terminal-emulator", "Apache-2.0", "终端模拟器与 PTY", "https://github.com/termux/termux-app"),
    Dependency("PRoot", "GPL-2.0", "无 root 用户态 chroot", "https://github.com/proot-me/proot"),
    Dependency("Apache Commons Compress", "Apache-2.0", "解压 Ubuntu Base tarball", "https://commons.apache.org/proper/commons-compress/"),
    Dependency("Ubuntu Base", "Ubuntu 许可", "终端 rootfs（用户端下载）", "https://cdimage.ubuntu.com/ubuntu-base/"),
)

/** 开源许可页：逐行列表展示，点一行打开对应项目主页。 */
@Composable
fun LicensesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(
        modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.msg_licenses_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(Modifier.fillMaxWidth()) {
            items(DEPENDENCIES, key = { it.name }) { dep ->
                Column(
                    Modifier.fillMaxWidth()
                        .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dep.url))) } }
                        .padding(vertical = 12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(dep.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Icon(
                            Icons.Filled.OpenInNew,
                            contentDescription = stringResource(R.string.label_open_project),
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.outline,
                        )
                    }
                    Text(
                        "${dep.license} · ${dep.usage}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
