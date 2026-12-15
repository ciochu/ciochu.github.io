package pl.ciochu.treadcoach

import pl.ciochu.treadcoach.data.local.entity.SyncStatus
import pl.ciochu.treadcoach.data.local.mapper.toDomain
import pl.ciochu.treadcoach.data.local.mapper.toEntity
import pl.ciochu.treadcoach.data.remote.firestore.toDomain
import pl.ciochu.treadcoach.data.remote.firestore.toDto
import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.RepeatBlock
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepKind
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import kotlin.test.Test
import kotlin.test.assertEquals

class ProgramMappingTest {
    private val program = WorkoutProgram(
        id = "p1",
        name = "Moje interwały",
        category = ProgramCategory.CUSTOM_INTERVALS,
        blocks = listOf(
            ProgramStep("Rozgrzewka", StepKind.WARMUP, StepGoal.Duration(300), StepTarget.Speed(5.0)),
            RepeatBlock(
                3,
                listOf(
                    ProgramStep("Bieg", StepKind.RUN, StepGoal.Distance(400), StepTarget.Speed(9.5, inclinePercent = 1.0)),
                    ProgramStep("Strefa 2", StepKind.RECOVERY, StepGoal.Duration(120), StepTarget.HrZone(2, 4.0, 7.0)),
                ),
            ),
            ProgramStep("Luz", StepKind.COOLDOWN, StepGoal.Duration(180), StepTarget.Free, cue = "Rozciąganie"),
        ),
    )

    @Test
    fun `room round trip`() {
        assertEquals(program, program.toEntity("uid", SyncStatus.SYNCED).toDomain())
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `firestore map round trip`() {
        val dto = program.toDto()
        // Firestore hands numbers back as Long/Double; simulate that.
        assertEquals(program, dto.copy(blocks = dto.blocks.map { roundTripNumbers(it) as Map<String, Any?> }).toDomain())
        assertEquals("step", dto.blocks.first()["type"])
    }

    @Suppress("UNCHECKED_CAST")
    private fun roundTripNumbers(v: Any?): Any? = when (v) {
        is Map<*, *> -> v.mapValues { roundTripNumbers(it.value) }
        is List<*> -> v.map(::roundTripNumbers)
        is Int -> v.toLong()
        is Float -> v.toDouble()
        else -> v
    }
}
