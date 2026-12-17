package pl.ciochu.treadcoach.protocol.ftms

import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.protocol.ByteReader

/**
 * Decoded FTMS Treadmill Data (0x2ACD). Absent fields are null.
 * A machine may spread one logical sample over several notifications
 * (the "More Data" bit), so callers merge successive frames with [mergeInto].
 */
data class FtmsTreadmillData(
    val speedKmh: Double? = null,
    val averageSpeedKmh: Double? = null,
    val totalDistanceM: Int? = null,
    val inclinePercent: Double? = null,
    val rampAngleDeg: Double? = null,
    val positiveElevationGainM: Double? = null,
    val negativeElevationGainM: Double? = null,
    val instantaneousPaceKmPerMin: Double? = null,
    val averagePaceKmPerMin: Double? = null,
    val totalEnergyKcal: Int? = null,
    val energyPerHourKcal: Int? = null,
    val energyPerMinuteKcal: Int? = null,
    val heartRate: Int? = null,
    val metabolicEquivalent: Double? = null,
    val elapsedTimeSec: Int? = null,
    val remainingTimeSec: Int? = null,
    val forceOnBeltN: Int? = null,
    val powerOutputW: Int? = null,
    /** True when the frame ended before all flagged fields were read. */
    val truncated: Boolean = false,
) {
    /** Overlays the fields present in this frame onto [previous]. */
    fun mergeInto(previous: TreadmillLiveData, nowMs: Long): TreadmillLiveData = previous.copy(
        speedKmh = speedKmh ?: previous.speedKmh,
        distanceKm = totalDistanceM?.let { it / 1000.0 } ?: previous.distanceKm,
        elapsedSec = elapsedTimeSec ?: previous.elapsedSec,
        inclinePercent = inclinePercent ?: previous.inclinePercent,
        caloriesKcal = totalEnergyKcal ?: previous.caloriesKcal,
        // 0 means "no hand-grip contact" on most machines.
        heartRate = heartRate?.takeIf { it > 0 } ?: previous.heartRate.takeIf { heartRate == null },
        timestampMs = nowMs,
    )

    companion object {
        private const val MORE_DATA = 1 shl 0
        private const val AVERAGE_SPEED = 1 shl 1
        private const val TOTAL_DISTANCE = 1 shl 2
        private const val INCLINATION = 1 shl 3
        private const val ELEVATION_GAIN = 1 shl 4
        private const val INSTANT_PACE = 1 shl 5
        private const val AVERAGE_PACE = 1 shl 6
        private const val EXPENDED_ENERGY = 1 shl 7
        private const val HEART_RATE = 1 shl 8
        private const val METABOLIC_EQUIVALENT = 1 shl 9
        private const val ELAPSED_TIME = 1 shl 10
        private const val REMAINING_TIME = 1 shl 11
        private const val FORCE_AND_POWER = 1 shl 12

        /** Values the spec defines as "data not available". */
        private const val NA_U16 = 0xFFFF
        private const val NA_U8 = 0xFF

        fun parse(bytes: ByteArray): FtmsTreadmillData {
            val r = ByteReader(bytes)
            if (!r.has(2)) return FtmsTreadmillData(truncated = true)
            val flags = r.u16()
            var d = FtmsTreadmillData()

            fun need(n: Int): Boolean = r.has(n)

            // Bit 0 is inverted: speed is present when "More Data" is 0.
            if (flags and MORE_DATA == 0) {
                if (!need(2)) return d.copy(truncated = true)
                d = d.copy(speedKmh = r.u16() / 100.0)
            }
            if (flags and AVERAGE_SPEED != 0) {
                if (!need(2)) return d.copy(truncated = true)
                d = d.copy(averageSpeedKmh = r.u16() / 100.0)
            }
            if (flags and TOTAL_DISTANCE != 0) {
                if (!need(3)) return d.copy(truncated = true)
                d = d.copy(totalDistanceM = r.u24())
            }
            if (flags and INCLINATION != 0) {
                if (!need(4)) return d.copy(truncated = true)
                val incline = r.s16()
                val ramp = r.s16()
                d = d.copy(
                    inclinePercent = incline.takeIf { it != Short.MAX_VALUE.toInt() }?.div(10.0),
                    rampAngleDeg = ramp.takeIf { it != Short.MAX_VALUE.toInt() }?.div(10.0),
                )
            }
            if (flags and ELEVATION_GAIN != 0) {
                if (!need(4)) return d.copy(truncated = true)
                d = d.copy(positiveElevationGainM = r.u16() / 10.0, negativeElevationGainM = r.u16() / 10.0)
            }
            if (flags and INSTANT_PACE != 0) {
                if (!need(1)) return d.copy(truncated = true)
                d = d.copy(instantaneousPaceKmPerMin = r.u8() / 10.0)
            }
            if (flags and AVERAGE_PACE != 0) {
                if (!need(1)) return d.copy(truncated = true)
                d = d.copy(averagePaceKmPerMin = r.u8() / 10.0)
            }
            if (flags and EXPENDED_ENERGY != 0) {
                if (!need(5)) return d.copy(truncated = true)
                val total = r.u16()
                val perHour = r.u16()
                val perMinute = r.u8()
                d = d.copy(
                    totalEnergyKcal = total.takeIf { it != NA_U16 },
                    energyPerHourKcal = perHour.takeIf { it != NA_U16 },
                    energyPerMinuteKcal = perMinute.takeIf { it != NA_U8 },
                )
            }
            if (flags and HEART_RATE != 0) {
                if (!need(1)) return d.copy(truncated = true)
                d = d.copy(heartRate = r.u8())
            }
            if (flags and METABOLIC_EQUIVALENT != 0) {
                if (!need(1)) return d.copy(truncated = true)
                d = d.copy(metabolicEquivalent = r.u8() / 10.0)
            }
            if (flags and ELAPSED_TIME != 0) {
                if (!need(2)) return d.copy(truncated = true)
                d = d.copy(elapsedTimeSec = r.u16())
            }
            if (flags and REMAINING_TIME != 0) {
                if (!need(2)) return d.copy(truncated = true)
                d = d.copy(remainingTimeSec = r.u16())
            }
            if (flags and FORCE_AND_POWER != 0) {
                if (!need(4)) return d.copy(truncated = true)
                d = d.copy(forceOnBeltN = r.s16(), powerOutputW = r.s16())
            }
            return d
        }
    }
}
