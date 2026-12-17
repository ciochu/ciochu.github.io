package pl.ciochu.treadcoach.ble

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

data class BleLogEntry(
    val timeMs: Long,
    val direction: Direction,
    /** Short characteristic name ("0x2AD9") or a topic for INFO lines. */
    val source: String,
    val message: String,
) {
    enum class Direction { TX, RX, INFO, ERROR }
}

/** Ring buffer of BLE traffic shown on the diagnostics screen (and in logcat). */
@Singleton
class BleLog @Inject constructor() {
    private val _entries = MutableStateFlow<List<BleLogEntry>>(emptyList())
    val entries: StateFlow<List<BleLogEntry>> = _entries.asStateFlow()

    fun tx(source: String, hex: String) = add(BleLogEntry.Direction.TX, source, hex)
    fun rx(source: String, hex: String) = add(BleLogEntry.Direction.RX, source, hex)
    fun info(source: String, message: String) = add(BleLogEntry.Direction.INFO, source, message)
    fun error(source: String, message: String) = add(BleLogEntry.Direction.ERROR, source, message)

    fun clear() = _entries.update { emptyList() }

    private fun add(direction: BleLogEntry.Direction, source: String, message: String) {
        android.util.Log.d("BLE", "${direction.name} $source $message")
        val entry = BleLogEntry(System.currentTimeMillis(), direction, source, message)
        _entries.update { (it + entry).takeLast(CAPACITY) }
    }

    private companion object {
        const val CAPACITY = 400
    }
}
