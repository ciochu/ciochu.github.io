package pl.ciochu.treadcoach.ui.programs

import pl.ciochu.treadcoach.domain.model.program.ProgramBlock
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.RepeatBlock
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepKind
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.util.Pace

fun StepGoal.describe(): String = when (this) {
    is StepGoal.Duration -> Pace.formatDuration(seconds)
    is StepGoal.Distance -> if (meters >= 1000) "%.2f km".format(meters / 1000.0) else "$meters m"
    StepGoal.Open -> "bez limitu"
}

fun StepTarget.describe(): String = when (this) {
    is StepTarget.Speed -> "%.1f km/h".format(kmh) + (inclinePercent?.let { ", %.1f %%".format(it) } ?: "")
    is StepTarget.HrZone -> "strefa tętna $zone (%.1f–%.1f km/h)".format(minKmh, maxKmh)
    StepTarget.Free -> "dowolna prędkość"
}

fun ProgramStep.describe(): String = "$name: ${goal.describe()} @ ${target.describe()}"

fun ProgramBlock.describe(): String = when (this) {
    is ProgramStep -> describe()
    is RepeatBlock -> "$times × [" + steps.joinToString(", ") { "${it.name} ${it.goal.describe()} @ ${it.target.describe()}" } + "]"
}

val StepKind.label: String
    get() = when (this) {
        StepKind.WARMUP -> "Rozgrzewka"
        StepKind.WORK -> "Praca"
        StepKind.RECOVERY -> "Odpoczynek"
        StepKind.WALK -> "Marsz"
        StepKind.RUN -> "Bieg"
        StepKind.COOLDOWN -> "Schłodzenie"
    }
