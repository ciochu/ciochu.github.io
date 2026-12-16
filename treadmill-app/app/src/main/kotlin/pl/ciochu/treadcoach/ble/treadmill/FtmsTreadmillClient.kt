package pl.ciochu.treadcoach.ble.treadmill

import pl.ciochu.treadcoach.domain.model.live.MachineEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.withTimeoutOrNull
import pl.ciochu.treadcoach.ble.BleLog
import pl.ciochu.treadcoach.ble.gatt.GattConnection
import pl.ciochu.treadcoach.ble.gatt.GattException
import pl.ciochu.treadcoach.domain.model.SpeedRange
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.live.CommandResult
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.protocol.BleUuids
import pl.ciochu.treadcoach.protocol.ftms.FtmsCommand
import pl.ciochu.treadcoach.protocol.ftms.FtmsFeatures
import pl.ciochu.treadcoach.protocol.ftms.FtmsInclineRange
import pl.ciochu.treadcoach.protocol.ftms.FtmsResponse
import pl.ciochu.treadcoach.protocol.ftms.FtmsSpeedRange
import pl.ciochu.treadcoach.protocol.ftms.FtmsStatus
import pl.ciochu.treadcoach.protocol.ftms.FtmsTreadmillData

/**
 * Bluetooth SIG Fitness Machine Service client.
 * Verified on the Corciano Giro: 00 → 80 00 01, 07 starts, 02 F4 01 sets 5.0 km/h, 08 01 stops.
 */
class FtmsTreadmillClient(
    private val conn: GattConnection,
    private val log: BleLog,
) : TreadmillClient {

    override val protocol = TreadmillProtocol.FTMS

    private val service = BleUuids.FTMS_SERVICE
    private var hasControlPoint = false
    private var controlGranted = false

    override val liveData: Flow<TreadmillLiveData> = conn.notifications
        .filter { it.characteristic == BleUuids.FTMS_TREADMILL_DATA }
        .map { FtmsTreadmillData.parse(it.value) }
        .scan(TreadmillLiveData()) { acc, frame -> frame.mergeInto(acc, System.currentTimeMillis()) }
        .drop(1)

    /** Events the machine reports itself (safety key, buttons on the console). */
    val machineStatus: Flow<FtmsStatus> = conn.notifications
        .filter { it.characteristic == BleUuids.FTMS_STATUS }
        .mapNotNull { FtmsStatus.parse(it.value) }

    override val machineEvents: Flow<MachineEvent> = machineStatus.mapNotNull {
        when (it) {
            is FtmsStatus.StoppedOrPaused -> if (it.paused) MachineEvent.PAUSED else MachineEvent.STOPPED
            FtmsStatus.StoppedBySafetyKey -> MachineEvent.SAFETY_KEY
            FtmsStatus.StartedOrResumed -> MachineEvent.STARTED
            else -> null
        }
    }

    override suspend fun setup(): TreadmillCapabilities {
        hasControlPoint = conn.hasCharacteristic(service, BleUuids.FTMS_CONTROL_POINT)

        conn.subscribe(service, BleUuids.FTMS_TREADMILL_DATA)
        if (hasControlPoint) conn.subscribe(service, BleUuids.FTMS_CONTROL_POINT)
        if (conn.hasCharacteristic(service, BleUuids.FTMS_STATUS)) {
            runCatching { conn.subscribe(service, BleUuids.FTMS_STATUS) }
        }

        val features = readOptional(BleUuids.FTMS_FEATURE)?.let(FtmsFeatures::parse)
        val speed = readOptional(BleUuids.FTMS_SPEED_RANGE)?.let(FtmsSpeedRange::parse)
        val incline = readOptional(BleUuids.FTMS_INCLINE_RANGE)?.let(FtmsInclineRange::parse)

        if (hasControlPoint) requestControl()

        return TreadmillCapabilities(
            protocol = protocol,
            speedRange = speed?.let { SpeedRange(it.minKmh, it.maxKmh) } ?: SpeedRange.DEFAULT,
            speedIncrementKmh = speed?.incrementKmh ?: 0.1,
            inclineRange = incline?.let { it.minPercent..it.maxPercent },
            inclineIncrementPercent = incline?.incrementPercent ?: 0.5,
            canControl = controlGranted,
            features = features?.let { it.machineFeatureNames + it.targetFeatureNames.map { n -> "→ $n" } }.orEmpty(),
        )
    }

    override suspend fun start() = command(FtmsCommand.StartOrResume)
    override suspend fun setSpeed(kmh: Double) = command(FtmsCommand.SetTargetSpeed(kmh))
    override suspend fun setIncline(percent: Double) = command(FtmsCommand.SetTargetInclination(percent))
    override suspend fun pause() = command(FtmsCommand.Pause)
    override suspend fun stop() = command(FtmsCommand.Stop)

    private suspend fun requestControl(): CommandResult =
        send(FtmsCommand.RequestControl).also { controlGranted = it.isSuccess }

    /**
     * Sends a command, (re)acquiring control first when needed. Some machines drop
     * control after Stop or a console button press and answer 0x05; one retry covers that.
     */
    private suspend fun command(cmd: FtmsCommand): CommandResult {
        if (!hasControlPoint) return CommandResult.Rejected("Bieżnia nie ma Control Point (tylko odczyt)")
        if (!controlGranted) {
            val r = requestControl()
            if (!r.isSuccess) return r
        }
        val result = send(cmd)
        if (result is CommandResult.Rejected && result.reason == FtmsResponse.Result.CONTROL_NOT_PERMITTED.description) {
            if (requestControl().isSuccess) return send(cmd)
        }
        return result
    }

    private suspend fun send(cmd: FtmsCommand): CommandResult = coroutineScope {
        // Subscribe to the response before writing, so a fast indication is not missed.
        val response = async(start = CoroutineStart.UNDISPATCHED) {
            conn.notifications
                .filter { it.characteristic == BleUuids.FTMS_CONTROL_POINT }
                .mapNotNull { FtmsResponse.parse(it.value) }
                .first { it.requestOpCode == cmd.opCode }
        }
        try {
            conn.write(service, BleUuids.FTMS_CONTROL_POINT, cmd.encode(), withResponse = true)
        } catch (e: GattException) {
            response.cancel()
            return@coroutineScope CommandResult.Failed(e.message ?: "Błąd zapisu")
        }
        val r = withTimeoutOrNull(RESPONSE_TIMEOUT_MS) { response.await() }
        if (r == null) {
            response.cancel()
            log.error("0x2AD9", "Brak odpowiedzi na $cmd")
            return@coroutineScope CommandResult.Failed("Brak odpowiedzi bieżni")
        }
        if (r.result == FtmsResponse.Result.SUCCESS) {
            CommandResult.Success
        } else {
            log.error("0x2AD9", "$cmd: ${r.result.description}")
            CommandResult.Rejected(r.result.description)
        }
    }

    private suspend fun readOptional(characteristic: java.util.UUID): ByteArray? =
        if (conn.hasCharacteristic(service, characteristic)) runCatching { conn.read(service, characteristic) }.getOrNull() else null

    private companion object {
        const val RESPONSE_TIMEOUT_MS = 3_000L
    }
}
