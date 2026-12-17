package pl.ciochu.treadcoach.data.local.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class SyncStatus {
    /** Workout still running (used for crash recovery). */
    IN_PROGRESS,

    /** Finished, waiting for upload. */
    PENDING,
    SYNCED,

    /** Upload rejected (e.g. rules); kept locally, retried manually. */
    FAILED,
}

@Entity(
    tableName = "workouts",
    indices = [Index("userUid", "startedAtMs"), Index("syncStatus")],
)
data class WorkoutEntity(
    /** Generated on the phone; reused as the Firestore document id so retries are idempotent. */
    @PrimaryKey val id: String,
    val userUid: String,
    val treadmillId: String?,
    val programId: String?,
    val programName: String,
    val startedAtMs: Long,
    val durationSec: Int,
    val distanceKm: Double,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val avgHr: Int?,
    val maxHr: Int?,
    val caloriesKcal: Int?,
    val shoeId: String?,
    val syncStatus: SyncStatus,
    val updatedAtMs: Long,
)

@Entity(
    tableName = "telemetry_samples",
    foreignKeys = [
        ForeignKey(
            entity = WorkoutEntity::class,
            parentColumns = ["id"],
            childColumns = ["workoutId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("workoutId", "elapsedSec")],
)
data class TelemetrySampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val workoutId: String,
    val elapsedSec: Int,
    val speedKmh: Double,
    val distanceKm: Double,
    val heartRate: Int?,
    val inclinePercent: Double?,
    val cadenceSpm: Int?,
)

data class WorkoutWithTelemetry(
    @Embedded val workout: WorkoutEntity,
    @Relation(parentColumn = "id", entityColumn = "workoutId")
    val samples: List<TelemetrySampleEntity>,
)

/** Cache of `users/{uid}/customPrograms` so programs work offline. Blocks stored as JSON. */
@Entity(tableName = "custom_programs", indices = [Index("ownerUid")])
data class CustomProgramEntity(
    @PrimaryKey val id: String,
    val ownerUid: String,
    val name: String,
    val category: String,
    val description: String,
    val blocksJson: String,
    val updatedAtMs: Long,
    val syncStatus: SyncStatus,
)

/** Treadmills and sensors this phone has connected to; enables auto-reconnect. */
@Entity(tableName = "known_devices")
data class KnownDeviceEntity(
    @PrimaryKey val address: String,
    val name: String?,
    val kind: DeviceKind,
    /** FTMS / FITSHOW for treadmills, null for sensors. */
    val protocol: String?,
    /** Linked Firestore treadmill, once registered or joined. */
    val treadmillId: String?,
    val lastConnectedAtMs: Long,
    val autoConnect: Boolean = true,
)

enum class DeviceKind { TREADMILL, HEART_RATE }
