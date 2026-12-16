package pl.ciochu.treadcoach.domain.export

import pl.ciochu.treadcoach.domain.model.TelemetrySample
import pl.ciochu.treadcoach.domain.model.Workout

/** What the TCX/FIT writers need: a summary plus samples relative to [Workout.startedAt]. */
internal fun Workout.sortedSamples(): List<TelemetrySample> =
    telemetry.filter { it.elapsedSec in 0..durationSec }.sortedBy { it.elapsedSec }.distinctBy { it.elapsedSec }
