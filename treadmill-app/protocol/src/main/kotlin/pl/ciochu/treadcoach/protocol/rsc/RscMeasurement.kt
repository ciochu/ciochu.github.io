package pl.ciochu.treadcoach.protocol.rsc

import kotlin.math.roundToInt

/**
 * Running Speed and Cadence (0x1814) values the phone serves as a virtual
 * foot pod, so a Garmin watch records treadmill speed and distance.
 *
 * RSC Measurement (0x2A53), little-endian:
 * flags u8 | speed u16 (1/256 m/s) | cadence u8 (steps/min)
 * | [stride u16 (1/100 m)] | [total distance u32 (1/10 m)]
 */
data class RscMeasurement(
    val speedMps: Double,
    val cadenceSpm: Int,
    val strideM: Double? = null,
    val totalDistanceM: Double? = null,
    val running: Boolean = false,
) {
    fun encode(): ByteArray {
        var flags = 0
        if (strideM != null) flags = flags or FLAG_STRIDE
        if (totalDistanceM != null) flags = flags or FLAG_DISTANCE
        if (running) flags = flags or FLAG_RUNNING
        val out = ArrayList<Byte>(10)
        out += flags.toByte()
        val speed = (speedMps * 256).roundToInt().coerceIn(0, 0xFFFF)
        out += (speed and 0xFF).toByte()
        out += (speed shr 8).toByte()
        out += cadenceSpm.coerceIn(0, 0xFF).toByte()
        strideM?.let {
            val v = (it * 100).roundToInt().coerceIn(0, 0xFFFF)
            out += (v and 0xFF).toByte()
            out += (v shr 8).toByte()
        }
        totalDistanceM?.let {
            val v = (it * 10).toLong().coerceIn(0, 0xFFFF_FFFFL)
            for (i in 0 until 4) out += ((v shr (8 * i)) and 0xFF).toByte()
        }
        return out.toByteArray()
    }

    companion object {
        const val FLAG_STRIDE = 0x01
        const val FLAG_DISTANCE = 0x02
        const val FLAG_RUNNING = 0x04

        /** RSC Feature (0x2A54): stride, total distance and walking/running status supported. */
        val FEATURE: ByteArray = byteArrayOf(0x07, 0x00)

        /** Sensor Location (0x2A5D): 1 = top of shoe. */
        val SENSOR_LOCATION_TOP_OF_SHOE: ByteArray = byteArrayOf(0x01)

        /** Treadmills do not measure cadence; estimate it from speed. */
        const val RUNNING_FROM_KMH = 7.5

        /**
         * Typical step rate: walking about 100–130 spm, running 150–185 spm.
         * Good enough for the watch to show plausible values; speed and
         * distance (what matters for the record) are exact.
         */
        fun estimateCadence(kmh: Double): Int = when {
            kmh < 0.5 -> 0
            kmh < RUNNING_FROM_KMH -> (80 + 7 * kmh).roundToInt()
            else -> (150 + 2.5 * (kmh - RUNNING_FROM_KMH)).roundToInt().coerceAtMost(190)
        }

        fun fromTreadmill(kmh: Double, totalDistanceKm: Double): RscMeasurement {
            val mps = kmh / 3.6
            val cadence = estimateCadence(kmh)
            // RSC "stride" is the distance per step at this cadence.
            val stride = if (cadence > 0) mps * 60.0 / cadence else 0.0
            return RscMeasurement(
                speedMps = mps,
                cadenceSpm = cadence,
                strideM = stride,
                totalDistanceM = totalDistanceKm * 1000.0,
                running = kmh >= RUNNING_FROM_KMH,
            )
        }
    }
}
