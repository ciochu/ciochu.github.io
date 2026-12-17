package pl.ciochu.treadcoach.ble.treadmill

import pl.ciochu.treadcoach.domain.model.live.MachineEvent
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.Flow
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.live.CommandResult
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData

/** One protocol implementation on top of an established GattConnection. */
interface TreadmillClient {
    val protocol: TreadmillProtocol

    /** Merged live values; starts emitting after [setup]. */
    val liveData: Flow<TreadmillLiveData>

    /** Subscribes, reads ranges/features, requests control. */
    suspend fun setup(): TreadmillCapabilities

    /** Pause / stop / start pressed on the console. */
    val machineEvents: Flow<MachineEvent> get() = emptyFlow()

    suspend fun start(): CommandResult
    suspend fun setSpeed(kmh: Double): CommandResult
    suspend fun setIncline(percent: Double): CommandResult
    suspend fun pause(): CommandResult
    suspend fun stop(): CommandResult

    /** Releases protocol resources (polling jobs). The GATT link is closed by the owner. */
    fun release() {}
}
