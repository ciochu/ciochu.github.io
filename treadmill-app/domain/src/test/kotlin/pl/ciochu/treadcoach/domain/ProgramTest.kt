package pl.ciochu.treadcoach.domain

import kotlinx.serialization.json.Json
import pl.ciochu.treadcoach.domain.model.HrZones
import pl.ciochu.treadcoach.domain.model.TelemetrySample
import pl.ciochu.treadcoach.domain.model.WorkoutStats
import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.RepeatBlock
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepKind
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.domain.util.Pace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProgramTest {
    private val hiit = WorkoutProgram(
        id = "hiit",
        name = "HIIT",
        category = ProgramCategory.HIIT,
        blocks = listOf(
            ProgramStep("Rozgrzewka", StepKind.WARMUP, StepGoal.Duration(300), StepTarget.Speed(5.0)),
            RepeatBlock(
                times = 4,
                steps = listOf(
                    ProgramStep("Sprint", StepKind.WORK, StepGoal.Duration(60), StepTarget.Speed(10.0)),
                    ProgramStep("Marsz", StepKind.RECOVERY, StepGoal.Duration(90), StepTarget.Speed(5.0)),
                ),
            ),
            ProgramStep("Schłodzenie", StepKind.COOLDOWN, StepGoal.Distance(500), StepTarget.Speed(4.5)),
        ),
    )

    @Test
    fun `repeats are unrolled`() {
        val steps = hiit.flatten()
        assertEquals(10, steps.size)
        assertEquals("Sprint", steps[1].name)
        assertEquals("Marsz", steps[8].name)
    }

    @Test
    fun `duration estimate converts distance steps by target speed`() {
        // 300 + 4*(60+90) + 500 m at 4.5 km/h (400 s)
        assertEquals(300 + 600 + 400, hiit.estimatedDurationSec())
    }

    @Test
    fun `duration is unknown for hr controlled distance steps`() {
        val p = hiit.copy(
            blocks = listOf(
                ProgramStep("HR", StepKind.WORK, StepGoal.Distance(1000), StepTarget.HrZone(2, 4.0, 8.0)),
            ),
        )
        assertNull(p.estimatedDurationSec())
    }

    @Test
    fun `program survives json round trip`() {
        val json = Json { classDiscriminator = "type" }
        val encoded = json.encodeToString(WorkoutProgram.serializer(), hiit)
        assertEquals(hiit, json.decodeFromString(WorkoutProgram.serializer(), encoded))
    }

    @Test
    fun `pace formatting`() {
        assertEquals("6:00", Pace.formatFromSpeed(10.0))
        assertEquals("--:--", Pace.formatFromSpeed(0.0))
        assertEquals("1:02:03", Pace.formatDuration(3723))
    }

    @Test
    fun `hr zones from max hr`() {
        val z = HrZones.fromMaxHr(200)
        assertEquals(100..120, z.zone(1))
        assertEquals(181..200, z.zone(5))
        assertEquals(3, z.zoneOf(150))
        assertNull(z.zoneOf(90))
    }

    @Test
    fun `downsampling keeps first and last`() {
        val samples = (0..100).map { TelemetrySample(it, 8.0, it / 450.0) }
        val ds = WorkoutStats.downsample(samples, stepSec = 5)
        assertEquals(0, ds.first().elapsedSec)
        assertEquals(100, ds.last().elapsedSec)
        assertEquals(21, ds.size)
        val summary = WorkoutStats.summarize(samples)
        assertEquals(100, summary.durationSec)
        assertEquals(8.0, summary.avgSpeedKmh, 1e-6)
    }
}
