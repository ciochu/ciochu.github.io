package pl.ciochu.treadcoach.ble.treadmill

import kotlinx.coroutines.flow.distinctUntilChanged
import pl.ciochu.treadcoach.domain.model.live.MachineEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapConcat
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.ble.gatt.GattConnection
import pl.ciochu.treadcoach.ble.gatt.GattException
import pl.ciochu.treadcoach.domain.model.SpeedRange
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.live.CommandResult
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.protocol.BleUuids
import pl.ciochu.treadcoach.protocol.fitshow.FitShowCodec
import pl.ciochu.treadcoach.protocol.fitshow.FitShowFrameAssembler
import pl.ciochu.treadcoach.protocol.fitshow.FitShowStatus
import kotlin.math.roundToInt

/**
 * FitShow fallback (service 0xFFF0). Not verified on hardware: the Corciano
 * Giro uses FTMS. FitShow does not push data, so status is polled every second.
 */
class FitShowTreadmillClient(
    private val conn: GattConnection,
    private val scope: CoroutineScope,
) : TreadmillClient {

    override val protocol = TreadmillProtocol.FITSHOW

    private val service = BleUuids.FITSHOW_SERVICE
    private val assembler = FitShowFrameAssembler()
    private val statusAssembler = FitShowFrameAssembler()
    private var pollJob: Job? = null
    private var lastIncline = 0
    private var lastSpeedKmh = 0.0

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val liveData: Flow<TreadmillLiveData> = conn.notifications
        .filter { it.characteristic == BleUuids.FITSHOW_NOTIFY }
        .flatMapConcat { assembler.feed(it.value).asFlow() }
        .mapNotNull { FitShowCodec.unframe(it)?.let(FitShowStatus::parse) }
        .scan(TreadmillLiveData()) { acc, s -> s.mergeInto(acc, System.currentTimeMillis()) }
        .drop(1)

    /** FitShow has no events: derive them from changes of the polled state. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override val machineEvents: Flow<MachineEvent> = conn.notifications
        .filter { it.characteristic == BleUuids.FITSHOW_NOTIFY }
        .flatMapConcat { statusAssembler.feed(it.value).asFlow() }
        .mapNotNull { FitShowCodec.unframe(it)?.let(FitShowStatus::parse)?.state }
        .distinctUntilChanged()
        .mapNotNull {
            when (it) {
                FitShowStatus.State.PAUSED -> MachineEvent.PAUSED
                FitShowStatus.State.END, FitShowStatus.State.IDLE, FitShowStatus.State.STOPPING -> MachineEvent.STOPPED
                FitShowStatus.State.SAFETY_KEY -> MachineEvent.SAFETY_KEY
                FitShowStatus.State.RUNNING -> MachineEvent.STARTED
                else -> null
            }
        }

    override suspend fun setup(): TreadmillCapabilities {
        conn.subscribe(service, BleUuids.FITSHOW_NOTIFY)
        pollJob = scope.launch {
            while (isActive) {
                runCatching { write(FitShowCodec.requestStatus()) }
                delay(POLL_MS)
            }
        }
        return TreadmillCapabilities(
            protocol = protocol,
            speedRange = SpeedRange.DEFAULT,
            speedIncrementKmh = 0.1,
            inclineRange = null,
            inclineIncrementPercent = 1.0,
            canControl = true,
        )
    }

    override suspend fun start() = send(FitShowCodec.start())
    // FitShow sets speed and incline in one frame, so remember the other value.
    override suspend fun setSpeed(kmh: Double): CommandResult {
        lastSpeedKmh = kmh
        return send(FitShowCodec.setTarget(kmh, lastIncline))
    }

    override suspend fun setIncline(percent: Double): CommandResult {
        lastIncline = percent.roundToInt()
        return send(FitShowCodec.setTarget(lastSpeedKmh, lastIncline))
    }
    override suspend fun pause() = send(FitShowCodec.pause())
    override suspend fun stop() = send(FitShowCodec.stop())

    override fun release() {
        pollJob?.cancel()
    }

    /** FitShow acknowledges nothing reliably; a successful GATT write counts as success. */
    private suspend fun send(frame: ByteArray): CommandResult = try {
        write(frame)
        CommandResult.Success
    } catch (e: GattException) {
        CommandResult.Failed(e.message ?: "Błąd zapisu")
    }

    private suspend fun write(frame: ByteArray) =
        conn.write(service, BleUuids.FITSHOW_WRITE, frame, withResponse = false)

    private companion object {
        const val POLL_MS = 1_000L
    }
}
