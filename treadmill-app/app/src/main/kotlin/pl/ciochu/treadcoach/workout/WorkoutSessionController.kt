package pl.ciochu.treadcoach.workout

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pl.ciochu.treadcoach.ble.hr.HeartRateMonitor
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import kotlinx.coroutines.flow.combine
import pl.ciochu.treadcoach.health.HealthConnectExporter
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.data.local.dao.WorkoutDao
import pl.ciochu.treadcoach.data.local.entity.SyncStatus
import pl.ciochu.treadcoach.data.local.mapper.toDomain
import pl.ciochu.treadcoach.data.local.mapper.toEntity
import pl.ciochu.treadcoach.data.repository.LocalUser
import pl.ciochu.treadcoach.domain.engine.WorkoutEngine
import pl.ciochu.treadcoach.domain.engine.WorkoutPhase
import pl.ciochu.treadcoach.domain.engine.WorkoutState
import pl.ciochu.treadcoach.domain.model.TelemetrySample
import pl.ciochu.treadcoach.domain.model.Workout
import pl.ciochu.treadcoach.domain.model.WorkoutStats
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.settings.UserPreferences
import pl.ciochu.treadcoach.tts.AndroidVoiceAnnouncer
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the running [WorkoutEngine] (at most one) in the application scope and
 * records it to Room: the workout row is written as IN_PROGRESS at start,
 * telemetry is flushed every few seconds, and the summary is written as
 * PENDING (to upload) when it ends. A process death leaves an IN_PROGRESS row
 * that [recoverInterrupted] closes on the next launch.
 */
