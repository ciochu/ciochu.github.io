package pl.ciochu.treadcoach.data.sync

import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.dao.ProgramDao
import pl.ciochu.treadcoach.data.local.dao.WorkoutDao
import pl.ciochu.treadcoach.data.local.entity.SyncStatus
import pl.ciochu.treadcoach.data.local.mapper.toDomain
import pl.ciochu.treadcoach.data.local.mapper.toEntity
import pl.ciochu.treadcoach.data.remote.FirebaseGate
import pl.ciochu.treadcoach.data.remote.auth.AuthManager
import pl.ciochu.treadcoach.data.remote.auth.SignedInUser
import pl.ciochu.treadcoach.data.remote.firestore.FirestorePaths
import pl.ciochu.treadcoach.data.remote.firestore.FirestorePaths.Fields
import pl.ciochu.treadcoach.data.remote.firestore.dto.CustomProgramDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.UserProfileDto
import pl.ciochu.treadcoach.data.remote.firestore.dto.WorkoutDto
import pl.ciochu.treadcoach.data.remote.firestore.toDomain
import pl.ciochu.treadcoach.data.remote.firestore.toDto
import pl.ciochu.treadcoach.data.repository.LocalUser
import pl.ciochu.treadcoach.domain.model.WorkoutStats
import pl.ciochu.treadcoach.settings.UserPreferences
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Moves local data to and from Firestore for the signed-in user.
 *
 * Room stays the source of truth on the phone (rows are owned by
 * [LocalUser.UID]); the cloud copy lives under `users/{auth uid}`.
 *
 * A finished workout goes up in ONE batch: the workout document, `+km` on the
 * shoe and `+km` on the shared treadmill odometer (if the treadmill is linked).
 * The batch is handed to Firestore's persistent write queue and the row is
 * marked SYNCED at once: the SDK delivers it even after a restart, and not
 * re-sending avoids counting the same kilometres twice. A rules rejection
 * marks the row FAILED.
 */
