package pl.ciochu.treadcoach.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import pl.ciochu.treadcoach.data.local.entity.CustomProgramEntity
import pl.ciochu.treadcoach.data.local.entity.DeviceKind
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.data.local.entity.SyncStatus
import pl.ciochu.treadcoach.data.local.entity.TelemetrySampleEntity
import pl.ciochu.treadcoach.data.local.entity.WorkoutEntity
import pl.ciochu.treadcoach.data.local.entity.WorkoutWithTelemetry

@Dao
interface WorkoutDao {
    @Upsert
    suspend fun upsert(workout: WorkoutEntity)

    @Insert
    suspend fun insertSamples(samples: List<TelemetrySampleEntity>)

    @Query("SELECT * FROM workouts WHERE userUid = :uid AND syncStatus != 'IN_PROGRESS' ORDER BY startedAtMs DESC")
    fun observeFinished(uid: String): Flow<List<WorkoutEntity>>

    @Transaction
    @Query("SELECT * FROM workouts WHERE id = :id")
    suspend fun getWithTelemetry(id: String): WorkoutWithTelemetry?

    @Query("SELECT * FROM workouts WHERE syncStatus = :status")
    suspend fun byStatus(status: SyncStatus): List<WorkoutEntity>

    /** A workout left IN_PROGRESS means the process died mid-session. */
    @Query("SELECT * FROM workouts WHERE syncStatus = 'IN_PROGRESS' LIMIT 1")
    suspend fun findInterrupted(): WorkoutEntity?

    @Query("UPDATE workouts SET syncStatus = :status, updatedAtMs = :now WHERE id = :id")
    suspend fun setStatus(id: String, status: SyncStatus, now: Long)

    @Query("DELETE FROM workouts WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM telemetry_samples WHERE workoutId = :id ORDER BY elapsedSec")
    suspend fun samples(id: String): List<TelemetrySampleEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM workouts WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    @Query("SELECT COUNT(*) FROM workouts WHERE syncStatus IN ('PENDING', 'FAILED')")
    fun observeUnsyncedCount(): Flow<Int>

    @Query("UPDATE workouts SET syncStatus = 'PENDING' WHERE syncStatus = 'FAILED'")
    suspend fun retryFailed()
}

@Dao
interface ProgramDao {
    @Query("SELECT * FROM custom_programs WHERE ownerUid = :uid ORDER BY name")
    fun observe(uid: String): Flow<List<CustomProgramEntity>>

    @Query("SELECT * FROM custom_programs WHERE id = :id")
    suspend fun byId(id: String): CustomProgramEntity?

    @Upsert
    suspend fun upsert(program: CustomProgramEntity)

    @Upsert
    suspend fun upsertAll(programs: List<CustomProgramEntity>)

    @Query("DELETE FROM custom_programs WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM custom_programs WHERE syncStatus = :status")
    suspend fun byStatus(status: SyncStatus): List<CustomProgramEntity>

    @Query("UPDATE custom_programs SET syncStatus = :status WHERE id = :id")
    suspend fun setStatus(id: String, status: SyncStatus)
}

@Dao
interface KnownDeviceDao {
    @Query("SELECT * FROM known_devices WHERE kind = :kind ORDER BY lastConnectedAtMs DESC")
    fun observe(kind: DeviceKind): Flow<List<KnownDeviceEntity>>

    @Query("SELECT * FROM known_devices WHERE kind = :kind AND autoConnect = 1 ORDER BY lastConnectedAtMs DESC LIMIT 1")
    suspend fun lastAutoConnect(kind: DeviceKind): KnownDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: KnownDeviceEntity)

    @Query("DELETE FROM known_devices WHERE address = :address")
    suspend fun forget(address: String)

    @Query("SELECT * FROM known_devices WHERE address = :address")
    suspend fun byAddress(address: String): KnownDeviceEntity?

    /** Links a paired treadmill to its shared Firestore document. */
    @Query("UPDATE known_devices SET treadmillId = :treadmillId WHERE address = :address")
    suspend fun linkTreadmill(address: String, treadmillId: String?)

    @Query("SELECT * FROM known_devices WHERE kind = 'TREADMILL' AND treadmillId IS NOT NULL")
    fun observeLinkedTreadmills(): Flow<List<KnownDeviceEntity>>
}
