package pl.ciochu.treadcoach.domain.model

/** Per-user settings stored in `users/{uid}`. */
data class UserProfile(
    val uid: String,
    val displayName: String,
    val email: String?,
    val weightKg: Double? = null,
    val birthYear: Int? = null,
    val maxHr: Int? = null,
    val restingHr: Int? = null,
    val hrZones: HrZones? = null,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    /** Step used by the +/- buttons on the dashboard: 0.1 or 0.5 km/h. */
    val speedStepKmh: Double = 0.1,
    val speedPresetsKmh: List<Double> = DEFAULT_PRESETS,
    val voiceCuesEnabled: Boolean = true,
    val defaultTreadmillId: String? = null,
) {
    /** Explicit zones win; otherwise derived from max HR (or 220 − age as a last resort). */
    fun effectiveHrZones(currentYear: Int): HrZones? =
        hrZones ?: (maxHr ?: birthYear?.let { 220 - (currentYear - it) })?.let(HrZones::fromMaxHr)

    companion object {
        val DEFAULT_PRESETS = listOf(3.0, 5.0, 6.0, 8.0, 10.0)
    }
}

enum class UnitSystem { METRIC, IMPERIAL }

/**
 * Five heart-rate zones, each given as an inclusive bpm range.
 * Zone numbers are 1-based, as on Garmin watches.
 */
data class HrZones(val zones: List<IntRange>) {
    init {
        require(zones.size == 5) { "Expected 5 HR zones, got ${zones.size}" }
    }

    fun zone(number: Int): IntRange = zones[number - 1]

    /** Zone number (1–5) for [bpm], or null when below zone 1. Above zone 5 still reports 5. */
    fun zoneOf(bpm: Int): Int? = when {
        bpm < zones.first().first -> null
        bpm > zones.last().last -> 5
        else -> zones.indexOfFirst { bpm in it }.takeIf { it >= 0 }?.plus(1)
    }

    companion object {
        /** Classic %HRmax model: 50-60-70-80-90-100 %. */
        fun fromMaxHr(maxHr: Int): HrZones {
            val bounds = listOf(0.5, 0.6, 0.7, 0.8, 0.9, 1.0).map { (it * maxHr).toInt() }
            return HrZones((0 until 5).map { i ->
                val lo = if (i == 0) bounds[0] else bounds[i] + 1
                lo..bounds[i + 1]
            })
        }
    }
}
