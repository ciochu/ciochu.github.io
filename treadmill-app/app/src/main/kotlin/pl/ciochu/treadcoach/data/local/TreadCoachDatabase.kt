package pl.ciochu.treadcoach.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.dao.ProgramDao
import pl.ciochu.treadcoach.data.local.dao.WorkoutDao
import pl.ciochu.treadcoach.data.local.entity.CustomProgramEntity
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.data.local.entity.TelemetrySampleEntity
import pl.ciochu.treadcoach.data.local.entity.WorkoutEntity

/**
 * Local store. Room is the source of truth during a workout (full-resolution
 * telemetry written every second, survives process death) and the outbox for
 * workouts not yet uploaded. Shared data (treadmills, shoes, profiles) is read
 * from Firestore, which has its own offline cache.
 */
@Database(
    entities = [
        WorkoutEntity::class,
        TelemetrySampleEntity::class,
        CustomProgramEntity::class,
        KnownDeviceEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class TreadCoachDatabase : RoomDatabase() {
    abstract fun workoutDao(): WorkoutDao
    abstract fun programDao(): ProgramDao
    abstract fun knownDeviceDao(): KnownDeviceDao

    companion object {
        const val NAME = "treadcoach.db"
    }
}
