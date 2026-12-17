package pl.ciochu.treadcoach.ble.hr

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.ble.BleLog
import pl.ciochu.treadcoach.ble.gatt.GattConnection
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.entity.DeviceKind
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.protocol.BleUuids
import pl.ciochu.treadcoach.protocol.hr.HeartRateMeasurement
import javax.inject.Inject
import javax.inject.Singleton

sealed interface HrSensorState {
    data object Disconnected : HrSensorState
    data class Connecting(val name: String) : HrSensorState
    data class Connected(val address: String, val name: String) : HrSensorState

    /** Link lost; retrying in the background. */
    data class Reconnecting(val name: String, val reason: String) : HrSensorState
}

data class HrReading(val bpm: Int, val atMs: Long)

/**
 * BLE heart-rate client (0x180D / 0x2A37): chest strap, arm band, or a Garmin
 * watch with "Broadcast heart rate" on. Keeps reconnecting until [disconnect].
 */
@Singleton
@SuppressLint("MissingPermission")
class HeartRateMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val log: BleLog,
    private val knownDevices: KnownDeviceDao,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<HrSensorState>(HrSensorState.Disconnected)
    val state: StateFlow<HrSensorState> = _state.asStateFlow()

    private val _reading = MutableStateFlow<HrReading?>(null)
    val reading: StateFlow<HrReading?> = _reading.asStateFlow()

    private var job: Job? = null

    /** Latest valid bpm, or null if older than [maxAgeMs]. */
    fun currentBpm(maxAgeMs: Long = STALE_MS): Int? =
        _reading.value?.takeIf { System.currentTimeMillis() - it.atMs <= maxAgeMs }?.bpm

    fun connect(address: String, name: String?) {
        job?.cancel()
        val label = name ?: address
        job = scope.launch {
            var attempt = 0
            while (isActive) {
                _state.value = if (attempt == 0) HrSensorState.Connecting(label) else _state.value
                val reason = try {
                    session(address, label)
                    "Rozłączono"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.message ?: "Błąd"
                }
                attempt++
                _reading.value = null
                _state.value = HrSensorState.Reconnecting(label, reason)
                delay((2_000L * attempt).coerceAtMost(15_000))
            }
        }
    }

    /** Connects to the most recently used sensor, if any and not connected already. */
    suspend fun autoConnect() {
        if (job?.isActive == true) return
        knownDevices.lastAutoConnect(DeviceKind.HEART_RATE)?.let { connect(it.address, it.name) }
    }

    fun disconnect() {
        job?.cancel()
        job = null
        _reading.value = null
        _state.value = HrSensorState.Disconnected
    }

    suspend fun forget(address: String) {
        if ((_state.value as? HrSensorState.Connected)?.address == address) disconnect()
        knownDevices.forget(address)
    }

    private suspend fun session(address: String, label: String) {
        val adapter = context.getSystemService<BluetoothManager>()?.adapter ?: error("Brak Bluetooth")
        val conn = GattConnection(context, adapter.getRemoteDevice(address), log)
        try {
            conn.connect()
            if (!conn.hasCharacteristic(BleUuids.HEART_RATE_SERVICE, BleUuids.HEART_RATE_MEASUREMENT)) {
                error("To urządzenie nie udostępnia tętna (0x180D)")
            }
            val collector = scope.launch {
                conn.notifications.collect { n ->
                    if (n.characteristic != BleUuids.HEART_RATE_MEASUREMENT) return@collect
                    val m = HeartRateMeasurement.parse(n.value) ?: return@collect
                    if (m.isValid) _reading.value = HrReading(m.bpm, System.currentTimeMillis())
                }
            }
            try {
                conn.subscribe(BleUuids.HEART_RATE_SERVICE, BleUuids.HEART_RATE_MEASUREMENT)
                _state.value = HrSensorState.Connected(address, label)
                knownDevices.upsert(
                    KnownDeviceEntity(
                        address = address,
                        name = label,
                        kind = DeviceKind.HEART_RATE,
                        protocol = null,
                        treadmillId = null,
                        lastConnectedAtMs = System.currentTimeMillis(),
                    ),
                )
                conn.state.first { it is GattConnection.State.Disconnected }
            } finally {
                collector.cancel()
            }
        } finally {
            conn.close()
        }
    }

    companion object {
        const val STALE_MS = 5_000L
    }
}