@Singleton
class SyncManager @Inject constructor(
    private val gate: FirebaseGate,
    private val auth: AuthManager,
    private val workouts: WorkoutDao,
    private val programs: ProgramDao,
    private val knownDevices: KnownDeviceDao,
    private val prefs: UserPreferences,
    @ApplicationScope private val scope: CoroutineScope,
) {
    sealed interface Status {
        data object Idle : Status
        data object Running : Status
        data class Done(val uploaded: Int, val downloaded: Int, val atMs: Long) : Status
        data class Error(val message: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    val unsyncedCount = workouts.observeUnsyncedCount()

    private val lock = Mutex()
    private var started = false

    @OptIn(FlowPreview::class)
    fun start() {
        if (started || !gate.available) return
        started = true
        // Full sync on every sign-in (and at start when already signed in).
        scope.launch {
            auth.user.map { it?.uid }.distinctUntilChanged().filterNotNull().collect {
                auth.user.value?.let { u -> pullProfile(u) }
                syncNow()
            }
        }
        // Push settings changes to the profile.
        scope.launch {
            prefs.prefs.drop(1).debounce(3_000).collect { auth.user.value?.let { u -> pushProfile(u) } }
        }
    }

    fun requestSync() {
        scope.launch { syncNow() }
    }

    suspend fun syncNow(retryFailed: Boolean = false) {
        val uid = auth.uid ?: return
        val db = gate.db ?: return
        lock.withLock {
            _status.value = Status.Running
            try {
                if (retryFailed) workouts.retryFailed()
                val up = pushWorkouts(db, uid)
                pushPrograms(db, uid)
                val down = pullWorkouts(db, uid)
                pullPrograms(db, uid)
                _status.value = Status.Done(up, down, System.currentTimeMillis())
            } catch (e: Exception) {
                Log.w(TAG, "Sync failed", e)
                _status.value = Status.Error(e.message ?: "Błąd synchronizacji")
            }
        }
    }

    private suspend fun pushWorkouts(db: FirebaseFirestore, uid: String): Int {
        val pending = workouts.byStatus(SyncStatus.PENDING)
        for (row in pending) {
            val samples = workouts.samples(row.id).map { it.toDomain() }
            val local = row.toDomain()
            val cloudTreadmillId = local.treadmillId?.let { addr -> knownDevices.byAddress(addr)?.treadmillId }
            val dto = local.copy(treadmillId = cloudTreadmillId, telemetry = WorkoutStats.downsample(samples)).toDto()

            val batch = db.batch()
            batch.set(db.collection(FirestorePaths.workouts(uid)).document(row.id), dto)
            val km = row.distanceKm
            if (km > 0) {
                row.shoeId?.let { shoe ->
                    batch.update(db.collection(FirestorePaths.shoes(uid)).document(shoe), Fields.CURRENT_KM, FieldValue.increment(km))
                }
                if (cloudTreadmillId != null && km <= MAX_ODOMETER_STEP_KM) {
                    batch.update(
                        db.document(FirestorePaths.treadmill(cloudTreadmillId)),
                        mapOf(Fields.TOTAL_DISTANCE_KM to FieldValue.increment(km), Fields.UPDATED_AT to FieldValue.serverTimestamp()),
                    )
                }
            }
            val id = row.id
            batch.commit().addOnFailureListener { e ->
                Log.w(TAG, "Workout $id rejected", e)
                scope.launch { workouts.setStatus(id, SyncStatus.FAILED, System.currentTimeMillis()) }
            }
            workouts.setStatus(id, SyncStatus.SYNCED, System.currentTimeMillis())
        }
        return pending.size
    }

    /** Workouts recorded on other phones (or before reinstalling). */
    private suspend fun pullWorkouts(db: FirebaseFirestore, uid: String): Int {
        val snap = db.collection(FirestorePaths.workouts(uid))
            .orderBy(Fields.STARTED_AT, Query.Direction.DESCENDING)
            .limit(PULL_LIMIT)
            .get().await()
        var added = 0
        for (doc in snap.documents) {
            if (workouts.exists(doc.id)) continue
            val w = doc.toObject(WorkoutDto::class.java)?.toDomain(LocalUser.UID) ?: continue
            workouts.upsert(w.copy(treadmillId = null).toEntity(SyncStatus.SYNCED))
            if (w.telemetry.isNotEmpty()) workouts.insertSamples(w.telemetry.map { it.toEntity(w.id) })
            added++
        }
        return added
    }

    private suspend fun pushPrograms(db: FirebaseFirestore, uid: String) {
        for (p in programs.byStatus(SyncStatus.PENDING)) {
            db.collection(FirestorePaths.customPrograms(uid)).document(p.id).set(p.toDomain().toDto())
            programs.setStatus(p.id, SyncStatus.SYNCED)
        }
    }

    private suspend fun pullPrograms(db: FirebaseFirestore, uid: String) {
        val snap = db.collection(FirestorePaths.customPrograms(uid)).get().await()
        for (doc in snap.documents) {
            if (programs.byId(doc.id) != null) continue
            val p = runCatching { doc.toObject(CustomProgramDto::class.java)?.toDomain() }.getOrNull() ?: continue
            programs.upsert(p.toEntity(LocalUser.UID, SyncStatus.SYNCED))
        }
    }

    fun deleteRemoteProgram(id: String) {
        val uid = auth.uid ?: return
        gate.db?.collection(FirestorePaths.customPrograms(uid))?.document(id)?.delete()
    }

    fun deleteRemoteWorkout(id: String) {
        val uid = auth.uid ?: return
        gate.db?.collection(FirestorePaths.workouts(uid))?.document(id)?.delete()
    }

    private suspend fun pullProfile(u: SignedInUser) {
        val db = gate.db ?: return
        val dto = runCatching { db.document(FirestorePaths.user(u.uid)).get().await().toObject(UserProfileDto::class.java) }
            .getOrNull()
        if (dto == null) {
            pushProfile(u)
            return
        }
        dto.maxHr?.let { prefs.setMaxHr(it) }
        prefs.setSpeedStep(dto.speedStepKmh)
        if (dto.speedPresetsKmh.isNotEmpty()) prefs.setPresets(dto.speedPresetsKmh)
        prefs.setVoiceEnabled(dto.voiceCuesEnabled)
    }

    private suspend fun pushProfile(u: SignedInUser) {
        val db = gate.db ?: return
        val p = prefs.current()
        db.document(FirestorePaths.user(u.uid)).set(
            mapOf(
                "displayName" to u.displayName,
                "email" to u.email,
                "maxHr" to p.maxHr,
                "speedStepKmh" to p.speedStepKmh,
                "speedPresetsKmh" to p.presetsKmh,
                "voiceCuesEnabled" to p.voiceEnabled,
                Fields.UPDATED_AT to FieldValue.serverTimestamp(),
            ),
            SetOptions.merge(),
        )
    }

    private companion object {
        const val TAG = "Sync"
        const val PULL_LIMIT = 200L

        /** Mirrors the rule limit on one odometer increment. */
        const val MAX_ODOMETER_STEP_KM = 100.0
    }
}
