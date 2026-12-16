package io.esphub.app.core.serial

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.Ch34xSerialDriver
import com.hoho.android.usbserial.driver.Cp21xxSerialDriver
import com.hoho.android.usbserial.driver.FtdiSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialProber

/**
 * 设备发现入口。
 *
 * 关键点有两个：一是列表必须来自系统真实枚举到的设备，而不是"驱动表里恰好写过的型号"，
 * 否则换了个冷门桥接芯片就会显示成"没有设备"；二是标准 CDC 驱动接管的设备与
 * 原生 USB（厂商类接口）要分别走不同的驱动。
 */
object UsbSerialProberCompat {

    private val table: ProbeTable by lazy {
        UsbSerialProber.getDefaultProbeTable().apply {
            // Espressif 原生 USB（固件开启 USB CDC 时会以 CDC-ACM 枚举）
            addProduct(0x303A, 0x1001, CdcAcmSerialDriver::class.java)
            addProduct(0x303A, 0x4001, CdcAcmSerialDriver::class.java)
            addProduct(0x303A, 0x8001, CdcAcmSerialDriver::class.java)
            addProduct(0x303A, 0x8002, CdcAcmSerialDriver::class.java)
            // 常见桥接芯片的其它型号
            addProduct(0x1A86, 0x55D4, Ch34xSerialDriver::class.java)
            addProduct(0x1A86, 0x7522, Ch34xSerialDriver::class.java)
            addProduct(0x1A86, 0x7524, Ch34xSerialDriver::class.java)
            addProduct(0x10C4, 0xEA70, Cp21xxSerialDriver::class.java)
            addProduct(0x10C4, 0xEA7A, Cp21xxSerialDriver::class.java)
            addProduct(0x0403, 0x6015, FtdiSerialDriver::class.java)
            addProduct(0x0403, 0x6011, FtdiSerialDriver::class.java)
        }
    }

    private val prober: UsbSerialProber by lazy { UsbSerialProber(table) }

    /** 系统当前枚举到的全部 USB 设备。 */
    fun allDevices(usbManager: UsbManager): List<UsbDevice> =
        runCatching { usbManager.deviceList.values.sortedBy { it.deviceId } }.getOrElse { emptyList() }

    /** 驱动库能识别出来的设备（不含原生 USB）。 */
    fun knownDrivers(usbManager: UsbManager): List<UsbSerialDriver> =
        runCatching { prober.findAllDrivers(usbManager) }.getOrElse { emptyList() }

    /** 为某个设备找到可用驱动：先查驱动表，再退回原生 USB 的 bulk 驱动。 */
    fun driverFor(usbManager: UsbManager, deviceId: Int): UsbSerialDriver? {
        knownDrivers(usbManager).firstOrNull { it.device.deviceId == deviceId }?.let { return it }
        val device = allDevices(usbManager).firstOrNull { it.deviceId == deviceId } ?: return null
        return if (EspJtagSerialDriver.probe(device)) EspJtagSerialDriver(device) else null
    }

    /** 该设备能否被本应用使用。 */
    fun isSupported(usbManager: UsbManager, device: UsbDevice): Boolean =
        knownDrivers(usbManager).any { it.device.deviceId == device.deviceId } ||
            EspJtagSerialDriver.probe(device)

    /** 设备类型说明，用于设备选择弹窗的副标题。 */
    fun describe(device: UsbDevice): String {
        val native = device.vendorId == 0x303A
        return if (native) "原生 USB" + if (device.productId == 0x1001) " · USB-Serial-JTAG" else "" else "USB 转串口"
    }

    fun label(device: UsbDevice): String = buildString {
        append(device.productName ?: device.deviceName.substringAfterLast('/'))
        append("  ")
        append("VID %04X / PID %04X".format(device.vendorId, device.productId))
    }

    // 兼容既有调用点
    fun findAll(usbManager: UsbManager): List<UsbSerialDriver> = knownDrivers(usbManager)
    fun find(usbManager: UsbManager, deviceId: Int): UsbSerialDriver? = driverFor(usbManager, deviceId)
}
