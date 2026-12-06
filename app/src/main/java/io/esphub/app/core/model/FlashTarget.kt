package io.esphub.app.core.model

import com.hoho.android.usbserial.driver.UsbSerialPort

/** A selectable transport: either a USB serial port (CP210x/CH34x/FTDI/CDC) or the ESP32 built-in USB. */
sealed interface FlashTarget {
    val name: String

    data class Port(val deviceId: Int, val portIndex: Int, override val name: String) : FlashTarget
    data class USB(val deviceId: Int, override val name: String) : FlashTarget

    companion object {
        fun of(port: UsbSerialPort, label: String? = null): Port =
            Port(port.device.deviceId, port.portNumber, label ?: "USB ${port.device.deviceId}/${port.portNumber}")
    }
}
