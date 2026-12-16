package io.esphub.app.core.linux

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.esphub.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 在后台可靠完成 rootfs 下载与解压，进度通过 LinuxRuntime.state 暴露给终端页。 */
class LinuxInstallService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LinuxRuntime.resetCancellation()
        startForeground(NOTIFICATION_ID, notification(LinuxRuntime.State()))
        scope.launch {
            launch(Dispatchers.Main) {
                LinuxRuntime.state.collectLatest { state ->
                    val manager = getSystemService(NotificationManager::class.java)
                    manager?.notify(NOTIFICATION_ID, notification(state))
                }
            }
            withContext(Dispatchers.IO) { LinuxRuntime.install(applicationContext) }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(state: LinuxRuntime.State): android.app.Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.terminal_install_channel),
                NotificationManager.IMPORTANCE_LOW,
            )
            manager?.createNotificationChannel(channel)
        }
        val title = getString(R.string.terminal_install_notification_title)
        val text = when (state.status) {
            LinuxRuntime.Status.READY -> getString(R.string.terminal_install_done)
            LinuxRuntime.Status.FAILED -> state.message.ifBlank { getString(R.string.label_action_failure) }
            else -> "${state.stage} ${state.progress}%"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(state.status != LinuxRuntime.Status.READY && state.status != LinuxRuntime.Status.FAILED)
            .setProgress(100, state.progress, state.status == LinuxRuntime.Status.DOWNLOADING && state.progress == 0)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "esphub_linux_install"
        private const val NOTIFICATION_ID = 2026

        fun start(context: Context) {
            val intent = Intent(context, LinuxInstallService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
