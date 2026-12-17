package pl.ciochu.treadcoach.domain.model

import java.time.Instant

/** A finished (or in-progress, when recovering after a crash) workout. */
data class Workout(
    val id: String,
    val userUid: String,
    val treadmillId: String?,
    val programId: String?,
    val programName: String,
    val startedAt: Instant,
    val durationSec: Int,
    val distanceKm: Double,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    val caloriesKcal: Int? = null,
    val shoeId: String? = null,
    val telemetry: List<TelemetrySample> = emptyList(),
)

/** One point on the workout chart. */
data class TelemetrySample(
    val elapsedSec: Int,
    val speedKmh: Double,
    val distanceKm: Double,
    val heartRate: Int? = null,
    val inclinePercent: Double? = null,
    val cadenceSpm: Int? = null,
)

/** Aggregates computed from raw samples; used when a workout is closed. */
object WorkoutStats {
    fun summarize(samples: List<TelemetrySample>): Summary {
        if (samples.isEmpty()) return Summary(0, 0.0, 0.0, 0.0, null, null)
        val duration = samples.last().elapsedSec
        val distance = samples.maxOf { it.distanceKm }
        val hr = samples.mapNotNull { it.heartRate }.filter { it > 0 }
        return Summary(
            durationSec = duration,
            distanceKm = distance,
            avgSpeedKmh = if (duration > 0) distance / (duration / 3600.0) else 0.0,
            maxSpeedKmh = samples.maxOf { it.speedKmh },
            avgHr = hr.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            maxHr = hr.maxOrNull(),
        )
    }

    /**
     * Reduces samples for storage in a single Firestore document (1 MiB limit).
     * Keeps the first and last sample and at most one sample per [stepSec].
     */
    fun downsample(samples: List<TelemetrySample>, stepSec: Int = 5): List<TelemetrySample> {
        if (samples.size <= 2) return samples
        val out = ArrayList<TelemetrySample>()
        var nextT = Int.MIN_VALUE
        for (s in samples) {
            if (s.elapsedSec >= nextT) {
                out += s
                nextT = s.elapsedSec + stepSec
            }
        }
        if (out.last() !== samples.last()) out += samples.last()
        return out
    }

    data class Summary(
        val durationSec: Int,
        val distanceKm: Double,
        val avgSpeedKmh: Double,
        val maxSpeedKmh: Double,
        val avgHr: Int?,
        val maxHr: Int?,
    )
}
