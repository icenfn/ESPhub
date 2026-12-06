package io.esphub.app.core.serial

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * USB 热插拔与权限。
 *
 * 没有这一层时，设备列表只在应用启动那一刻取一次：先插线再打开应用能看到，
 * 反过来就一直显示"没有设备"。插拔广播 + 使用前申请权限是 Android 上访问
 * USB 串口的必要步骤。
 */
object UsbHub {

    const val ACTION_PERMISSION = "io.esphub.app.action.USB_PERMISSION"

    /** 监听插拔与授权结果，返回反注册函数。 */
    fun watch(context: Context, onChange: () -> Unit): () -> Unit {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onChange()
        }
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_PERMISSION)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        return { runCatching { context.unregisterReceiver(receiver) } }
    }

    /** 已连接且可使用的设备。 */
    fun devices(context: Context): List<UsbDevice> =
        UsbSerialProberCompat.allDevices(usbManager(context))

    fun usbManager(app: Context): UsbManager =
        app.getSystemService(Context.USB_SERVICE) as UsbManager

    /** 申请 USB 使用权限；已授权直接返回 true。 */
    suspend fun requestPermission(
        context: Context,
        device: UsbDevice,
        log: (String) -> Unit = {},
    ): Boolean {
        val app = context.applicationContext
        val manager = usbManager(app)
        if (manager.hasPermission(device)) return true
        log("等待 USB 授权")
        val granted = kotlinx.coroutines.withTimeoutOrNull(60_000) {
        suspendCancellableCoroutine { cont ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    runCatching { context.unregisterReceiver(this) }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (cont.isActive) cont.resume(granted)
                }
            }
            ContextCompat.registerReceiver(
                app, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            cont.invokeOnCancellation { runCatching { app.unregisterReceiver(receiver) } }
            val intent = Intent(ACTION_PERMISSION).setPackage(app.packageName)
            // FLAG_MUTABLE 是必须的：系统要往这个 Intent 里回填授权结果
            val flags = if (android.os.Build.VERSION.SDK_INT >= 31) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val pi = PendingIntent.getBroadcast(app, device.deviceId, intent, flags)
            runCatching { manager.requestPermission(device, pi) }.onFailure {
                runCatching { app.unregisterReceiver(receiver) }
                if (cont.isActive) cont.resume(false)
            }
        }
        }
        // 超时返回 null，按未授权处理
        if (granted == true) log("USB 授权已确认") else log("未获得 USB 访问权限，请在系统弹窗中点击允许")
        return granted == true
    }
}
