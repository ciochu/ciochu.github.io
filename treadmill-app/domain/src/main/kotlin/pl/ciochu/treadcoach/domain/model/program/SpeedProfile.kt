package pl.ciochu.treadcoach.domain.model.program

/** How a bar's height was chosen. */
enum class BarMode {
    /** Fixed target speed. */
    SPEED,

    /** Heart-rate controlled: the bar shows the middle of the allowed speed range. */
    HR,

    /** User-controlled (manual workout): no planned speed. */
    FREE,
}

/** One column of a treadmill-console style speed chart. */
data class ProfileBar(
    val durationSec: Int,
    val kmh: Double,
    val kind: StepKind,
    val mode: BarMode,
    /** For HR bars: allowed range. */
    val minKmh: Double = kmh,
    val maxKmh: Double = kmh,
)

/** Actual belt speed at a point of the plan's time axis. */
data class TracePoint(val planSec: Float, val kmh: Float)

/** Builds the speed profile drawn on program cards and the live dashboard. */
object SpeedProfile {
    /** Width given to an open-ended step (manual workout) before it starts. */
    const val OPEN_STEP_SEC = 600

    /** Speed used to estimate the duration of a distance step with no fixed speed. */
    private const val FALLBACK_KMH = 5.0

    fun of(program: WorkoutProgram): List<ProfileBar> = of(program.flatten())

    fun of(steps: List<ProgramStep>, plannedKmh: List<Double?>? = null): List<ProfileBar> =
        steps.mapIndexed { i, s -> bar(s, plannedKmh?.getOrNull(i)) }

    fun bar(step: ProgramStep, plannedKmh: Double? = null, openSec: Int = OPEN_STEP_SEC): ProfileBar {
        val (mode, kmh, min, max) = when (val t = step.target) {
            is StepTarget.Speed -> Quad(BarMode.SPEED, plannedKmh ?: t.kmh, plannedKmh ?: t.kmh, plannedKmh ?: t.kmh)
            is StepTarget.HrZone -> Quad(BarMode.HR, (t.minKmh + t.maxKmh) / 2, t.minKmh, t.maxKmh)
            StepTarget.Free -> Quad(BarMode.FREE, 0.0, 0.0, 0.0)
        }
        val duration = when (val g = step.goal) {
            is StepGoal.Duration -> g.seconds
            is StepGoal.Distance -> (g.meters / ((if (kmh > 0.5) kmh else FALLBACK_KMH) / 3.6)).toInt()
            StepGoal.Open -> openSec
        }.coerceAtLeast(1)
        return ProfileBar(duration, kmh, step.kind, mode, min, max)
    }

    fun totalSec(bars: List<ProfileBar>): Int = bars.sumOf { it.durationSec }

    /** Highest speed worth showing on the Y axis (bars, HR ranges and the actual trace). */
    fun maxKmh(bars: List<ProfileBar>, trace: List<TracePoint> = emptyList()): Double =
        maxOf(bars.maxOfOrNull { it.maxKmh } ?: 0.0, trace.maxOfOrNull { it.kmh.toDouble() } ?: 0.0)

    private data class Quad(val mode: BarMode, val kmh: Double, val min: Double, val max: Double)
}

/** Planned distance in km when every bar has a fixed speed; null otherwise. */
fun List<ProfileBar>.estimatedKm(): Double? =
    if (isEmpty() || any { it.mode != BarMode.SPEED }) null else sumOf { it.kmh * it.durationSec / 3600.0 }
