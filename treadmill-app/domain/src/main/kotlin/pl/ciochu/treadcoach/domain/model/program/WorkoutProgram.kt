package pl.ciochu.treadcoach.domain.model.program

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A training plan: a sequence of [ProgramBlock]s. Built-in templates ship with
 * the app; custom ones live in `users/{uid}/customPrograms/{id}`.
 */
@Serializable
data class WorkoutProgram(
    val id: String,
    val name: String,
    val category: ProgramCategory,
    val description: String = "",
    val blocks: List<ProgramBlock> = emptyList(),
    val isBuiltIn: Boolean = false,
) {
    /** Blocks expanded into a linear list of steps (repeats unrolled). */
    fun flatten(): List<ProgramStep> = blocks.flatMap { it.flatten() }

    /**
     * Estimated duration. Distance steps are converted using their target speed;
     * steps with no fixed speed (HR-controlled, free) and distance goals return null.
     */
    fun estimatedDurationSec(): Int? = flatten().sumOfOrNull { it.estimatedDurationSec() }

    val isManual: Boolean get() = category == ProgramCategory.MANUAL
}

@Serializable
enum class ProgramCategory {
    MANUAL,
    CUSTOM_INTERVALS,
    WALKING_PAD,
    FAT_BURN,
    HIIT,
    PYRAMID,
    HR_ZONE,
}

@Serializable
sealed interface ProgramBlock {
    fun flatten(): List<ProgramStep>
}

@Serializable
@SerialName("step")
data class ProgramStep(
    val name: String,
    val kind: StepKind,
    val goal: StepGoal,
    val target: StepTarget,
    /** Optional spoken/visual reminder, e.g. "Zmień pozycję" for walking-pad programs. */
    val cue: String? = null,
) : ProgramBlock {
    override fun flatten(): List<ProgramStep> = listOf(this)

    fun estimatedDurationSec(): Int? = when (goal) {
        is StepGoal.Duration -> goal.seconds
        is StepGoal.Distance -> (target as? StepTarget.Speed)
            ?.takeIf { it.kmh > 0 }
            ?.let { (goal.meters / (it.kmh / 3.6)).toInt() }
        StepGoal.Open -> null
    }
}

@Serializable
@SerialName("repeat")
data class RepeatBlock(
    val times: Int,
    val steps: List<ProgramStep>,
) : ProgramBlock {
    init {
        require(times >= 1) { "times must be >= 1" }
    }

    override fun flatten(): List<ProgramStep> = List(times) { steps }.flatten()
}

@Serializable
enum class StepKind { WARMUP, WORK, RECOVERY, WALK, RUN, COOLDOWN }

@Serializable
sealed interface StepGoal {
    @Serializable
    @SerialName("duration")
    data class Duration(val seconds: Int) : StepGoal

    @Serializable
    @SerialName("distance")
    data class Distance(val meters: Int) : StepGoal

    /** No end condition: runs until the user stops (manual workout). */
    @Serializable
    @SerialName("open")
    data object Open : StepGoal
}

@Serializable
sealed interface StepTarget {
    /** Fixed belt speed. */
    @Serializable
    @SerialName("speed")
    data class Speed(val kmh: Double, val inclinePercent: Double? = null) : StepTarget

    /** Speed is adjusted every few seconds to hold HR inside [zone], never leaving [minKmh]..[maxKmh]. */
    @Serializable
    @SerialName("hrZone")
    data class HrZone(val zone: Int, val minKmh: Double, val maxKmh: Double) : StepTarget

    /** User controls the speed (manual workout). */
    @Serializable
    @SerialName("free")
    data object Free : StepTarget
}

private inline fun <T> List<T>.sumOfOrNull(selector: (T) -> Int?): Int? {
    var sum = 0
    for (e in this) sum += selector(e) ?: return null
    return sum
}
