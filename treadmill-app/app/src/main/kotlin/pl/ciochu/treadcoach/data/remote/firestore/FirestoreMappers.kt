package pl.ciochu.treadcoach.data.remote.firestore

import com.google.firebase.Timestamp
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import pl.ciochu.treadcoach.data.local.mapper.ProgramJson
import pl.ciochu.treadcoach.data.remote.firestore.dto.CustomProgramDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.MaintenanceEventDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.ShoeDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.TelemetryPointDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.TreadmillDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.UserProfileDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.WorkoutDto
import pl.ciochu.treadcoach.domain.model.HrZones
import pl.ciochu.treadcoach.domain.model.MaintenanceEvent
import pl.ciochu.treadcoach.domain.model.MaintenanceType
import pl.ciochu.treadcoach.domain.model.ServiceCounter
import pl.ciochu.treadcoach.domain.model.Shoe
import pl.ciochu.treadcoach.domain.model.SpeedRange
import pl.ciochu.treadcoach.domain.model.TelemetrySample
import pl.ciochu.treadcoach.domain.model.Treadmill
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.UnitSystem
import pl.ciochu.treadcoach.domain.model.UserProfile
import pl.ciochu.treadcoach.domain.model.Workout
import pl.ciochu.treadcoach.domain.model.program.ProgramBlock
import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import java.time.Instant

// ---------- time ----------

// Timestamp.toInstant() is a member (API 26+, our minSdk).
fun Instant.toTimestamp(): Timestamp = Timestamp(epochSecond, nano)

private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? =
    name?.let { n -> enumValues<E>().firstOrNull { it.name == n } }

// ---------- treadmill ----------

fun TreadmillDto.toDomain() = Treadmill(
    id = id,
    name = name,
    bleDeviceId = bleDeviceId,
    protocol = enumOrNull<TreadmillProtocol>(protocol),
    ownerUid = ownerUid,
    authorizedUserUids = authorizedUserUids,
    totalDistanceKm = totalDistanceKm,
    lubrication = ServiceCounter(
        lastServiceKm = lastLubricationKm,
        intervalKm = lubricationIntervalKm.takeIf { it > 0 } ?: Treadmill.DEFAULT_LUBRICATION_INTERVAL_KM,
        lastServiceAt = lastLubricationAt?.toInstant(),
        lastServiceByUid = lastLubricationByUid,
    ),
    beltChange = ServiceCounter(
        lastServiceKm = lastBeltChangeKm,
        intervalKm = beltChangeIntervalKm.takeIf { it > 0 } ?: Treadmill.DEFAULT_BELT_CHANGE_INTERVAL_KM,
        lastServiceAt = lastBeltChangeAt?.toInstant(),
        lastServiceByUid = lastBeltChangeByUid,
    ),
    speedLimits = runCatching { SpeedRange(minSpeedKmh, maxSpeedKmh) }.getOrDefault(SpeedRange.DEFAULT),
    createdAt = createdAt?.toInstant(),
)

fun Treadmill.toDto() = TreadmillDto(
    id = id,
    name = name,
    bleDeviceId = Treadmill.normalizeBleId(bleDeviceId),
    protocol = protocol?.name,
    ownerUid = ownerUid,
    authorizedUserUids = authorizedUserUids,
    totalDistanceKm = totalDistanceKm,
    lastLubricationKm = lubrication.lastServiceKm,
    lubricationIntervalKm = lubrication.intervalKm,
    lastLubricationAt = lubrication.lastServiceAt?.toTimestamp(),
    lastLubricationByUid = lubrication.lastServiceByUid,
    lastBeltChangeKm = beltChange.lastServiceKm,
    beltChangeIntervalKm = beltChange.intervalKm,
    lastBeltChangeAt = beltChange.lastServiceAt?.toTimestamp(),
    lastBeltChangeByUid = beltChange.lastServiceByUid,
    minSpeedKmh = speedLimits.minKmh,
    maxSpeedKmh = speedLimits.maxKmh,
    createdAt = createdAt?.toTimestamp(),
)

fun MaintenanceEventDto.toDomain(): MaintenanceEvent? {
    val t = enumOrNull<MaintenanceType>(type) ?: return null
    return MaintenanceEvent(
        id = id,
        type = t,
        atKm = atKm,
        performedByUid = performedByUid,
        performedByName = performedByName,
        // Null only for a local pending write before the server timestamp is resolved.
        performedAt = performedAt?.toInstant() ?: Instant.now(),
        note = note,
    )
}

// ---------- user ----------

