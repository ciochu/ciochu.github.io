package pl.ciochu.treadcoach.domain.model

import java.time.Instant

/** A pair of shoes in `users/{uid}/shoes/{shoeId}`. */
data class Shoe(
    val id: String,
    val name: String,
    val brand: String,
    /** Kilometres the pair already had when added to the app. */
    val initialKm: Double,
    /** Total kilometres, including [initialKm]. */
    val currentKm: Double,
    val maxKm: Double,
    /** Not retired. Inactive pairs are kept for history but hidden from the picker. */
    val isActive: Boolean = true,
    /** Pre-selected in the picker before a workout. At most one per user. */
    val isDefault: Boolean = false,
    val createdAt: Instant? = null,
) {
    val wear: Double get() = if (maxKm > 0) currentKm / maxKm else 0.0

    val wearStatus: ServiceStatus
        get() = when {
            wear >= 1.0 -> ServiceStatus.OVERDUE
            wear >= WARN_THRESHOLD -> ServiceStatus.DUE_SOON
            else -> ServiceStatus.OK
        }

    val kmInApp: Double get() = (currentKm - initialKm).coerceAtLeast(0.0)

    companion object {
        const val WARN_THRESHOLD = 0.85
        const val DEFAULT_MAX_KM = 600.0
    }
}
