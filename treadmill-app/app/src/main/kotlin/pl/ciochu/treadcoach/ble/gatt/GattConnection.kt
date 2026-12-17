package pl.ciochu.treadcoach.ble.gatt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import pl.ciochu.treadcoach.ble.BleLog
import pl.ciochu.treadcoach.protocol.BleUuids
import pl.ciochu.treadcoach.protocol.shortName
import pl.ciochu.treadcoach.protocol.toHex
import java.util.UUID

class GattException(message: String) : Exception(message)

/** A value pushed by the peripheral (notification or indication). */
class GattNotification(val characteristic: UUID, val value: ByteArray)

/** Snapshot of the discovered GATT table, for the diagnostics screen. */
data class GattServiceInfo(val uuid: UUID, val characteristics: List<GattCharacteristicInfo>)

data class GattCharacteristicInfo(val serviceUuid: UUID, val uuid: UUID, val properties: Int) {
    val canRead get() = properties and BluetoothGattCharacteristic.PROPERTY_READ != 0
    val canWrite get() = properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
    val canWriteNoResponse get() = properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
    val canNotify get() = properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
    val canIndicate get() = properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0

    val propertyNames: List<String>
        get() = buildList {
            if (canRead) add("READ")
            if (canWrite) add("WRITE")
            if (canWriteNoResponse) add("WRITE_NR")
            if (canNotify) add("NOTIFY")
            if (canIndicate) add("INDICATE")
        }
}

/**
 * Coroutine wrapper around one BluetoothGatt.
 *
 * Android allows only one outstanding GATT operation per connection; issuing a
 * second before the first callback silently drops it. Every read/write/
 * descriptor write therefore goes through [opMutex] and waits for its callback
 * (with a timeout) before the next one starts.
 *
 * Permissions (BLUETOOTH_CONNECT) are checked by PermissionGate before any
 * connection is attempted, hence the class-wide MissingPermission suppression.
 */