fun UserProfileDto.toDomain() = UserProfile(
    uid = uid,
    displayName = displayName,
    email = email,
    weightKg = weightKg,
    birthYear = birthYear,
    maxHr = maxHr,
    restingHr = restingHr,
    hrZones = hrZoneBounds
        ?.takeIf { it.size == 10 }
        ?.chunked(2)
        ?.map { (lo, hi) -> lo..hi }
        ?.let(::HrZones),
    unitSystem = enumOrNull<UnitSystem>(unitSystem) ?: UnitSystem.METRIC,
    speedStepKmh = speedStepKmh,
    speedPresetsKmh = speedPresetsKmh,
    voiceCuesEnabled = voiceCuesEnabled,
    defaultTreadmillId = defaultTreadmillId,
)

fun UserProfile.toDto() = UserProfileDto(
    uid = uid,
    displayName = displayName,
    email = email,
    weightKg = weightKg,
    birthYear = birthYear,
    maxHr = maxHr,
    restingHr = restingHr,
    hrZoneBounds = hrZones?.zones?.flatMap { listOf(it.first, it.last) },
    unitSystem = unitSystem.name,
    speedStepKmh = speedStepKmh,
    speedPresetsKmh = speedPresetsKmh,
    voiceCuesEnabled = voiceCuesEnabled,
    defaultTreadmillId = defaultTreadmillId,
)

fun ShoeDto.toDomain() = Shoe(
    id = id,
    name = name,
    brand = brand,
    initialKm = initialKm,
    currentKm = currentKm,
    maxKm = maxKm,
    isActive = isActive,
    isDefault = isDefault,
    createdAt = createdAt?.toInstant(),
)

fun Shoe.toDto() = ShoeDto(
    id = id,
    name = name,
    brand = brand,
    initialKm = initialKm,
    currentKm = currentKm,
    maxKm = maxKm,
    isActive = isActive,
    isDefault = isDefault,
    createdAt = createdAt?.toTimestamp(),
)

// ---------- workouts ----------

fun WorkoutDto.toDomain(userUid: String) = Workout(
    id = id,
    userUid = userUid,
    treadmillId = treadmillId,
    programId = programId,
    programName = programName,
    startedAt = startedAt?.toInstant() ?: Instant.EPOCH,
    durationSec = durationSec,
    distanceKm = distanceKm,
    avgSpeedKmh = avgSpeedKmh,
    maxSpeedKmh = maxSpeedKmh,
    avgHr = avgHr,
    maxHr = maxHr,
    caloriesKcal = caloriesKcal,
    shoeId = shoeId,
    telemetry = telemetry.map { TelemetrySample(it.t, it.v, it.d, it.hr, it.inc, it.cad) },
)

/** [workout.telemetry] should already be downsampled (WorkoutStats.downsample). */
fun Workout.toDto() = WorkoutDto(
    id = id,
    treadmillId = treadmillId,
    programId = programId,
    programName = programName,
    startedAt = startedAt.toTimestamp(),
    durationSec = durationSec,
    distanceKm = distanceKm,
    avgSpeedKmh = avgSpeedKmh,
    maxSpeedKmh = maxSpeedKmh,
    avgHr = avgHr,
    maxHr = maxHr,
    caloriesKcal = caloriesKcal,
    shoeId = shoeId,
    telemetry = telemetry.map {
        TelemetryPointDto(t = it.elapsedSec, v = it.speedKmh, d = it.distanceKm, hr = it.heartRate, inc = it.inclinePercent, cad = it.cadenceSpm)
    },
)

// ---------- programs ----------

private val blocksSerializer = ListSerializer(ProgramBlock.serializer())

fun WorkoutProgram.toDto() = CustomProgramDto(
    id = id,
    name = name,
    category = category.name,
    description = description,
    blocks = (ProgramJson.encodeToJsonElement(blocksSerializer, blocks) as JsonArray)
        .map { @Suppress("UNCHECKED_CAST") (it.toPlain() as Map<String, Any?>) },
)

fun CustomProgramDto.toDomain() = WorkoutProgram(
    id = id,
    name = name,
    category = enumOrNull<ProgramCategory>(category) ?: ProgramCategory.CUSTOM_INTERVALS,
    description = description,
    blocks = ProgramJson.decodeFromJsonElement(blocksSerializer, JsonArray(blocks.map { it.toJsonElement() })),
    isBuiltIn = false,
)

/** JsonElement → values Firestore accepts (Map, List, String, Long, Double, Boolean, null). */
internal fun JsonElement.toPlain(): Any? = when (this) {
    JsonNull -> null
    is JsonObject -> mapValues { it.value.toPlain() }
    is JsonArray -> map { it.toPlain() }
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> booleanOrNull
        longOrNull != null -> longOrNull
        else -> doubleOrNull
    }
}

/** Inverse of [toPlain], for values read back from Firestore. */
internal fun Any?.toJsonElement(): JsonElement = when (this) {
    null -> JsonNull
    is Map<*, *> -> JsonObject(entries.associate { (k, v) -> k.toString() to v.toJsonElement() })
    is List<*> -> JsonArray(map { it.toJsonElement() })
    is String -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    else -> JsonPrimitive(toString())
}
