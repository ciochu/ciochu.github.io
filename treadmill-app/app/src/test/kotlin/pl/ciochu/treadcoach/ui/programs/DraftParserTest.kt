package pl.ciochu.treadcoach.ui.programs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ciochu.treadcoach.domain.model.program.RepeatBlock
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.programs.BuiltInPrograms

class DraftParserTest {

    @Test
    fun `durations accept m-ss and minutes`() {
        assertEquals(90, DraftParser.parseDuration("1:30"))
        assertEquals(120, DraftParser.parseDuration("2"))
        assertEquals(90, DraftParser.parseDuration("1,5"))
        assertNull(DraftParser.parseDuration("1:75"))
        assertNull(DraftParser.parseDuration("abc"))
        assertNull(DraftParser.parseDuration("0:01"))
    }

    @Test
    fun `default draft converts to a valid program`() {
        val p = DraftParser.toProgram(ProgramDraft(name = "Test")).getOrThrow()
        assertEquals(3, p.blocks.size)
        assertEquals(4, (p.blocks[1] as RepeatBlock).times)
        // 5 min + 4×(1+2) min + 5 min
        assertEquals(22 * 60, p.estimatedDurationSec())
    }

    @Test
    fun `distance step and incline`() {
        val step = DraftParser.toStep(StepDraft("Bieg", byDistance = true, amount = "400", speed = "8,5", incline = "2")).getOrThrow()
        assertEquals(StepGoal.Distance(400), step.goal)
        assertEquals(StepTarget.Speed(8.5, 2.0), step.target)
    }

    @Test
    fun `errors name the offending step`() {
        val r = DraftParser.toProgram(ProgramDraft(name = "X", blocks = listOf(BlockDraft.Single(StepDraft("Sprint", speed = "99")))))
        assertTrue(r.exceptionOrNull()!!.message!!.contains("Sprint"))
        assertTrue(DraftParser.toProgram(ProgramDraft(name = " ")).isFailure)
    }

    @Test
    fun `built-in copy round-trips`() {
        val src = BuiltInPrograms.byId("builtin-hiit")!!
        val draft = DraftParser.fromProgram(src)
        assertEquals("", draft.id)
        val copy = DraftParser.toProgram(draft).getOrThrow()
        assertEquals(src.estimatedDurationSec(), copy.estimatedDurationSec())
    }
}
