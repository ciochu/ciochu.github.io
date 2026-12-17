package pl.ciochu.treadcoach.core.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import pl.ciochu.treadcoach.data.local.TreadCoachDatabase
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.dao.ProgramDao
import pl.ciochu.treadcoach.data.local.dao.WorkoutDao
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): TreadCoachDatabase =
        Room.databaseBuilder(context, TreadCoachDatabase::class.java, TreadCoachDatabase.NAME)
            .build()

    @Provides
    fun provideWorkoutDao(db: TreadCoachDatabase): WorkoutDao = db.workoutDao()

    @Provides
    fun provideProgramDao(db: TreadCoachDatabase): ProgramDao = db.programDao()

    @Provides
    fun provideKnownDeviceDao(db: TreadCoachDatabase): KnownDeviceDao = db.knownDeviceDao()
}
