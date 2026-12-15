package pl.ciochu.treadcoach.ui.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.ciochu.treadcoach.ble.BleLog
import pl.ciochu.treadcoach.ble.BleLogEntry
import pl.ciochu.treadcoach.ble.gatt.GattCharacteristicInfo
import pl.ciochu.treadcoach.ble.gatt.GattServiceInfo
import pl.ciochu.treadcoach.ble.scanner.BleScanner
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.entity.DeviceKind
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.domain.model.live.CommandResult
import pl.ciochu.treadcoach.domain.model.live.DiscoveredDevice
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.protocol.hexToBytes
import pl.ciochu.treadcoach.protocol.toHex
import javax.inject.Inject

data class ScanUiState(
    val scanning: Boolean = false,
    val devices: List<DiscoveredDevice> = emptyList(),
    val showAll: Boolean = false,
    val message: String? = null,
) {
    val visibleDevices: List<DiscoveredDevice>
        get() = devices
            .filter { showAll || it.isLikelyTreadmill }
            .sortedWith(compareByDescending<DiscoveredDevice> { it.isLikelyTreadmill }.thenByDescending { it.rssi })
}

@HiltViewModel
class DiagnosticsViewModel @Inject constructor(
    private val scanner: BleScanner,
    private val treadmill: TreadmillManager,
    private val bleLog: BleLog,
    knownDevices: KnownDeviceDao,
) : ViewModel() {

    private val _scan = MutableStateFlow(ScanUiState())
    val scan: StateFlow<ScanUiState> = _scan.asStateFlow()

    val connection: StateFlow<TreadmillConnection> = treadmill.connection
    val liveData: StateFlow<TreadmillLiveData> = treadmill.liveData
    val capabilities: StateFlow<TreadmillCapabilities?> = treadmill.capabilities
    val services: StateFlow<List<GattServiceInfo>> = treadmill.services
    val targetSpeed: StateFlow<Double?> = treadmill.targetSpeedKmh
    val log: StateFlow<List<BleLogEntry>> = bleLog.entries

    val lastTreadmill: StateFlow<KnownDeviceEntity?> = knownDevices.observe(DeviceKind.TREADMILL)
        .map { it.firstOrNull() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private var scanJob: Job? = null

    fun toggleScan() {
        if (scanJob?.isActive == true) stopScan() else startScan()
    }

    private fun startScan() {
        _scan.update { it.copy(scanning = true, devices = emptyList(), message = null) }
        scanJob = viewModelScope.launch {
            withTimeoutOrNull(SCAN_TIMEOUT_MS) {
                scanner.scan()
                    .catch { e -> _scan.update { it.copy(message = e.message) } }
                    .collect { d ->
                        _scan.update { s ->
                            s.copy(devices = s.devices.filterNot { it.address == d.address } + d)
                        }
                    }
            }
            _scan.update { it.copy(scanning = false) }
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        _scan.update { it.copy(scanning = false) }
    }

    fun setShowAll(value: Boolean) = _scan.update { it.copy(showAll = value) }

    fun connect(address: String, name: String?) {
        stopScan()
        treadmill.connect(address, name)
    }

    fun disconnect() = treadmill.disconnect()

    fun start() = command { treadmill.start() }
    fun pause() = command { treadmill.pause() }
    fun stopNow() = command { treadmill.stop() }
    fun stopGently() = command { treadmill.rampDownAndStop() }
    fun changeSpeed(delta: Double) = command { treadmill.changeSpeedBy(delta) }
    fun setSpeed(kmh: Double) = command { treadmill.setSpeed(kmh) }
    fun setIncline(percent: Double) = command { treadmill.setIncline(percent) }

    fun read(c: GattCharacteristicInfo) = viewModelScope.launch {
        treadmill.readRaw(c)
            .onSuccess { v -> toast("${c.uuid.toString().take(8)}: ${v.toHex()}") }
            .onFailure { toast(it.message) }
    }

    fun subscribe(c: GattCharacteristicInfo) = viewModelScope.launch {
        treadmill.subscribeRaw(c).onFailure { toast(it.message) }
    }

    fun write(c: GattCharacteristicInfo, hex: String) = viewModelScope.launch {
        val bytes = runCatching { hex.hexToBytes() }.getOrElse {
            toast("Niepoprawny HEX: ${it.message}")
            return@launch
        }
        treadmill.writeRaw(c, bytes).onFailure { toast(it.message) }
    }

    fun clearLog() = bleLog.clear()

    fun consumeMessage() = _scan.update { it.copy(message = null) }

    private fun command(block: suspend () -> CommandResult) = viewModelScope.launch {
        val r = block()
        if (!r.isSuccess) toast(r.describe())
    }

    private fun toast(text: String?) = _scan.update { it.copy(message = text ?: "Błąd") }

    override fun onCleared() {
        scanJob?.cancel()
    }

    private companion object {
        const val SCAN_TIMEOUT_MS = 20_000L
    }
}

fun CommandResult.describe(): String = when (this) {
    CommandResult.Success -> "OK"
    CommandResult.NotConnected -> "Brak połączenia z bieżnią"
    is CommandResult.Rejected -> "Bieżnia odrzuciła: $reason"
    is CommandResult.Failed -> "Błąd: $reason"
}
