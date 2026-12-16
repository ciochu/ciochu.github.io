package pl.ciochu.treadcoach.ble.treadmill

import pl.ciochu.treadcoach.domain.model.live.MachineEvent
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pl.ciochu.treadcoach.ble.BleLog
import pl.ciochu.treadcoach.ble.gatt.GattCharacteristicInfo
import pl.ciochu.treadcoach.ble.gatt.GattConnection
import pl.ciochu.treadcoach.ble.gatt.GattException
import pl.ciochu.treadcoach.ble.gatt.GattServiceInfo
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.entity.DeviceKind
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.live.CommandResult
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.live.TreadmillController
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.protocol.TreadmillDetector
import pl.ciochu.treadcoach.service.WorkoutSessionService
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the single treadmill connection for the whole app. Lives in the
 * application scope, so the link survives screen changes; the foreground
 * service is started while connected so it also survives the screen turning off.
 *
 * Every speed sent to the machine is clamped to the range it reported
 * (FTMS 0x2AD4) and rounded to its increment.
 */
@Singleton
class TreadmillManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val log: BleLog,
    private val knownDevices: KnownDeviceDao,
    @ApplicationScope private val scope: CoroutineScope,
) : TreadmillController {

    private val _connection = MutableStateFlow<TreadmillConnection>(TreadmillConnection.Disconnected)
    override val connection: StateFlow<TreadmillConnection> = _connection.asStateFlow()

    private val _liveData = MutableStateFlow(TreadmillLiveData())
    override val liveData: StateFlow<TreadmillLiveData> = _liveData.asStateFlow()

    private val _capabilities = MutableStateFlow<TreadmillCapabilities?>(null)
    override val capabilities: StateFlow<TreadmillCapabilities?> = _capabilities.asStateFlow()

    private val _services = MutableStateFlow<List<GattServiceInfo>>(emptyList())
    val services: StateFlow<List<GattServiceInfo>> = _services.asStateFlow()

    /** Last speed the machine accepted; base for +/- so taps don't depend on notification lag. */
    private val _targetSpeedKmh = MutableStateFlow<Double?>(null)
    val targetSpeedKmh: StateFlow<Double?> = _targetSpeedKmh.asStateFlow()

    private val _machineEvents = MutableSharedFlow<MachineEvent>(extraBufferCapacity = 8)
    override val machineEvents: Flow<MachineEvent> = _machineEvents.asSharedFlow()

    private var session: Job? = null
    private var gatt: GattConnection? = null
    private var client: TreadmillClient? = null
    private val commandMutex = Mutex()

    /** True after the user pressed Disconnect: auto-connect stays off until they connect again. */
    @Volatile
    var userDisconnected = false
        private set

    fun connect(address: String, name: String?) {
        userDisconnected = false
        disconnect()
        session = scope.launch { runSession(address, name) }
    }

    /** Disconnect button: also stops auto-connect from reconnecting. */
    fun disconnectByUser() {
        userDisconnected = true
        disconnect()
        _connection.value = TreadmillConnection.Disconnected
    }

    fun disconnect() {
        session?.cancel()
        session = null
        teardown()
        if (_connection.value !is TreadmillConnection.Failed) _connection.value = TreadmillConnection.Disconnected
    }

    private suspend fun runSession(address: String, name: String?) {
        _connection.value = TreadmillConnection.Connecting(address)
        _liveData.value = TreadmillLiveData()
        try {
            val adapter = context.getSystemService<BluetoothManager>()?.adapter
                ?: throw GattException("Bluetooth niedostępny")
            val conn = connectWithRetry { GattConnection(context, adapter.getRemoteDevice(address), log) }
            gatt = conn
            _services.value = conn.services()

            val map = conn.characteristicMap()
            val protocol = TreadmillDetector.fromGatt(map)
                ?: throw GattException("To urządzenie nie ma usługi FTMS ani FitShow")
            log.info(address, "Protokół: $protocol")

            var c = createClient(protocol, conn)
            var caps = c.setup()
            if (protocol == TreadmillProtocol.FTMS && !caps.canControl && TreadmillDetector.canFallBackToFitShow(map)) {
                log.info(address, "FTMS odmówił sterowania, przełączam na FitShow")
                c.release()
                c = createClient(TreadmillProtocol.FITSHOW, conn)
                caps = c.setup()
            }
            client = c
            _capabilities.value = caps
            _connection.value = TreadmillConnection.Connected(address, name, caps.protocol, caps.canControl)
            remember(address, name, caps.protocol)
            WorkoutSessionService.start(context)

            val collector = scope.launch { c.liveData.collect { _liveData.value = it } }
            val events = scope.launch {
                c.machineEvents.collect {
                    log.info(address, "Bieżnia: $it")
                    _machineEvents.tryEmit(it)
                }
            }
            try {
                conn.state.first { it is GattConnection.State.Disconnected }
            } finally {
                collector.cancel()
                events.cancel()
            }
            _connection.value = TreadmillConnection.Failed("Utracono połączenie z bieżnią")
            log.error(address, "Utracono połączenie")
            teardown()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error(address, e.message ?: e.toString())
            _connection.value = TreadmillConnection.Failed(e.message ?: "Błąd połączenia")
            teardown()
        }
    }

    /** Android often fails the first connect with status 133; a short pause and retry usually fixes it. */
    private suspend fun connectWithRetry(factory: () -> GattConnection): GattConnection {
        var last: Exception? = null
        repeat(CONNECT_ATTEMPTS) { attempt ->
            val conn = factory()
            try {
                conn.connect()
                return conn
            } catch (e: GattException) {
                last = e
                conn.close()
                log.error("connect", "Próba ${attempt + 1}/$CONNECT_ATTEMPTS: ${e.message}")
                delay(RETRY_DELAY_MS)
            }
        }
        throw last ?: GattException("Nie udało się połączyć")
    }

    private fun createClient(protocol: TreadmillProtocol, conn: GattConnection): TreadmillClient = when (protocol) {
        TreadmillProtocol.FTMS -> FtmsTreadmillClient(conn, log)
        TreadmillProtocol.FITSHOW -> FitShowTreadmillClient(conn, scope)
    }

    private fun teardown() {
        client?.release()
        client = null
        gatt?.close()
        gatt = null
        _capabilities.value = null
        _targetSpeedKmh.value = null
        _services.value = emptyList()
    }

    private suspend fun remember(address: String, name: String?, protocol: TreadmillProtocol) {
        runCatching {
            knownDevices.upsert(
                KnownDeviceEntity(
                    address = address,
                    name = name,
                    kind = DeviceKind.TREADMILL,
                    protocol = protocol.name,
                    treadmillId = null,
                    lastConnectedAtMs = System.currentTimeMillis(),
                ),
            )
        }
    }

    // ---------------- commands ----------------

    override suspend fun start() = run("Start") { it.start() }

    override suspend fun setSpeed(kmh: Double): CommandResult {
        val target = normalizeSpeed(kmh) ?: return CommandResult.NotConnected
        return run("Prędkość %.1f".format(target)) { it.setSpeed(target) }
            .also { if (it.isSuccess) _targetSpeedKmh.value = target }
    }

    /** +/- buttons. */
    suspend fun changeSpeedBy(deltaKmh: Double): CommandResult {
        val base = _targetSpeedKmh.value ?: _liveData.value.speedKmh
        return setSpeed(base + deltaKmh)
    }

    override suspend fun setIncline(percent: Double): CommandResult {
        val range = _capabilities.value?.inclineRange ?: return CommandResult.Rejected("Bieżnia nie obsługuje nachylenia")
        return run("Nachylenie %.1f".format(percent)) { it.setIncline(percent.coerceIn(range)) }
    }

    override suspend fun pause() = run("Pauza") { it.pause() }

    override suspend fun stop() = run("Stop") { it.stop() }.also { if (it.isSuccess) _targetSpeedKmh.value = null }

    /** Clamps to the reported range and rounds to its increment (no float noise like 8.299999). */
    fun normalizeSpeed(kmh: Double): Double? {
        val caps = _capabilities.value ?: return null
        return caps.speedRange.snap(kmh, caps.speedIncrementKmh)
    }

    private suspend fun run(name: String, block: suspend (TreadmillClient) -> CommandResult): CommandResult =
        commandMutex.withLock {
            val c = client ?: return CommandResult.NotConnected
            val result = try {
                block(c)
            } catch (e: GattException) {
                CommandResult.Failed(e.message ?: "Błąd GATT")
            }
            log.info("cmd", "$name → $result")
            result
        }

    // ---------------- raw access for the diagnostics screen ----------------

    suspend fun readRaw(c: GattCharacteristicInfo): Result<ByteArray> = rawOp { it.read(c.serviceUuid, c.uuid) }

    suspend fun writeRaw(c: GattCharacteristicInfo, bytes: ByteArray): Result<Unit> =
        rawOp { it.write(c.serviceUuid, c.uuid, bytes, withResponse = c.canWrite) }

    suspend fun subscribeRaw(c: GattCharacteristicInfo): Result<Unit> = rawOp { it.subscribe(c.serviceUuid, c.uuid) }

    private suspend fun <T> rawOp(block: suspend (GattConnection) -> T): Result<T> {
        val g = gatt ?: return Result.failure(GattException("Brak połączenia"))
        return runCatching { block(g) }.onFailure { log.error("raw", it.message ?: it.toString()) }
    }

    private companion object {
        const val CONNECT_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 600L
    }
}
