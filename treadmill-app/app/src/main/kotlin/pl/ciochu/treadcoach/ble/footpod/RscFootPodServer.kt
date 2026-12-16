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
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.BluetoothLeAdvertiser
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
    /** Asking the phone to advertise; [attempt] of [attempts]. */
    data class Starting(val attempt: Int, val attempts: Int) : FootPodState

    /**
     * Advertising. [watches] receive data; [pending] connected and talk to the
     * RSC service but have not subscribed yet. Other links of the phone
     * (the treadmill, tags) are not listed.
     */
    data class Active(val watches: List<String>, val pending: List<String>, val speedKmh: Double) : FootPodState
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

    @Volatile private var currentKmh = 0.0
    private var lastSpeed: (() -> Double)? = null

    /** Devices that used the RSC service (read a value, wrote the CCCD): watches, not other links. */
    private val usedService = ConcurrentHashMap.newKeySet<String>()

    /** "Try again" button. */
    fun restart() {
        val speed = lastSpeed ?: return
        stop()
        _state.value = FootPodState.Off
        start(speed)
    }

    val isRunning: Boolean get() = _state.value !is FootPodState.Off && _state.value !is FootPodState.Failed

    /** Starts serving; [speedKmh] is sampled once per second. */
    fun start(speedKmh: () -> Double) {
        if (isRunning) return
        lastSpeed = speedKmh
        _state.value = FootPodState.Starting(1, ATTEMPTS)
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
                    currentKmh = kmh
                    notifyAll(RscMeasurement.fromTreadmill(kmh, totalDistanceM / 1000.0).encode())
                    publish()
                }
            }
        }
    }

    fun stop() {
        ticker?.cancel()
        ticker = null
        val adapter = context.getSystemService<BluetoothManager>()?.adapter
        stopAdvertising(adapter?.bluetoothLeAdvertiser)
        server?.let { s ->
            connected.values.forEach { runCatching { s.cancelConnection(it) } }
            runCatching { s.close() }
        }
        server = null
        measurement = null
        connected.clear()
        subscribed.clear()
        usedService.clear()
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
        // Samsung and other phones sometimes never answer the old startAdvertising()
        // while the controller is busy (treadmill link, HR scan). The AdvertisingSet API
        // (Android 8+) is more reliable; try it first, with growing pauses, then the old one.
        var result: Int? = NO_ANSWER
        for (i in 0 until ATTEMPTS) {
            if (i > 0) delay(RETRY_DELAY_MS * i)
            _state.value = FootPodState.Starting(i + 1, ATTEMPTS)
            result = if (i < ATTEMPTS - 1) {
                advertiseSet(advertiser, data, intervalFor(i))
            } else {
                advertiseLegacy(advertiser, data)
            }
            log.info("RSC", "Rozgłaszanie, próba ${i + 1}/$ATTEMPTS: ${result?.let(::describe) ?: "OK"}")
            if (result == null || result == AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED) break
        }
        if (result != null) error(describe(result))
        log.info("RSC", "Foot pod rozgłasza usługę 0x1814")
        publish()
    }

    private var advertisingSet: AdvertisingSetCallback? = null
    private var legacyCallback: AdvertiseCallback? = null

    private fun intervalFor(attempt: Int) = when (attempt) {
        0 -> AdvertisingSetParameters.INTERVAL_LOW
        else -> AdvertisingSetParameters.INTERVAL_MEDIUM
    }

    /** Returns null on success, else an AdvertiseCallback error code or [NO_ANSWER]. */
    private suspend fun advertiseSet(advertiser: BluetoothLeAdvertiser, data: AdvertiseData, interval: Int): Int? {
        stopAdvertising(advertiser)
        val result = CompletableDeferred<Int?>()
        val cb = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
                result.complete(if (status == ADVERTISE_SUCCESS) null else status)
            }
        }
        advertisingSet = cb
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true) // older watches only scan legacy advertisements
            .setConnectable(true)
            .setScannable(true)
            .setInterval(interval)
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_MEDIUM)
            .build()
        runCatching { advertiser.startAdvertisingSet(params, data, null, null, null, cb) }
            .onFailure { return AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR }
        return withTimeoutOrNull(ANSWER_TIMEOUT_MS) { result.await() } ?: NO_ANSWER
    }

    private suspend fun advertiseLegacy(advertiser: BluetoothLeAdvertiser, data: AdvertiseData): Int? {
        stopAdvertising(advertiser)
        val result = CompletableDeferred<Int?>()
        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                result.complete(null)
            }

            override fun onStartFailure(errorCode: Int) {
                result.complete(errorCode)
            }
        }
        legacyCallback = cb
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        runCatching { advertiser.startAdvertising(settings, data, cb) }
            .onFailure { return AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR }
        return withTimeoutOrNull(ANSWER_TIMEOUT_MS) { result.await() } ?: NO_ANSWER
    }

    private fun stopAdvertising(advertiser: BluetoothLeAdvertiser?) {
        advertisingSet?.let { cb -> runCatching { advertiser?.stopAdvertisingSet(cb) } }
        legacyCallback?.let { cb -> runCatching { advertiser?.stopAdvertising(cb) } }
        advertisingSet = null
        legacyCallback = null
    }

    private fun describe(code: Int): String = when (code) {
        AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> "Za długie dane rozgłoszenia (kod 1)"
        AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS ->
            "Telefon rozgłasza już za dużo usług BLE – zamknij inne aplikacje Bluetooth (kod 2)"
        AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "Rozgłaszanie już działa (kod 3)"
        AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR ->
            "Bluetooth telefonu odrzucił rozgłaszanie (kod 4). Wyłącz i włącz przełącznik; jeśli nie pomoże – wyłącz i włącz Bluetooth"
        AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "Ten telefon nie obsługuje trybu czujnika BLE (kod 5)"
        NO_ANSWER -> "Bluetooth telefonu nie odpowiedział na prośbę o rozgłaszanie. Wyłącz i włącz Bluetooth w telefonie, potem ten przełącznik"
        else -> "Rozgłaszanie nie powiodło się (kod $code)"
    }

    private companion object {
        const val NO_ANSWER = -1
        const val RETRY_DELAY_MS = 1_500L
        const val ATTEMPTS = 3
        const val ANSWER_TIMEOUT_MS = 10_000L
    }

    private fun publish() {
        if (!isRunning) return
        fun name(a: String) = connected[a]?.let { d -> runCatching { d.name }.getOrNull() } ?: a
        _state.value = FootPodState.Active(
            watches = subscribed.filter { connected.containsKey(it) }.map(::name),
            pending = usedService.filter { connected.containsKey(it) && it !in subscribed }.map(::name),
            speedKmh = currentKmh,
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

    private fun markUsed(device: BluetoothDevice) {
        if (usedService.add(device.address)) publish()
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
                usedService.remove(device.address)
                log.info("RSC", "Zegarek rozłączony: ${device.address}")
            }
            publish()
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, c: BluetoothGattCharacteristic) {
            markUsed(device)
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
            markUsed(device)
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
            markUsed(device)
            val ok = d.uuid == BleUuids.CCCD && value != null && value.size == 2
            if (ok) {
                if (value[0].toInt() and 0x01 != 0) subscribed += device.address else subscribed -= device.address
                log.info("RSC", "Subskrypcja ${device.address}: ${device.address in subscribed}")
                publish()
            }
            if (responseNeeded) {
                server?.sendResponse(device, requestId, if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null)
            }
        }
    }
}
