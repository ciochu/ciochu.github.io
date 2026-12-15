package pl.ciochu.treadcoach.domain.util

import kotlin.math.roundToInt

/** Speed ↔ pace conversions used by the dashboard and history. */
object Pace {
    const val KM_PER_MILE = 1.609344

    /** Seconds per kilometre, or null when standing still. */
    fun secPerKm(speedKmh: Double): Int? =
        if (speedKmh < MIN_MOVING_KMH) null else (3600.0 / speedKmh).roundToInt()

    /** "m:ss", or "--:--" when standing still. */
    fun format(secPerKm: Int?): String =
        secPerKm?.let { "%d:%02d".format(it / 60, it % 60) } ?: "--:--"

    fun formatFromSpeed(speedKmh: Double): String = format(secPerKm(speedKmh))

    fun kmhToMph(kmh: Double): Double = kmh / KM_PER_MILE

    fun kmhToMps(kmh: Double): Double = kmh / 3.6

    /** Elapsed time as "h:mm:ss" or "mm:ss". */
    fun formatDuration(totalSec: Int): String {
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private const val MIN_MOVING_KMH = 0.5
}
