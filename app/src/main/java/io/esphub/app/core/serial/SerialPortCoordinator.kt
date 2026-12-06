package io.esphub.app.core.serial

import io.esphub.app.core.model.PortOccupiedException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single owner of every USB serial port in the process.
 *
 * The flasher and the monitor both need exclusive access to one port. This coordinator is the
 * port-level equivalent of a file lock: the first claimant wins, the second gets
 * [PortOccupiedException] with the owner's name so the UI can explain who is holding it.
 */
object SerialPortCoordinator {

    enum class PortOccupant { None, Flasher, Monitor }

    private val mutex = Mutex()
    private val _occupant = MutableStateFlow<PortOccupant>(PortOccupant.None)
    val occupant: StateFlow<PortOccupant> = _occupant.asStateFlow()

    private var ownerKey: String? = null

    suspend fun <T> requestPort(key: String, occupant: PortOccupant, block: suspend () -> T): T =
        mutex.withLock {
            if (_occupant.value != PortOccupant.None && ownerKey != key) {
                throw PortOccupiedException(
                    if (_occupant.value == PortOccupant.Flasher) "flasher" else "monitor",
                )
            }
            _occupant.value = occupant
            ownerKey = key
            try {
                block()
            } finally {
                _occupant.value = PortOccupant.None
                ownerKey = null
            }
        }

    fun isBusy(): Boolean = _occupant.value != PortOccupant.None
}
