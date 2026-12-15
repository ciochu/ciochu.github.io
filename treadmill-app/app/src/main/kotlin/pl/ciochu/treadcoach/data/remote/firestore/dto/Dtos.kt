package pl.ciochu.treadcoach.data.remote.firestore.dto

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

/*
 * Firestore DTOs. Rules for the reflection-based mapper:
 *  - every property is `var` with a default (no-arg constructor + setters);
 *  - Boolean properties named isXxx need @PropertyName on getter AND setter,
 *    otherwise Firestore stores them as "xxx";
 *  - numbers come back as Long/Double; Int/Double properties are coerced.
 */

data class TreadmillDto(
    @DocumentId var id: String = "",
    var name: String = "",
    var bleDeviceId: String = "",
    var protocol: String? = null,
    var ownerUid: String = "",
    var authorizedUserUids: List<String> = emptyList(),
    var totalDistanceKm: Double = 0.0,

    var lastLubricationKm: Double = 0.0,
    var lubricationIntervalKm: Double = 300.0,
    var lastLubricationAt: Timestamp? = null,
    var lastLubricationByUid: String? = null,

    var lastBeltChangeKm: Double = 0.0,
    var beltChangeIntervalKm: Double = 2500.0,
    var lastBeltChangeAt: Timestamp? = null,
    var lastBeltChangeByUid: String? = null,

    var minSpeedKmh: Double = 1.0,
    var maxSpeedKmh: Double = 12.0,

    @ServerTimestamp var createdAt: Timestamp? = null,
    @ServerTimestamp var updatedAt: Timestamp? = null,
)

data class MaintenanceEventDto(
    @DocumentId var id: String = "",
    /** LUBRICATION | BELT_CHANGE */
    var type: String = "",
    var atKm: Double = 0.0,
    var performedByUid: String = "",
    var performedByName: String = "",
    @ServerTimestamp var performedAt: Timestamp? = null,
    var note: String? = null,
)

/** `deviceIndex/{bleKey}`: lets a nearby user find the treadmill id from its BLE address. */
data class DeviceIndexDto(
    var treadmillId: String = "",
)

data class InviteCodeDto(
    @DocumentId var code: String = "",
    var treadmillId: String = "",
    var treadmillName: String = "",
    var createdBy: String = "",
    var expiresAt: Timestamp? = null,
)

data class UserProfileDto(
    @DocumentId var uid: String = "",
    var displayName: String = "",
    var email: String? = null,
    var weightKg: Double? = null,
    var birthYear: Int? = null,
    var maxHr: Int? = null,
    var restingHr: Int? = null,
    /** Five [lo, hi] bpm pairs flattened to 10 numbers (Firestore has no nested arrays). */
    var hrZoneBounds: List<Int>? = null,
    var unitSystem: String = "METRIC",
    var speedStepKmh: Double = 0.1,
    var speedPresetsKmh: List<Double> = listOf(3.0, 5.0, 6.0, 8.0, 10.0),
    var voiceCuesEnabled: Boolean = true,
    var defaultTreadmillId: String? = null,
    @ServerTimestamp var updatedAt: Timestamp? = null,
)

data class ShoeDto(
    @DocumentId var id: String = "",
    var name: String = "",
    var brand: String = "",
    var initialKm: Double = 0.0,
    var currentKm: Double = 0.0,
    var maxKm: Double = 600.0,
    @get:PropertyName("isActive") @set:PropertyName("isActive")
    var isActive: Boolean = true,
    @get:PropertyName("isDefault") @set:PropertyName("isDefault")
    var isDefault: Boolean = false,
    @ServerTimestamp var createdAt: Timestamp? = null,
)

data class WorkoutDto(
    @DocumentId var id: String = "",
    var treadmillId: String? = null,
    var programId: String? = null,
    var programName: String = "",
    /** Named `timestamp` in the spec; `startedAt` is clearer and is what queries order by. */
    var startedAt: Timestamp? = null,
    var durationSec: Int = 0,
    var distanceKm: Double = 0.0,
    var avgSpeedKmh: Double = 0.0,
    var maxSpeedKmh: Double = 0.0,
    var avgHr: Int? = null,
    var maxHr: Int? = null,
    var caloriesKcal: Int? = null,
    var shoeId: String? = null,
    /** Downsampled (≈5 s) chart data; full resolution stays in Room on the recording phone. */
    var telemetry: List<TelemetryPointDto> = emptyList(),
    @ServerTimestamp var syncedAt: Timestamp? = null,
)

/** Short keys keep a 2 h workout (~1 500 points) far below the 1 MiB document limit. */
data class TelemetryPointDto(
    var t: Int = 0, // elapsed seconds
    var v: Double = 0.0, // speed km/h
    var d: Double = 0.0, // distance km
    var hr: Int? = null,
    var inc: Double? = null,
    var cad: Int? = null,
)

data class CustomProgramDto(
    @DocumentId var id: String = "",
    var name: String = "",
    var category: String = "CUSTOM_INTERVALS",
    var description: String = "",
    /** ProgramBlock tree as plain maps (type-discriminated), readable in the console. */
    var blocks: List<Map<String, Any?>> = emptyList(),
    @ServerTimestamp var updatedAt: Timestamp? = null,
)
