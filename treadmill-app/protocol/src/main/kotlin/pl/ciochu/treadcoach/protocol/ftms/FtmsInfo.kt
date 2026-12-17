package pl.ciochu.treadcoach.protocol.ftms

import pl.ciochu.treadcoach.protocol.ByteReader

/** Supported Speed Range (0x2AD4): uint16 min, max, increment in 0.01 km/h. */
data class FtmsSpeedRange(val minKmh: Double, val maxKmh: Double, val incrementKmh: Double) {
    companion object {
        fun parse(bytes: ByteArray): FtmsSpeedRange? {
            val r = ByteReader(bytes)
            if (!r.has(6)) return null
            val min = r.u16() / 100.0
            val max = r.u16() / 100.0
            val inc = r.u16() / 100.0
            return if (max > min) FtmsSpeedRange(min, max, inc.takeIf { it > 0 } ?: 0.1) else null
        }
    }
}

/** Supported Inclination Range (0x2AD5): sint16 min, sint16 max, uint16 increment in 0.1 %. */
data class FtmsInclineRange(val minPercent: Double, val maxPercent: Double, val incrementPercent: Double) {
    companion object {
        fun parse(bytes: ByteArray): FtmsInclineRange? {
            val r = ByteReader(bytes)
            if (!r.has(6)) return null
            val min = r.s16() / 10.0
            val max = r.s16() / 10.0
            val inc = r.u16() / 10.0
            return if (max >= min) FtmsInclineRange(min, max, inc.takeIf { it > 0 } ?: 0.5) else null
        }
    }
}

/** Fitness Machine Feature (0x2ACC): two uint32 bit fields. */
data class FtmsFeatures(val machine: Long, val targets: Long) {
    val machineFeatureNames: List<String> get() = names(machine, MACHINE_BITS)
    val targetFeatureNames: List<String> get() = names(targets, TARGET_BITS)

    val supportsSpeedTarget: Boolean get() = targets and 1L != 0L
    val supportsInclineTarget: Boolean get() = targets and 2L != 0L

    companion object {
        private val MACHINE_BITS = listOf(
            "Average Speed", "Cadence", "Total Distance", "Inclination", "Elevation Gain", "Pace",
            "Step Count", "Resistance Level", "Stride Count", "Expended Energy", "Heart Rate",
            "Metabolic Equivalent", "Elapsed Time", "Remaining Time", "Power Measurement",
            "Force on Belt and Power Output", "User Data Retention",
        )
        private val TARGET_BITS = listOf(
            "Speed Target", "Inclination Target", "Resistance Target", "Power Target",
            "Heart Rate Target", "Expended Energy Target", "Step Number Target", "Stride Number Target",
            "Distance Target", "Training Time Target", "Time in 2 HR Zones", "Time in 3 HR Zones",
            "Time in 5 HR Zones", "Indoor Bike Simulation", "Wheel Circumference",
            "Spin Down Control", "Targeted Cadence",
        )

        private fun names(bits: Long, table: List<String>) =
            table.filterIndexed { i, _ -> bits and (1L shl i) != 0L }

        fun parse(bytes: ByteArray): FtmsFeatures? {
            val r = ByteReader(bytes)
            if (!r.has(8)) return null
            return FtmsFeatures(r.u32(), r.u32())
        }
    }
}

/** Fitness Machine Status (0x2ADA): events the machine reports on its own. */
sealed interface FtmsStatus {
    data object Reset : FtmsStatus
    data class StoppedOrPaused(val paused: Boolean) : FtmsStatus
    data object StoppedBySafetyKey : FtmsStatus
    data object StartedOrResumed : FtmsStatus
    data class TargetSpeedChanged(val kmh: Double) : FtmsStatus
    data class TargetInclineChanged(val percent: Double) : FtmsStatus
    data object ControlPermissionLost : FtmsStatus
    data class Other(val opCode: Int) : FtmsStatus

    companion object {
        fun parse(bytes: ByteArray): FtmsStatus? {
            val r = ByteReader(bytes)
            if (!r.has(1)) return null
            return when (val op = r.u8()) {
                0x01 -> Reset
                0x02 -> StoppedOrPaused(paused = r.has(1) && r.u8() == 0x02)
                0x03 -> StoppedBySafetyKey
                0x04 -> StartedOrResumed
                0x05 -> if (r.has(2)) TargetSpeedChanged(r.u16() / 100.0) else Other(op)
                0x06 -> if (r.has(2)) TargetInclineChanged(r.s16() / 10.0) else Other(op)
                0xFF -> ControlPermissionLost
                else -> Other(op)
            }
        }
    }
}
