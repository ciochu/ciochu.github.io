package pl.ciochu.treadcoach.ble.footpod

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.ciochu.treadcoach.ble.BleLog
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.protocol.BleUuids
import pl.ciochu.treadcoach.protocol.rsc.RscMeasurement
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed interface FootPodState {
    data object Off : FootPodState
    data object Starting : FootPodState

    /** Advertising; [subscribers] watches are receiving data. */
    data class Active(val connected: List<String>, val subscribers: Int) : FootPodState
    data class Failed(val reason: String) : FootPodState
}

/**
 * Virtual Running Speed and Cadence sensor (0x1814). A Garmin watch pairs it as
 * a foot pod and records the belt speed and distance instead of guessing them
 * from wrist motion. The phone keeps its central link to the treadmill; Android
 * allows a GATT server and client at the same time.
 *
 * Speed comes from [speedKmh] once per second; the total distance is
 * integrated here so it only ever grows (watches dislike resets).
 */
@Singleton
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT/ADVERTISE checked by PermissionGate
class RscFootPodServer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val log: BleLog,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<FootPodState>(FootPodState.Off)
    val state: StateFlow<FootPodState> = _state.asStateFlow()

    private var server: BluetoothGattServer? = null
    private var measurement: BluetoothGattCharacteristic? = null
    private var ticker: Job? = null
    private var serviceAdded: CompletableDeferred<Int>? = null

    private val connected = ConcurrentHashMap<String, BluetoothDevice>()
    private val subscribed = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var totalDistanceM = 0.0

    val isRunning: Boolean get() = _state.value !is FootPodState.Off && _state.value !is FootPodState.Failed

    /** Starts serving; [speedKmh] is sampled once per second. */
    fun start(speedKmh: () -> Double) {
        if (isRunning) return
        _state.value = FootPodState.Starting
        scope.launch {
            val error = runCatching { open() }.exceptionOrNull()
            if (error != null) {
                log.info("RSC", "Foot pod: ${error.message}")
                stop()
                _state.value = FootPodState.Failed(error.message ?: "Błąd")
                return@launch
            }
            ticker = scope.launch {
                var last = System.nanoTime()
                while (isActive) {
                    delay(1000)
                    val now = System.nanoTime()
                    val kmh = speedKmh().coerceAtLeast(0.0)
                    totalDistanceM += kmh / 3.6 * (now - last) / 1e9
                    last = now
                    notifyAll(RscMeasurement.fromTreadmill(kmh, totalDistanceM / 1000.0).encode())
                }
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        val adapter = context.getSystemService<BluetoothManager>()?.adapter
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
        server?.let { s ->
            connected.values.forEach { runCatching { s.cancelConnection(it) } }
            runCatching { s.close() }
        }
        server = null
        measurement = null
        connected.clear()
        subscribed.clear()
        if (_state.value !is FootPodState.Failed) _state.value = FootPodState.Off
    }

    private suspend fun open() {
        val manager = context.getSystemService<BluetoothManager>() ?: error("Brak Bluetooth")
        val adapter = manager.adapter ?: error("Brak Bluetooth")
        if (!adapter.isEnabled) error("Bluetooth jest wyłączony")
        val advertiser = adapter.bluetoothLeAdvertiser
            ?: error("Ten telefon nie obsługuje rozgłaszania BLE (peripheral)")

        val added = CompletableDeferred<Int>().also { serviceAdded = it }
        val gattServer = manager.openGattServer(context, callback) ?: error("Nie można otworzyć serwera GATT")
        server = gattServer

        val service = BluetoothGattService(BleUuids.RSC_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val meas = BluetoothGattCharacteristic(
            BleUuids.RSC_MEASUREMENT,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            0,
        ).apply {
            addDescriptor(
                BluetoothGattDescriptor(
                    BleUuids.CCCD,
                    BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
                ),
            )
        }
        service.addCharacteristic(meas)
        service.addCharacteristic(
            BluetoothGattCharacteristic(BleUuids.RSC_FEATURE, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ),
        )
        service.addCharacteristic(
            BluetoothGattCharacteristic(BleUuids.SENSOR_LOCATION, BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ),
        )
        measurement = meas
        if (!gattServer.addService(service)) error("Nie można dodać usługi RSC")
        val status = withTimeoutOrNull(5_000) { added.await() } ?: error("Brak potwierdzenia usługi RSC")
        if (status != BluetoothGatt.GATT_SUCCESS) error("Dodanie usługi RSC: status $status")

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(BleUuids.RSC_SERVICE))
            .build()
        val withName = AdvertiseData.Builder().setIncludeDeviceName(true).build()
        // The Bluetooth controller often refuses to advertise while it is busy
        // connecting (treadmill, HR scan), with "internal error". Retry a few
        // times with gentler settings; the name in the scan response is optional.
        val attempts = listOf(
            Triple(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY, AdvertiseSettings.ADVERTISE_TX_POWER_HIGH, withName),
            Triple(AdvertiseSettings.ADVERTISE_MODE_BALANCED, AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM, null),
            Triple(AdvertiseSettings.ADVERTISE_MODE_BALANCED, AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM, null),
            Triple(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER, AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM, null),
        )
        var result: Int? = null
        for ((i, a) in attempts.withIndex()) {
            if (i > 0) delay(RETRY_DELAY_MS * i)
            runCatching { advertiser.stopAdvertising(advertiseCallback) }
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(a.first)
                .setTxPowerLevel(a.second)
                .setConnectable(true)
                .setTimeout(0)
                .build()
            result = advertise(advertiser, settings, data, a.third)
            if (result == null || result == AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED) break
            log.info("RSC", "Rozgłaszanie, próba ${i + 1}: ${describe(result)}")
        }
        if (result != null) error(describe(result))
        log.info("RSC", "Foot pod rozgłasza usługę 0x1814")
        publish()
    }

    private var advertiseResult: CompletableDeferred<Int?>? = null

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            advertiseResult?.complete(null)
        }

        override fun onStartFailure(errorCode: Int) {
            advertiseResult?.complete(errorCode)
        }
    }

    /** Returns null on success, else the AdvertiseCallback error code. */
    private suspend fun advertise(
        advertiser: android.bluetooth.le.BluetoothLeAdvertiser,
        settings: AdvertiseSettings,
        data: AdvertiseData,
        scanResponse: AdvertiseData?,
    ): Int? {
        val d = CompletableDeferred<Int?>().also { advertiseResult = it }
        if (scanResponse != null) {
            advertiser.startAdvertising(settings, data, scanResponse, advertiseCallback)
        } else {
            advertiser.startAdvertising(settings, data, advertiseCallback)
        }
        return withTimeoutOrNull(5_000) { d.await() } ?: NO_ANSWER
    }

    private fun describe(code: Int): String = when (code) {
        AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> "Za długie dane rozgłoszenia (kod 1)"
        AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS ->
            "Telefon rozgłasza już za dużo usług BLE – zamknij inne aplikacje Bluetooth (kod 2)"
        AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "Rozgłaszanie już działa (kod 3)"
        AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR ->
            "Bluetooth telefonu odrzucił rozgłaszanie (kod 4). Wyłącz i włącz przełącznik; jeśli nie pomoże – wyłącz i włącz Bluetooth"
        AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "Ten telefon nie obsługuje trybu czujnika BLE (kod 5)"
        NO_ANSWER -> "Bluetooth nie odpowiedział na prośbę o rozgłaszanie"
        else -> "Rozgłaszanie nie powiodło się (kod $code)"
    }

    private companion object {
        const val NO_ANSWER = -1
        const val RETRY_DELAY_MS = 1_500L
    }

    private fun publish() {
        if (!isRunning) return
        _state.value = FootPodState.Active(
            connected = connected.values.map { d -> runCatching { d.name }.getOrNull() ?: d.address },
            subscribers = subscribed.size,
        )
    }

    private fun notifyAll(value: ByteArray) {
        val s = server ?: return
        val c = measurement ?: return
        for (address in subscribed) {
            val device = connected[address] ?: continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                s.notifyCharacteristicChanged(device, c, false, value)
            } else {
                @Suppress("DEPRECATION")
                c.value = value
                @Suppress("DEPRECATION")
                s.notifyCharacteristicChanged(device, c, false)
            }
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            serviceAdded?.complete(status)
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected[device.address] = device
                log.info("RSC", "Zegarek połączony: ${device.address}")
            } else {
                connected.remove(device.address)
                subscribed.remove(device.address)
                log.info("RSC", "Zegarek rozłączony: ${device.address}")
            }
            publish()
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, c: BluetoothGattCharacteristic) {
            val value = when (c.uuid) {
                BleUuids.RSC_FEATURE -> RscMeasurement.FEATURE
                BleUuids.SENSOR_LOCATION -> RscMeasurement.SENSOR_LOCATION_TOP_OF_SHOE
                else -> null
            }
            val s = server ?: return
            if (value == null) {
                s.sendResponse(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null)
            } else if (offset > value.size) {
                s.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
            } else {
                s.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value.copyOfRange(offset, value.size))
            }
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, d: BluetoothGattDescriptor) {
            val value = if (device.address in subscribed) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            }
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            d: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?,
        ) {
            val ok = d.uuid == BleUuids.CCCD && value != null && value.size == 2
            if (ok) {
                if (value!![0].toInt() and 0x01 != 0) subscribed += device.address else subscribed -= device.address
                log.info("RSC", "Subskrypcja ${device.address}: ${device.address in subscribed}")
                publish()
            }
            if (responseNeeded) {
                server?.sendResponse(device, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null)
            }
        }
    }
}
