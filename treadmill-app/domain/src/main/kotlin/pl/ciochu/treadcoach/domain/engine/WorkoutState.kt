package pl.ciochu.treadcoach.domain.engine

import pl.ciochu.treadcoach.domain.model.program.ProgramStep

enum class WorkoutPhase {
    /** Start sent, treadmill counting down. */
    STARTING,
    RUNNING,
    PAUSED,

    /** Belt slowing down before the final Stop. */
    STOPPING,
    FINISHED,

    /** Treadmill refused to start or the link was lost. */
    FAILED,
}

/** Everything the dashboard shows. Emitted once per second and after every command. */
data class WorkoutState(
    val phase: WorkoutPhase,
    val programName: String,
    val stepIndex: Int,
    val stepCount: Int,
    val step: ProgramStep?,
    val nextStep: ProgramStep?,
    val stepElapsedSec: Int = 0,
    /** Seconds left in a time step, or estimated for a distance step at the current speed. */
    val stepRemainingSec: Int? = null,
    val stepRemainingMeters: Int? = null,
    /** 0..1, null for open-ended steps. */
    val stepProgress: Float? = null,
    val elapsedSec: Int = 0,
    val distanceKm: Double = 0.0,
    val speedKmh: Double = 0.0,
    val targetSpeedKmh: Double? = null,
    val inclinePercent: Double? = null,
    val heartRate: Int? = null,
    val hrZone: Int? = null,
    /** True after the user changed speed by hand in this step: the engine stops enforcing the target. */
    val manualOverride: Boolean = false,
    /** Whole program completed (vs. stopped early). */
    val completed: Boolean = false,
    val message: String? = null,
)
