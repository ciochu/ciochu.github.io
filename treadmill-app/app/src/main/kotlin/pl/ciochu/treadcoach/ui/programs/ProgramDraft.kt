package pl.ciochu.treadcoach.ui.programs

import pl.ciochu.treadcoach.domain.model.program.ProgramBlock
import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.RepeatBlock
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepKind
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram

/** Text-field state of the interval builder; converted to/from [WorkoutProgram]. */
data class StepDraft(
    val name: String = "Interwał",
    val kind: StepKind = StepKind.WORK,
    val byDistance: Boolean = false,
    /** "m:ss" or whole minutes when [byDistance] is false, metres otherwise. */
    val amount: String = "2:00",
    val speed: String = "5.0",
    val incline: String = "",
)

sealed interface BlockDraft {
    data class Single(val step: StepDraft) : BlockDraft
    data class Repeat(val times: Int, val steps: List<StepDraft>) : BlockDraft
}

data class ProgramDraft(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val blocks: List<BlockDraft> = listOf(
        BlockDraft.Single(StepDraft("Rozgrzewka", StepKind.WARMUP, amount = "5:00", speed = "4.5")),
        BlockDraft.Repeat(
            4,
            listOf(
                StepDraft("Szybko", StepKind.WORK, amount = "1:00", speed = "8.0"),
                StepDraft("Wolno", StepKind.RECOVERY, amount = "2:00", speed = "5.0"),
            ),
        ),
        BlockDraft.Single(StepDraft("Schłodzenie", StepKind.COOLDOWN, amount = "5:00", speed = "4.5")),
    ),
)

object DraftParser {
    /** Seconds from "m:ss", "mm" or "1.5" (minutes). */
    fun parseDuration(text: String): Int? {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty()) return null
        val sec = if (':' in t) {
            val (m, s) = t.split(':', limit = 2)
            val mi = m.ifBlank { "0" }.toIntOrNull() ?: return null
            val si = s.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
            mi * 60 + si
        } else {
            t.toDoubleOrNull()?.let { (it * 60).toInt() } ?: return null
        }
        return sec.takeIf { it in 5..(6 * 3600) }
    }

    fun formatDuration(sec: Int): String = "%d:%02d".format(sec / 60, sec % 60)

    fun parseNumber(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

    /** Converts a step, or returns a Polish error describing the first invalid field. */
    fun toStep(d: StepDraft): Result<ProgramStep> {
        val name = d.name.trim().ifEmpty { return fail("Krok bez nazwy") }
        val goal = if (d.byDistance) {
            val m = d.amount.trim().toIntOrNull()?.takeIf { it in 10..100_000 }
                ?: return fail("„$name”: dystans w metrach (10–100000)")
            StepGoal.Distance(m)
        } else {
            StepGoal.Duration(parseDuration(d.amount) ?: return fail("„$name”: czas jako m:ss lub minuty"))
        }
        val speed = parseNumber(d.speed)?.takeIf { it in 0.5..25.0 }
            ?: return fail("„$name”: prędkość 0,5–25 km/h")
        val incline = if (d.incline.isBlank()) null else
            parseNumber(d.incline)?.takeIf { it in -5.0..30.0 } ?: return fail("„$name”: nachylenie w %")
        return Result.success(ProgramStep(name, d.kind, goal, StepTarget.Speed(speed, incline)))
    }

    fun toProgram(d: ProgramDraft): Result<WorkoutProgram> {
        val name = d.name.trim().ifEmpty { return fail("Podaj nazwę programu") }
        if (d.blocks.isEmpty()) return fail("Dodaj co najmniej jeden krok")
        val blocks = d.blocks.map { b ->
            when (b) {
                is BlockDraft.Single -> toStep(b.step).getOrElse { return Result.failure(it) }
                is BlockDraft.Repeat -> {
                    if (b.steps.isEmpty()) return fail("Pusta grupa powtórzeń")
                    RepeatBlock(b.times.coerceIn(1, 99), b.steps.map { s -> toStep(s).getOrElse { return Result.failure(it) } })
                }
            }
        }
        return Result.success(WorkoutProgram(d.id, name, ProgramCategory.CUSTOM_INTERVALS, d.description.trim(), blocks))
    }

    fun fromProgram(p: WorkoutProgram): ProgramDraft = ProgramDraft(
        id = if (p.isBuiltIn) "" else p.id,
        name = if (p.isBuiltIn) "${p.name} (kopia)" else p.name,
        description = p.description,
        blocks = p.blocks.map { b: ProgramBlock ->
            when (b) {
                is ProgramStep -> BlockDraft.Single(fromStep(b))
                is RepeatBlock -> BlockDraft.Repeat(b.times, b.steps.map(::fromStep))
            }
        },
    )

    private fun fromStep(s: ProgramStep): StepDraft {
        val speed = when (val t = s.target) {
            is StepTarget.Speed -> t.kmh
            is StepTarget.HrZone -> (t.minKmh + t.maxKmh) / 2
            StepTarget.Free -> 5.0
        }
        val incline = (s.target as? StepTarget.Speed)?.inclinePercent
        return when (val g = s.goal) {
            is StepGoal.Distance -> StepDraft(s.name, s.kind, true, g.meters.toString(), num(speed), incline?.let(::num).orEmpty())
            is StepGoal.Duration -> StepDraft(s.name, s.kind, false, formatDuration(g.seconds), num(speed), incline?.let(::num).orEmpty())
            StepGoal.Open -> StepDraft(s.name, s.kind, false, "10:00", num(speed), incline?.let(::num).orEmpty())
        }
    }

    private fun num(v: Double) = "%.1f".format(java.util.Locale.ROOT, v)

    private fun <T> fail(msg: String): Result<T> = Result.failure(IllegalArgumentException(msg))
}