@SuppressLint("MissingPermission")
class GattConnection(
    private val context: Context,
    private val device: BluetoothDevice,
    private val log: BleLog,
) {
    sealed interface State {
        data object Connecting : State
        data object Connected : State
        data class Disconnected(val status: Int) : State
    }

    private val _state = MutableStateFlow<State>(State.Connecting)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<GattNotification>(extraBufferCapacity = 128)
    val notifications: SharedFlow<GattNotification> = _notifications.asSharedFlow()

    private var gatt: BluetoothGatt? = null
    private val opMutex = Mutex()

    @Volatile private var pending: CompletableDeferred<OpResult>? = null
    @Volatile private var servicesDiscovered: CompletableDeferred<Int>? = null

    private class OpResult(val status: Int, val value: ByteArray?)

    val address: String get() = device.address

    /** Connects and discovers services. Throws [GattException] on failure or timeout. */
    suspend fun connect(timeoutMs: Long = 15_000) {
        log.info(device.address, "Łączenie…")
        val discovered = CompletableDeferred<Int>().also { servicesDiscovered = it }
        // Deprecated in API 37 but the only variant available down to minSdk 26.
        @Suppress("DEPRECATION")
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        try {
            withTimeout(timeoutMs) {
                val s = state.first { it !is State.Connecting }
                if (s is State.Disconnected) throw GattException("Połączenie odrzucone (status ${s.status})")
                gatt?.discoverServices() ?: throw GattException("Brak obiektu GATT")
                val status = discovered.await()
                if (status != BluetoothGatt.GATT_SUCCESS) throw GattException("Odkrywanie usług nie powiodło się ($status)")
            }
        } catch (e: TimeoutCancellationException) {
            close()
            throw GattException("Przekroczono czas łączenia")
        } catch (e: GattException) {
            close()
            throw e
        }
        log.info(device.address, "Połączono, usług: ${gatt?.services?.size ?: 0}")
    }

    fun services(): List<GattServiceInfo> = gatt?.services.orEmpty().map { s ->
        GattServiceInfo(s.uuid, s.characteristics.map { GattCharacteristicInfo(s.uuid, it.uuid, it.properties) })
    }

    /** service UUID → characteristic UUIDs, for protocol detection. */
    fun characteristicMap(): Map<UUID, Set<UUID>> =
        gatt?.services.orEmpty().associate { s -> s.uuid to s.characteristics.map { it.uuid }.toSet() }

    fun hasCharacteristic(service: UUID, characteristic: UUID): Boolean =
        gatt?.getService(service)?.getCharacteristic(characteristic) != null

    suspend fun read(service: UUID, characteristic: UUID): ByteArray {
        val c = find(service, characteristic)
        val result = runOp("READ ${characteristic.shortName()}") { gatt!!.readCharacteristic(c) }
        val value = result.value ?: ByteArray(0)
        log.rx(characteristic.shortName(), value.toHex())
        return value
    }

    suspend fun write(service: UUID, characteristic: UUID, value: ByteArray, withResponse: Boolean = true) {
        val c = find(service, characteristic)
        val type = if (withResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        log.tx(characteristic.shortName(), value.toHex())
        runOp("WRITE ${characteristic.shortName()}") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt!!.writeCharacteristic(c, value, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = type
                @Suppress("DEPRECATION")
                c.value = value
                @Suppress("DEPRECATION")
                gatt!!.writeCharacteristic(c)
            }
        }
    }

    /** Enables notifications or indications (whichever the characteristic supports, indications preferred). */
    suspend fun subscribe(service: UUID, characteristic: UUID) {
        val c = find(service, characteristic)
        val g = gatt ?: throw GattException("Brak połączenia")
        if (!g.setCharacteristicNotification(c, true)) throw GattException("setCharacteristicNotification odrzucone")
        val cccd = c.getDescriptor(BleUuids.CCCD) ?: throw GattException("Brak CCCD dla ${characteristic.shortName()}")
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        runOp("SUBSCRIBE ${characteristic.shortName()}") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }
        log.info(characteristic.shortName(), "Subskrypcja włączona")
    }

    fun close() {
        pending?.completeExceptionally(GattException("Rozłączono"))
        gatt?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
        gatt = null
        if (_state.value !is State.Disconnected) _state.value = State.Disconnected(0)
    }

    private fun find(service: UUID, characteristic: UUID): BluetoothGattCharacteristic =
        gatt?.getService(service)?.getCharacteristic(characteristic)
            ?: throw GattException("Brak charakterystyki ${characteristic.shortName()}")

    private suspend fun runOp(name: String, timeoutMs: Long = 5_000, start: () -> Boolean): OpResult =
        opMutex.withLock {
            if (_state.value != State.Connected) throw GattException("$name: brak połączenia")
            val deferred = CompletableDeferred<OpResult>()
            pending = deferred
            try {
                if (!start()) throw GattException("$name: operacja nie wystartowała")
                val result = try {
                    withTimeout(timeoutMs) { deferred.await() }
                } catch (e: TimeoutCancellationException) {
                    throw GattException("$name: brak odpowiedzi")
                }
                if (result.status != BluetoothGatt.GATT_SUCCESS) throw GattException("$name: status ${result.status}")
                result
            } finally {
                pending = null
            }
        }

    private fun completeOp(status: Int, value: ByteArray? = null) {
        pending?.complete(OpResult(status, value))
    }

    private fun emit(characteristic: UUID, value: ByteArray) {
        log.rx(characteristic.shortName(), value.toHex())
        _notifications.tryEmit(GattNotification(characteristic, value))
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> _state.value = State.Connected
                BluetoothProfile.STATE_DISCONNECTED -> {
                    log.info(device.address, "Rozłączono (status $status)")
                    _state.value = State.Disconnected(status)
                    pending?.completeExceptionally(GattException("Rozłączono"))
                    servicesDiscovered?.complete(-1)
                    runCatching { g.close() }
                    if (gatt === g) gatt = null
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            servicesDiscovered?.complete(status)
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            completeOp(status, value)
        }

        @Deprecated("API < 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) completeOp(status, c.value?.copyOf())
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            completeOp(status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            completeOp(status)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            emit(c.uuid, value)
        }

        @Deprecated("API < 33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) emit(c.uuid, c.value?.copyOf() ?: ByteArray(0))
        }
    }
}
