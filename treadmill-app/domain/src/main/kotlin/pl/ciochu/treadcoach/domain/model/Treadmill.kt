package pl.ciochu.treadcoach.domain.model

import java.time.Instant

/**
 * A physical treadmill shared by several users.
 *
 * [totalDistanceKm] is the shared odometer: every user's workout adds to it, and
 * the service counters below are measured against it.
 */
data class Treadmill(
    val id: String,
    val name: String,
    /** BLE address as seen by Android at scan time (normalized to upper case, `AA:BB:CC:DD:EE:FF`). */
    val bleDeviceId: String,
    val protocol: TreadmillProtocol?,
    val ownerUid: String,
    val authorizedUserUids: List<String>,
    val totalDistanceKm: Double,
    val lubrication: ServiceCounter,
    val beltChange: ServiceCounter,
    val speedLimits: SpeedRange = SpeedRange.DEFAULT,
    val createdAt: Instant? = null,
) {
    fun isOwner(uid: String): Boolean = ownerUid == uid
    fun canUse(uid: String): Boolean = isOwner(uid) || uid in authorizedUserUids

    companion object {
        const val DEFAULT_LUBRICATION_INTERVAL_KM = 300.0
        const val DEFAULT_BELT_CHANGE_INTERVAL_KM = 2500.0

        fun normalizeBleId(raw: String): String = raw.trim().uppercase()
    }
}

/** How the app talks to the treadmill. Detected from advertised GATT service UUIDs. */
enum class TreadmillProtocol {
    /** Bluetooth SIG Fitness Machine Service (0x1826). */
    FTMS,

    /** Proprietary FitShow module (0xFFF0), XOR-checksummed frames. */
    FITSHOW,
}

data class SpeedRange(val minKmh: Double, val maxKmh: Double) {
    init {
        require(minKmh >= 0.0 && maxKmh > minKmh) { "Invalid speed range $minKmh..$maxKmh" }
    }

    fun clamp(kmh: Double): Double = kmh.coerceIn(minKmh, maxKmh)

    /**
     * Rounds to the machine's increment, then clamps. Avoids float noise such
     * as 8.299999 being sent as 829 instead of 830 hundredths.
     */
    fun snap(kmh: Double, incrementKmh: Double): Double {
        val inc = incrementKmh.takeIf { it > 0 } ?: 0.1
        val stepped = kotlin.math.round(kmh / inc) * inc
        return clamp(kotlin.math.round(stepped * 100) / 100.0)
    }

    companion object {
        /**
         * Conservative fallback used until FTMS Supported Speed Range (0x2AD4) is read.
         * The Corciano Giro module reports 1.0–15.0 km/h there.
         */
        val DEFAULT = SpeedRange(minKmh = 1.0, maxKmh = 12.0)
    }
}

/**
 * A periodic maintenance task measured in shared treadmill kilometres
 * (belt lubrication, belt replacement).
 */
data class ServiceCounter(
    val lastServiceKm: Double,
    val intervalKm: Double,
    val lastServiceAt: Instant? = null,
    val lastServiceByUid: String? = null,
) {
    init {
        require(intervalKm > 0.0) { "intervalKm must be positive" }
    }

    fun kmSinceService(totalKm: Double): Double = (totalKm - lastServiceKm).coerceAtLeast(0.0)

    fun kmRemaining(totalKm: Double): Double = intervalKm - kmSinceService(totalKm)

    /** 0.0 right after service, 1.0 when due; can exceed 1.0 when overdue. */
    fun progress(totalKm: Double): Double = kmSinceService(totalKm) / intervalKm

    fun status(totalKm: Double): ServiceStatus {
        val p = progress(totalKm)
        return when {
            p >= 1.0 -> ServiceStatus.OVERDUE
            p >= DUE_SOON_THRESHOLD -> ServiceStatus.DUE_SOON
            else -> ServiceStatus.OK
        }
    }

    companion object {
        const val DUE_SOON_THRESHOLD = 0.9
    }
}

enum class ServiceStatus { OK, DUE_SOON, OVERDUE }

enum class MaintenanceType { LUBRICATION, BELT_CHANGE }

/** One entry in a treadmill's service history (`treadmills/{id}/maintenanceLog`). */
data class MaintenanceEvent(
    val id: String,
    val type: MaintenanceType,
    val atKm: Double,
    val performedByUid: String,
    val performedByName: String,
    val performedAt: Instant,
    val note: String? = null,
)
