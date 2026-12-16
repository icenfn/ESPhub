package io.esphub.app.core.serial

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException
import java.util.EnumSet

/**
 * 面向"只有 bulk IN / bulk OUT 端点、没有标准 CDC 描述符"的设备的串口驱动。
 *
 * ESP32-S3 / C3 / C6 的原生 USB（USB-Serial-JTAG 调试单元）就属于这一类：
 * 它的接口类是厂商自定义 0xFF，标准 CDC 驱动会直接报 "No control interface"，
 * 所以必须自己认领接口并收发 bulk 数据。
 *
 * 波特率、DTR/RTS 在这条链路上没有物理含义（USB 是同步总线），
 * 因此相关调用只记录状态、不下发；需要靠 DTR/RTS 拉 BOOT 的板子请用外接桥接芯片。
 */
class EspJtagSerialDriver(private val device: UsbDevice) : UsbSerialDriver {

    private val pairs: List<Triple<UsbInterface, UsbEndpoint, UsbEndpoint>> = bulkPairs(device)

    private val ports: List<UsbSerialPort> = pairs.mapIndexed { index, triple ->
        Port(this, index, device, triple.first, triple.second, triple.third)
    }

    override fun getDevice(): UsbDevice = device

    override fun getPorts(): List<UsbSerialPort> = ports

    /** 一个接口里同时有 bulk IN 和 bulk OUT 才算一个可用串口。 */
    internal class Port(
        private val owner: EspJtagSerialDriver,
        private val number: Int,
        private val device: UsbDevice,
        private val iface: UsbInterface,
        private val epIn: UsbEndpoint,
        private val epOut: UsbEndpoint,
    ) : UsbSerialPort {

        private var connection: UsbDeviceConnection? = null
        private var open = false
        private var dtr = false
        private var rts = false
        private var baudRate = 115200

        override fun getDriver(): UsbSerialDriver = owner
        override fun getDevice(): UsbDevice = device
        override fun getReadEndpoint(): UsbEndpoint = epIn
        override fun getWriteEndpoint(): UsbEndpoint = epOut
        override fun getSerial(): String? = connection?.serial
        override fun isOpen(): Boolean = open
        override fun getReadQueueBufferCount(): Int = 0
        override fun getReadQueueBufferSize(): Int = 0
        override fun getControlLines(): EnumSet<UsbSerialPort.ControlLine> = EnumSet.noneOf(UsbSerialPort.ControlLine::class.java)
        override fun getSupportedControlLines(): EnumSet<UsbSerialPort.ControlLine> = EnumSet.noneOf(UsbSerialPort.ControlLine::class.java)
        override fun getFlowControl(): UsbSerialPort.FlowControl = UsbSerialPort.FlowControl.NONE
        override fun getSupportedFlowControl(): EnumSet<UsbSerialPort.FlowControl> = EnumSet.of(UsbSerialPort.FlowControl.NONE)
        override fun getPortNumber(): Int = number

        override fun open(connection: UsbDeviceConnection) {
            if (open) return
            try {
                if (!connection.claimInterface(iface, true)) {
                    throw IOException("接口 ${iface.id} 被其他应用占用，无法认领")
                }
            } catch (t: Throwable) {
                runCatching { connection.close() }
                throw t
            }
            this.connection = connection
            open = true
        }

        override fun close() {
            val c = connection ?: return
            runCatching { c.releaseInterface(iface) }
            runCatching { c.close() }
            connection = null
            open = false
        }

        private fun require(): UsbDeviceConnection =
            connection ?: throw IOException("串口未打开")

        override fun read(dest: ByteArray, timeout: Int): Int = read(dest, dest.size, timeout)

        override fun read(dest: ByteArray, length: Int, timeout: Int): Int {
            val c = require()
            val want = minOf(length, dest.size)
            if (want == 0) return 0
            var got = 0
            val deadline = System.currentTimeMillis() + if (timeout <= 0) Int.MAX_VALUE.toLong() else timeout.toLong()
            while (got < want) {
                val left = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(1)
                val n = c.bulkTransfer(epIn, dest, got, minOf(want - got, epIn.maxPacketSize), left)
                if (n < 0) break
                if (n == 0) {
                    if (timeout > 0 && System.currentTimeMillis() >= deadline) break
                    continue
                }
                got += n
                if (timeout in 0..1 || got >= want) break
            }
            return got
        }

        override fun write(src: ByteArray, timeout: Int) = write(src, src.size, timeout)

        override fun write(src: ByteArray, length: Int, timeout: Int) {
            val c = require()
            var sent = 0
            val limit = minOf(length, src.size)
            val chunk = epOut.maxPacketSize.coerceAtLeast(1)
            while (sent < limit) {
                val n = minOf(chunk, limit - sent)
                val r = c.bulkTransfer(epOut, src, sent, n, if (timeout <= 0) 0 else timeout)
                if (r < 0) throw IOException("USB 写出失败（已发送 $sent/$limit 字节）")
                sent += r
            }
        }

        override fun setParameters(baudRate: Int, dataBits: Int, stopBits: Int, parity: Int) {
            // 原生 USB 没有 UART 参数可设，记下来供日志与重试使用
            this.baudRate = baudRate
        }

        override fun getCD(): Boolean = true
        override fun getCTS(): Boolean = false
        override fun getDSR(): Boolean = true
        override fun getRI(): Boolean = false
        override fun getXON(): Boolean = true
        override fun getDTR(): Boolean = dtr
        override fun setDTR(value: Boolean) { dtr = value }
        override fun getRTS(): Boolean = rts
        override fun setRTS(value: Boolean) { rts = value }
        override fun setBreak(value: Boolean) { /* 无对应能力 */ }
        override fun setFlowControl(flowControl: UsbSerialPort.FlowControl) { /* 无对应能力 */ }
        override fun purgeHwBuffers(purgeWriteBuffers: Boolean, purgeReadBuffers: Boolean) { /* 无对应能力 */ }
        override fun setReadQueue(bufferCount: Int, bufferSize: Int) { /* 直接走 bulkTransfer，无队列 */ }
    }

    companion object {
        fun bulkPairs(device: UsbDevice): List<Triple<UsbInterface, UsbEndpoint, UsbEndpoint>> {
            val result = ArrayList<Triple<UsbInterface, UsbEndpoint, UsbEndpoint>>()
            for (c in 0 until device.configurationCount) {
                val cfg = runCatching { device.getConfiguration(c) }.getOrNull() ?: continue
                for (i in 0 until cfg.interfaceCount) {
                    val iface = cfg.getInterface(i)
                    var inEp: UsbEndpoint? = null
                    var outEp: UsbEndpoint? = null
                    for (e in 0 until iface.endpointCount) {
                        val ep = iface.getEndpoint(e)
                        if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                        if (ep.direction == UsbConstants.USB_DIR_IN) {
                            if (inEp == null) inEp = ep
                        } else if (outEp == null) outEp = ep
                    }
                    if (inEp != null && outEp != null) result.add(Triple(iface, inEp, outEp))
                }
                if (result.isNotEmpty()) break
            }
            return result
        }

        /** 能被本驱动接管的设备：至少有一对 bulk 端点。 */
        fun probe(device: UsbDevice): Boolean = bulkPairs(device).isNotEmpty()
    }
}
