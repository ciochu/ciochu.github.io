package pl.ciochu.treadcoach.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Velocity
import dagger.hilt.android.qualifiers.ApplicationContext
import pl.ciochu.treadcoach.data.local.dao.WorkoutDao
import pl.ciochu.treadcoach.data.local.mapper.toDomain
import pl.ciochu.treadcoach.domain.model.WorkoutStats
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Writes a finished workout to Health Connect as a treadmill exercise session
 * with distance, speed and heart-rate series. Record ids are derived from the
 * workout id, so exporting twice updates instead of duplicating.
 */
@Singleton
class HealthConnectExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workoutDao: WorkoutDao,
) {
    enum class Availability { AVAILABLE, NEEDS_UPDATE, NOT_INSTALLED }

    /** Permissions the export needs (a subset of AppPermissions.healthConnect). */
    val writePermissions: Set<String> = setOf(
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getWritePermission(SpeedRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
    )

    fun availability(): Availability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Availability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.NEEDS_UPDATE
        else -> Availability.NOT_INSTALLED
    }

    private fun client(): HealthConnectClient? =
        if (availability() == Availability.AVAILABLE) HealthConnectClient.getOrCreate(context) else null

    suspend fun hasPermissions(): Boolean {
        val c = client() ?: return false
        return c.permissionController.getGrantedPermissions().containsAll(writePermissions)
    }

    /** Exports workout [id]; returns an error message or null on success. */
    suspend fun export(id: String): String? {
        val c = client() ?: return "Health Connect niedostępny"
        if (!hasPermissions()) return "Brak uprawnień Health Connect"
        val w = workoutDao.getWithTelemetry(id) ?: return "Nie znaleziono treningu"
        if (w.workout.durationSec <= 0) return "Pusty trening"
        val records = buildRecords(
            id = id,
            title = w.workout.programName,
            start = Instant.ofEpochMilli(w.workout.startedAtMs),
            durationSec = w.workout.durationSec,
            distanceKm = w.workout.distanceKm,
            caloriesKcal = w.workout.caloriesKcal,
            samples = WorkoutStats.downsample(w.samples.map { it.toDomain() }, stepSec = 5),
        )
        return runCatching { c.insertRecords(records) }.exceptionOrNull()?.let { "Health Connect: ${it.message}" }
    }

    companion object {
        private val PHONE = Device(type = Device.TYPE_PHONE)

        fun buildRecords(
            id: String,
            title: String,
            start: Instant,
            durationSec: Int,
            distanceKm: Double,
            caloriesKcal: Int?,
            samples: List<pl.ciochu.treadcoach.domain.model.TelemetrySample>,
        ): List<Record> {
            val end = start.plusSeconds(durationSec.toLong())
            val zone = ZoneId.systemDefault().rules.getOffset(start)
            fun meta(suffix: String) = Metadata.activelyRecorded(PHONE, "treadcoach-$id-$suffix", 1)
            fun at(sec: Int): Instant = start.plusSeconds(sec.toLong().coerceIn(0, durationSec.toLong()))
            val inRange = samples.filter { it.elapsedSec in 0..durationSec }

            return buildList {
                add(
                    ExerciseSessionRecord(
                        startTime = start, startZoneOffset = zone, endTime = end, endZoneOffset = zone,
                        metadata = meta("session"),
                        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
                        title = title,
                    ),
                )
                if (distanceKm > 0) {
                    add(DistanceRecord(start, zone, end, zone, Length.kilometers(distanceKm), meta("distance")))
                }
                val speed = inRange.map { SpeedRecord.Sample(at(it.elapsedSec), Velocity.kilometersPerHour(it.speedKmh)) }
                    .distinctBy { it.time }
                if (speed.isNotEmpty()) add(SpeedRecord(start, zone, end, zone, speed, meta("speed")))
                val hr = inRange.mapNotNull { s -> s.heartRate?.takeIf { it in 30..240 }?.let { HeartRateRecord.Sample(at(s.elapsedSec), it.toLong()) } }
                    .distinctBy { it.time }
                if (hr.isNotEmpty()) add(HeartRateRecord(start, zone, end, zone, hr, meta("hr")))
                caloriesKcal?.takeIf { it > 0 }?.let {
                    add(TotalCaloriesBurnedRecord(start, zone, end, zone, Energy.kilocalories(it.toDouble()), meta("kcal")))
                }
            }
        }
    }
}
