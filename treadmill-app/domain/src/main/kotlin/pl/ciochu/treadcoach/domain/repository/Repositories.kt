package pl.ciochu.treadcoach.domain.repository

import kotlinx.coroutines.flow.Flow
import pl.ciochu.treadcoach.domain.model.MaintenanceEvent
import pl.ciochu.treadcoach.domain.model.MaintenanceType
import pl.ciochu.treadcoach.domain.model.Shoe
import pl.ciochu.treadcoach.domain.model.Treadmill
import pl.ciochu.treadcoach.domain.model.UserProfile
import pl.ciochu.treadcoach.domain.model.Workout
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram

/*
 * Contracts implemented in :app (data layer). Flows emit cached data first
 * (Room / Firestore offline cache) and then server updates.
 */

interface AuthRepository {
    /** Signed-in user's uid, or null. */
    val currentUid: Flow<String?>
    suspend fun signInWithGoogle(idToken: String): Result<String>
    suspend fun signInWithEmail(email: String, password: String): Result<String>
    suspend fun register(email: String, password: String, displayName: String): Result<String>
    suspend fun signOut()
}

interface UserRepository {
    fun observeProfile(uid: String): Flow<UserProfile?>
    suspend fun saveProfile(profile: UserProfile)
}

interface TreadmillRepository {
    /** Treadmills the user owns or was invited to. */
    fun observeMyTreadmills(uid: String): Flow<List<Treadmill>>
    fun observeTreadmill(treadmillId: String): Flow<Treadmill?>

    /** Registers a newly paired treadmill with the current user as owner. */
    suspend fun register(treadmill: Treadmill): Result<String>

    /** Creates a short-lived invite code other users can enter to join. */
    suspend fun createInviteCode(treadmillId: String): Result<String>
    suspend fun joinWithInviteCode(code: String): Result<Treadmill>

    /** Joins a treadmill found nearby by its BLE ID (physical presence acts as proof). */
    suspend fun joinWithBleId(bleDeviceId: String): Result<Treadmill>

    fun observeMaintenanceLog(treadmillId: String): Flow<List<MaintenanceEvent>>

    /** Resets the given counter at the current odometer value and logs who did it. */
    suspend fun confirmMaintenance(treadmillId: String, type: MaintenanceType, note: String?): Result<Unit>
}

interface ShoeRepository {
    fun observeShoes(uid: String): Flow<List<Shoe>>
    suspend fun upsert(uid: String, shoe: Shoe): Result<String>
    suspend fun setDefault(uid: String, shoeId: String): Result<Unit>
    suspend fun retire(uid: String, shoeId: String): Result<Unit>
}

interface WorkoutRepository {
    fun observeWorkouts(uid: String): Flow<List<Workout>>
    suspend fun getWorkout(uid: String, workoutId: String): Workout?

    /**
     * Persists a finished workout locally, then syncs it in one batch:
     * workout document, shoe km increment and shared treadmill odometer increment.
     */
    suspend fun saveFinishedWorkout(workout: Workout): Result<String>

    /** Re-tries uploads of workouts saved while offline. */
    suspend fun syncPending(): Int
}

interface ProgramRepository {
    fun builtInPrograms(): List<WorkoutProgram>
    fun observeCustomPrograms(uid: String): Flow<List<WorkoutProgram>>
    suspend fun saveCustomProgram(uid: String, program: WorkoutProgram): Result<String>
    suspend fun deleteCustomProgram(uid: String, programId: String): Result<Unit>
}
