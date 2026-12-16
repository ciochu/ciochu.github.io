package pl.ciochu.treadcoach.domain.model.live

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import pl.ciochu.treadcoach.domain.model.SpeedRange
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol

/**
 * Protocol-independent control of the connected treadmill. Implemented in :app
 * on top of FTMS or FitShow; consumed by the diagnostics screen and (Stage 3)
 * the WorkoutEngine.
 */
interface TreadmillController {
    val connection: StateFlow<TreadmillConnection>
    val liveData: StateFlow<TreadmillLiveData>
    val capabilities: StateFlow<TreadmillCapabilities?>

    /** Pause / stop / start pressed on the machine itself (console, safety key). */
    val machineEvents: Flow<MachineEvent> get() = emptyFlow()

    suspend fun start(): CommandResult

    /** Clamped to [TreadmillCapabilities.speedRange] and rounded to its increment. */
    suspend fun setSpeed(kmh: Double): CommandResult
    suspend fun setIncline(percent: Double): CommandResult
    suspend fun pause(): CommandResult
    suspend fun stop(): CommandResult

    /**
     * Safe stop: lowers the belt speed by [stepKmh] every [stepDelayMs] down to
     * the machine minimum, then sends Stop. Used at the end of a program and
     * for the Stop button, so nobody is thrown off a belt halting from 10 km/h.
     */
    suspend fun rampDownAndStop(stepKmh: Double = 1.0, stepDelayMs: Long = 1_000): CommandResult {
        val min = capabilities.value?.speedRange?.minKmh ?: return stop()
        var speed = liveData.value.speedKmh
        while (speed - stepKmh > min) {
            speed -= stepKmh
            if (!setSpeed(speed).isSuccess) break
            delay(stepDelayMs)
        }
        return stop()
    }
}

/** Something the user did on the treadmill itself, not in the app. */
enum class MachineEvent { STARTED, PAUSED, STOPPED, SAFETY_KEY }

/** What the connected machine reported it can do. */
data class TreadmillCapabilities(
    val protocol: TreadmillProtocol,
    val speedRange: SpeedRange,
    val speedIncrementKmh: Double,
    val inclineRange: ClosedFloatingPointRange<Double>?,
    val inclineIncrementPercent: Double,
    /** Control was granted (FTMS Request Control succeeded, or FitShow). */
    val canControl: Boolean,
    /** Human-readable feature names, shown on the diagnostics screen. */
    val features: List<String> = emptyList(),
)

sealed interface CommandResult {
    data object Success : CommandResult
    data object NotConnected : CommandResult

    /** The machine answered but refused (e.g. FTMS result code 0x02–0x05). */
    data class Rejected(val reason: String) : CommandResult

    /** No answer, GATT error, timeout. */
    data class Failed(val reason: String) : CommandResult

    val isSuccess: Boolean get() = this == Success
}
