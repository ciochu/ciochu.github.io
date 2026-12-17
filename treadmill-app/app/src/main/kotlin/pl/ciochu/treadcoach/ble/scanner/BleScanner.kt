package pl.ciochu.treadcoach.ble.scanner

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.os.ParcelUuid
import android.bluetooth.le.ScanSettings
import android.content.Context
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import pl.ciochu.treadcoach.domain.model.live.DiscoveredDevice
import pl.ciochu.treadcoach.protocol.TreadmillDetector
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

class BleScanException(message: String) : Exception(message)

/**
 * Foreground BLE scan without hardware filters: the Corciano Giro module does
 * not advertise FTMS (0x1826), so a UUID filter would hide it. Results are
 * classified in software instead (TreadmillDetector).
 *
 * Callers must hold BLUETOOTH_SCAN (API 31+) or ACCESS_FINE_LOCATION (API ≤ 30);
 * PermissionGate guarantees that before any screen can start a scan.
 */
@Singleton
class BleScanner @Inject constructor(@ApplicationContext private val context: Context) {

    /** Scan for every device (treadmills often do not advertise their service). */
    fun scan(): Flow<DiscoveredDevice> = scan(null)

    /** Scan for devices advertising [service] (e.g. heart-rate sensors, which always do). */
    fun scanForService(service: UUID): Flow<DiscoveredDevice> = scan(service)

    @SuppressLint("MissingPermission")
    private fun scan(service: UUID?): Flow<DiscoveredDevice> = callbackFlow {
        val scanner = context.getSystemService<BluetoothManager>()?.adapter?.bluetoothLeScanner
            ?: throw BleScanException("Bluetooth jest wyłączony")

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.toDiscovered())
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { trySend(it.toDiscovered()) }
            }

            override fun onScanFailed(errorCode: Int) {
                close(BleScanException("Skanowanie nie powiodło się (kod $errorCode)"))
            }
        }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        val filters = service?.let { listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build()) }
        scanner.startScan(filters, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    @SuppressLint("MissingPermission")
    private fun ScanResult.toDiscovered(): DiscoveredDevice {
        val uuids = scanRecord?.serviceUuids.orEmpty().map { it.uuid }
        val name = scanRecord?.deviceName ?: runCatching { device.name }.getOrNull()
        val verdict = TreadmillDetector.fromAdvertisement(name, uuids)
        return DiscoveredDevice(
            address = device.address,
            name = name,
            rssi = rssi,
            protocols = verdict.protocols,
            isLikelyTreadmill = verdict.isLikelyTreadmill,
        )
    }
}