@Singleton
class WorkoutSessionController @Inject constructor(
    private val treadmill: TreadmillManager,
    private val voice: AndroidVoiceAnnouncer,
    private val prefs: UserPreferences,
    private val workoutDao: WorkoutDao,
    private val hrMonitor: HeartRateMonitor,
    private val healthConnect: HealthConnectExporter,
    private val sync: dagger.Lazy<pl.ciochu.treadcoach.data.sync.SyncManager>,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _engine = MutableStateFlow<WorkoutEngine?>(null)

    private val _state = MutableStateFlow<WorkoutState?>(null)

    /** State of the current or just-finished workout; null when none. */
    val state: StateFlow<WorkoutState?> = _state.asStateFlow()

    private val _lastFinishedId = MutableStateFlow<String?>(null)
    val lastFinishedId: StateFlow<String?> = _lastFinishedId.asStateFlow()

    /**
     * Heart rate fed to the engine: a BLE sensor (strap / watch) when it has a
     * fresh reading, otherwise the treadmill's hand grips.
     */
    private val heartRate: StateFlow<Int?> = combine(hrMonitor.reading, treadmill.liveData) { _, data ->
        hrMonitor.currentBpm() ?: data.heartRate?.takeIf { it > 0 }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private var runJob: Job? = null
    private val lock = Mutex()

    init {
        scope.launch {
            _engine.collectLatest { e -> if (e == null) _state.value = null else e.state.collect { _state.value = it } }
        }
        scope.launch { recoverInterrupted() }
        // Freeze the workout if the treadmill disappears mid-session.
        scope.launch {
            treadmill.connection.collect { c ->
                if (c is TreadmillConnection.Failed || c is TreadmillConnection.Disconnected) {
                    _engine.value?.connectionLost()
                }
            }
        }
    }

    val isRunning: Boolean
        get() = state.value?.phase.let { it != null && it != WorkoutPhase.FINISHED && it != WorkoutPhase.FAILED }

    /** Starts [program]; returns an error message instead when it cannot. */
    suspend fun start(program: WorkoutProgram, shoeId: String?): String? = lock.withLock {
        if (isRunning) return "Trening już trwa"
        val conn = treadmill.connection.value
        if (conn !is TreadmillConnection.Connected) return "Najpierw połącz się z bieżnią"
        if (!conn.hasControl) return "Bieżnia nie pozwala na sterowanie (tylko odczyt)"

        val p = prefs.current()
        voice.enabled = p.voiceEnabled
        voice.warmUp()

        val engine = WorkoutEngine(program, treadmill, voice, heartRate, p.hrZones)
        val id = UUID.randomUUID().toString()
        val startedAt = Instant.now()
        // BLE address for now; Stage 5 links it to the shared Firestore treadmill id.
        val treadmillAddress = conn.address
        val kcalAtStart = treadmill.liveData.value.caloriesKcal
        workoutDao.upsert(
            emptyWorkout(id, program, startedAt, shoeId ?: p.activeShoeId, treadmillAddress).toEntity(SyncStatus.IN_PROGRESS),
        )
        _lastFinishedId.value = null
        _engine.value = engine

        runJob = scope.launch {
            val buffer = ArrayList<TelemetrySample>()
            val recorder = launch {
                engine.samples.collect { s ->
                    buffer += s
                    if (buffer.size >= FLUSH_EVERY) flush(id, buffer)
                }
            }
            try {
                engine.run()
            } finally {
                recorder.cancel()
                flush(id, buffer)
                val kcal = treadmill.liveData.value.caloriesKcal?.let { end -> end - (kcalAtStart ?: 0) }?.takeIf { it > 0 }
                close(id, engine, program, startedAt, shoeId ?: p.activeShoeId, treadmillAddress, kcal)
            }
        }
        null
    }

    fun changeSpeedBy(delta: Double) = launchCmd { it.changeSpeedBy(delta) }
    fun setSpeed(kmh: Double) = launchCmd { it.setSpeed(kmh) }
    fun adjustPlanBy(delta: Double) = launchCmd { it.adjustPlanBy(delta) }
    fun resetPlan() = launchCmd { it.resetPlan() }
    fun pause() = launchCmd { it.pause() }
    fun resume() = launchCmd { it.resume() }
    fun skipStep() = launchCmd { it.skipStep() }
    fun stop() = launchCmd { it.stop() }

    /** Stops the workout (gentle ramp-down) and waits until it is saved. */
    suspend fun stopAndJoin() {
        _engine.value?.stop()
        runJob?.join()
    }

    /** Clears the finished workout from the dashboard. */
    fun dismiss() {
        if (!isRunning) _engine.value = null
    }

    private fun launchCmd(block: suspend (WorkoutEngine) -> Unit) {
        val e = _engine.value ?: return
        scope.launch { block(e) }
    }

    private suspend fun flush(id: String, buffer: MutableList<TelemetrySample>) {
        if (buffer.isEmpty()) return
        val copy = buffer.toList()
        buffer.clear()
        runCatching { workoutDao.insertSamples(copy.map { it.toEntity(id) }) }
            .onFailure { Log.e(TAG, "Telemetry flush failed", it) }
    }

    private suspend fun close(
        id: String,
        engine: WorkoutEngine,
        program: WorkoutProgram,
        startedAt: Instant,
        shoeId: String?,
        treadmillId: String?,
        caloriesKcal: Int?,
    ) {
        val samples = engine.recorded
        val summary = WorkoutStats.summarize(samples)
        if (summary.durationSec < MIN_DURATION_SEC && summary.distanceKm < MIN_DISTANCE_KM) {
            workoutDao.delete(id) // a mis-tap, not a workout
            return
        }
        val workout = emptyWorkout(id, program, startedAt, shoeId, treadmillId).copy(
            durationSec = summary.durationSec,
            distanceKm = summary.distanceKm,
            avgSpeedKmh = summary.avgSpeedKmh,
            maxSpeedKmh = summary.maxSpeedKmh,
            avgHr = summary.avgHr,
            maxHr = summary.maxHr,
            caloriesKcal = caloriesKcal,
        )
        workoutDao.upsert(workout.toEntity(SyncStatus.PENDING))
        _lastFinishedId.value = id
        if (prefs.current().healthConnectExport) {
            healthConnect.export(id)?.let { Log.w(TAG, it) }
        }
        sync.get().requestSync()
    }

    /** Closes a workout left IN_PROGRESS by a crash or a killed process. */
    private suspend fun recoverInterrupted() {
        val w = runCatching { workoutDao.findInterrupted() }.getOrNull() ?: return
        val samples = workoutDao.samples(w.id).map { it.toDomain() }
        val s = WorkoutStats.summarize(samples)
        if (s.durationSec < MIN_DURATION_SEC) {
            workoutDao.delete(w.id)
            return
        }
        workoutDao.upsert(
            w.copy(
                durationSec = s.durationSec,
                distanceKm = s.distanceKm,
                avgSpeedKmh = s.avgSpeedKmh,
                maxSpeedKmh = s.maxSpeedKmh,
                avgHr = s.avgHr,
                maxHr = s.maxHr,
                syncStatus = SyncStatus.PENDING,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
        Log.i(TAG, "Recovered interrupted workout ${w.id}")
    }

    private fun emptyWorkout(id: String, program: WorkoutProgram, startedAt: Instant, shoeId: String?, treadmillId: String?) =
        Workout(
            id = id,
            userUid = LocalUser.UID,
            treadmillId = treadmillId,
            programId = program.id,
            programName = program.name,
            startedAt = startedAt,
            durationSec = 0,
            distanceKm = 0.0,
            avgSpeedKmh = 0.0,
            maxSpeedKmh = 0.0,
            shoeId = shoeId,
        )

    private companion object {
        const val TAG = "WorkoutSession"
        const val FLUSH_EVERY = 10
        const val MIN_DURATION_SEC = 60
        const val MIN_DISTANCE_KM = 0.05
    }
}
