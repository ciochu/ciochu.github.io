package pl.ciochu.treadcoach.data.local.mapper

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import pl.ciochu.treadcoach.data.local.entity.CustomProgramEntity
import pl.ciochu.treadcoach.data.local.entity.SyncStatus
import pl.ciochu.treadcoach.data.local.entity.TelemetrySampleEntity
import pl.ciochu.treadcoach.data.local.entity.WorkoutEntity
import pl.ciochu.treadcoach.data.local.entity.WorkoutWithTelemetry
import pl.ciochu.treadcoach.domain.model.TelemetrySample
import pl.ciochu.treadcoach.domain.model.Workout
import pl.ciochu.treadcoach.domain.model.program.ProgramBlock
import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import java.time.Instant

internal val ProgramJson = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true // forward compatibility with newer app versions
}

private val blocksSerializer = ListSerializer(ProgramBlock.serializer())

fun WorkoutEntity.toDomain(samples: List<TelemetrySampleEntity> = emptyList()) = Workout(
    id = id,
    userUid = userUid,
    treadmillId = treadmillId,
    programId = programId,
    programName = programName,
    startedAt = Instant.ofEpochMilli(startedAtMs),
    durationSec = durationSec,
    distanceKm = distanceKm,
    avgSpeedKmh = avgSpeedKmh,
    maxSpeedKmh = maxSpeedKmh,
    avgHr = avgHr,
    maxHr = maxHr,
    caloriesKcal = caloriesKcal,
    shoeId = shoeId,
    telemetry = samples.sortedBy { it.elapsedSec }.map { it.toDomain() },
)

fun WorkoutWithTelemetry.toDomain() = workout.toDomain(samples)

fun Workout.toEntity(status: SyncStatus, now: Long = System.currentTimeMillis()) = WorkoutEntity(
    id = id,
    userUid = userUid,
    treadmillId = treadmillId,
    programId = programId,
    programName = programName,
    startedAtMs = startedAt.toEpochMilli(),
    durationSec = durationSec,
    distanceKm = distanceKm,
    avgSpeedKmh = avgSpeedKmh,
    maxSpeedKmh = maxSpeedKmh,
    avgHr = avgHr,
    maxHr = maxHr,
    caloriesKcal = caloriesKcal,
    shoeId = shoeId,
    syncStatus = status,
    updatedAtMs = now,
)

fun TelemetrySampleEntity.toDomain() = TelemetrySample(
    elapsedSec = elapsedSec,
    speedKmh = speedKmh,
    distanceKm = distanceKm,
    heartRate = heartRate,
    inclinePercent = inclinePercent,
    cadenceSpm = cadenceSpm,
)

fun TelemetrySample.toEntity(workoutId: String) = TelemetrySampleEntity(
    workoutId = workoutId,
    elapsedSec = elapsedSec,
    speedKmh = speedKmh,
    distanceKm = distanceKm,
    heartRate = heartRate,
    inclinePercent = inclinePercent,
    cadenceSpm = cadenceSpm,
)

fun CustomProgramEntity.toDomain() = WorkoutProgram(
    id = id,
    name = name,
    category = runCatching { ProgramCategory.valueOf(category) }.getOrDefault(ProgramCategory.CUSTOM_INTERVALS),
    description = description,
    blocks = ProgramJson.decodeFromString(blocksSerializer, blocksJson),
    isBuiltIn = false,
)

fun WorkoutProgram.toEntity(ownerUid: String, status: SyncStatus, now: Long = System.currentTimeMillis()) =
    CustomProgramEntity(
        id = id,
        ownerUid = ownerUid,
        name = name,
        category = category.name,
        description = description,
        blocksJson = ProgramJson.encodeToString(blocksSerializer, blocks),
        updatedAtMs = now,
        syncStatus = status,
    )
