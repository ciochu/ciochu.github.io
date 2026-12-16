package pl.ciochu.treadcoach.domain.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import pl.ciochu.treadcoach.domain.model.HrZones
import pl.ciochu.treadcoach.domain.model.TelemetrySample
import pl.ciochu.treadcoach.domain.model.live.TreadmillController
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.domain.voice.VoiceAnnouncer
import pl.ciochu.treadcoach.domain.voice.VoiceMessages
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Runs one workout: a 1 Hz loop that integrates distance, advances program
 * steps, sets the belt speed, warns by voice before each automatic change and
 * (for HR-zone steps) adjusts the speed to hold the heart rate in its zone.
 *
 * Pure Kotlin and clock-free (only `delay`), so it is tested with virtual time.
 * User commands and the tick share one [Mutex], so they never interleave.
 */
class WorkoutEngine(
    private val program: WorkoutProgram,
    private val treadmill: TreadmillController,
    private val voice: VoiceAnnouncer,
    private val heartRate: StateFlow<Int?>,
    private val hrZones: HrZones?,
    private val config: Config = Config(),
) {
    data class Config(
        /** Voice warning lead before an automatic speed change. */
        val warningLeadSec: Int = 5,
        /** Wait after Start for the treadmill's own countdown. */
        val startDelayMs: Long = 3_000,
        val hrAdjustIntervalSec: Int = 20,
        val hrStepUpKmh: Double = 0.3,
        /** Slowing down reacts faster than speeding up, for safety. */
        val hrStepDownKmh: Double = 0.5,
        /** Re-send the target if the belt is this far off for [enforceAfterTicks] ticks. */
        val enforceToleranceKmh: Double = 0.25,
        val enforceAfterTicks: Int = 3,
        val maxResendsPerStep: Int = 2,
        val tickMs: Long = 1_000,
    )

    private val steps: List<ProgramStep> = program.flatten()
    private val mutex = Mutex()

    private val _state = MutableStateFlow(
        WorkoutState(
            phase = WorkoutPhase.STARTING,
            programName = program.name,
            stepIndex = 0,
            stepCount = steps.size,
            step = steps.firstOrNull(),
            nextStep = steps.getOrNull(1),
        ),
    )
    val state: StateFlow<WorkoutState> = _state.asStateFlow()

    private val _samples = MutableSharedFlow<TelemetrySample>(extraBufferCapacity = 256)
    val samples: SharedFlow<TelemetrySample> = _samples.asSharedFlow()

    /** All samples so far, for the summary. */
    val recorded: List<TelemetrySample> get() = synchronized(history) { history.toList() }
    private val history = ArrayList<TelemetrySample>()

    // ---- per-workout ----
    private var elapsedSec = 0
    private var distanceM = 0.0

    // ---- per-step ----
    private var index = 0
    private var stepElapsed = 0
    private var stepDistanceM = 0.0
    private var target: Double? = null
    private var override = false
    private var upcomingAnnounced = false
    private var mismatchTicks = 0
    private var resends = 0
    private var hrMissingAnnounced = false

    /** Runs the whole workout; returns when it is finished, stopped or failed. */
    suspend fun run() {
        require(steps.isNotEmpty()) { "Program has no steps" }
        voice.announce(VoiceMessages.STARTING, urgent = true)
        val started = treadmill.start()
        if (!started.isSuccess) {
            update { it.copy(phase = WorkoutPhase.FAILED, message = "Bieżnia nie wystartowała: $started") }
            return
        }
        delay(config.startDelayMs)
        mutex.withLock {
            if (_state.value.phase == WorkoutPhase.STARTING) {
                update { it.copy(phase = WorkoutPhase.RUNNING) }
                enterStep(0)
            }
        }
        while (true) {
            delay(config.tickMs)
            val phase = mutex.withLock {
                if (_state.value.phase == WorkoutPhase.RUNNING) tick()
                _state.value.phase
            }
            if (phase == WorkoutPhase.FINISHED || phase == WorkoutPhase.FAILED) return
        }
    }

    // ---------------- user commands ----------------

    suspend fun changeSpeedBy(deltaKmh: Double) = mutex.withLock {
        if (!isActive()) return@withLock
        val base = target ?: treadmill.liveData.value.speedKmh
        applyManualSpeed(base + deltaKmh)
    }

    suspend fun setSpeed(kmh: Double) = mutex.withLock {
        if (!isActive()) return@withLock
        applyManualSpeed(kmh)
    }

    suspend fun pause() = mutex.withLock {
        if (_state.value.phase != WorkoutPhase.RUNNING) return@withLock
        treadmill.pause()
        voice.announce(VoiceMessages.PAUSED, urgent = true)
        update { it.copy(phase = WorkoutPhase.PAUSED) }
    }

    suspend fun resume() = mutex.withLock {
        if (_state.value.phase != WorkoutPhase.PAUSED) return@withLock
        voice.announce(VoiceMessages.RESUMED, urgent = true)
        val r = treadmill.start()
        if (!r.isSuccess) {
            update { it.copy(message = "Nie udało się wznowić: $r") }
            return@withLock
        }
        target?.let { treadmill.setSpeed(it) }
        update { it.copy(phase = WorkoutPhase.RUNNING, message = null) }
    }

    suspend fun skipStep() = mutex.withLock {
        if (_state.value.phase != WorkoutPhase.RUNNING) return@withLock
        advance()
    }

    /** Stops early with a gentle ramp-down. */
    suspend fun stop() = mutex.withLock {
        if (!isActive() && _state.value.phase != WorkoutPhase.STARTING) return@withLock
        finish(completed = false)
    }

    /** The treadmill link dropped: freeze the workout so it can still be saved. */
    suspend fun connectionLost() = mutex.withLock {
        if (_state.value.phase in setOf(WorkoutPhase.FINISHED, WorkoutPhase.FAILED)) return@withLock
        update { it.copy(phase = WorkoutPhase.FAILED, message = "Utracono połączenie z bieżnią") }
    }

    // ---------------- loop ----------------

    private suspend fun tick() {
        val live = treadmill.liveData.value
        val speed = live.speedKmh
        val metres = speed / 3.6 * (config.tickMs / 1000.0)
        elapsedSec++
        stepElapsed++
        distanceM += metres
        stepDistanceM += metres

        val hr = heartRate.value?.takeIf { it > 0 }
        val sample = TelemetrySample(
            elapsedSec = elapsedSec,
            speedKmh = speed,
            distanceKm = distanceM / 1000.0,
            heartRate = hr,
            inclinePercent = live.inclinePercent,
        )
        synchronized(history) { history += sample }
        _samples.tryEmit(sample)

        val step = steps[index]
        (step.target as? StepTarget.HrZone)?.let { controlHeartRate(it, hr) }
        enforceTarget(speed)

        if (isStepComplete(step)) {
            advance()
        } else {
            announceUpcoming(step, speed)
            publish(speed, hr, live.inclinePercent)
        }
    }

    private fun isStepComplete(step: ProgramStep): Boolean = when (val g = step.goal) {
        is StepGoal.Duration -> stepElapsed >= g.seconds
        is StepGoal.Distance -> stepDistanceM >= g.meters
        StepGoal.Open -> false
    }

    private suspend fun advance() {
        if (index + 1 >= steps.size) {
            finish(completed = true)
        } else {
            enterStep(index + 1)
        }
    }

    private suspend fun enterStep(i: Int) {
        val announcedAlready = upcomingAnnounced
        index = i
        stepElapsed = 0
        stepDistanceM = 0.0
        override = false
        upcomingAnnounced = false
        mismatchTicks = 0
        resends = 0
        hrMissingAnnounced = false

        val step = steps[i]
        val current = treadmill.liveData.value.speedKmh
        target = when (val t = step.target) {
            is StepTarget.Speed -> t.kmh
            is StepTarget.HrZone -> current.coerceIn(t.minKmh, t.maxKmh)
            StepTarget.Free -> null
        }
        target?.let { treadmill.setSpeed(it) }
        (step.target as? StepTarget.Speed)?.inclinePercent?.let { treadmill.setIncline(it) }

        val text = when (val t = step.target) {
            is StepTarget.HrZone -> "${step.name}. ${VoiceMessages.hrControl(t.zone)}"
            else -> VoiceMessages.stepStart(step.name, target, step.cue, speedAlreadyAnnounced = announcedAlready)
        }
        if (i > 0 || step.target !is StepTarget.Free) voice.announce(text)
        publish(current, heartRate.value, treadmill.liveData.value.inclinePercent)
    }

    private fun announceUpcoming(step: ProgramStep, speed: Double) {
        if (upcomingAnnounced) return
        val remaining = remainingSec(step, speed) ?: return
        if (remaining > config.warningLeadSec) return
        val next = steps.getOrNull(index + 1)
        if (next == null) {
            voice.announce(VoiceMessages.upcomingEnd(remaining.coerceAtLeast(1)), urgent = true)
            upcomingAnnounced = true
            return
        }
        val nextKmh = (next.target as? StepTarget.Speed)?.kmh ?: return
        val from = target ?: speed
        if (abs(nextKmh - from) < 0.05) return
        voice.announce(VoiceMessages.upcomingChange(remaining.coerceAtLeast(1), from, nextKmh), urgent = true)
        upcomingAnnounced = true
    }

    private fun remainingSec(step: ProgramStep, speed: Double): Int? = when (val g = step.goal) {
        is StepGoal.Duration -> g.seconds - stepElapsed
        is StepGoal.Distance -> {
            val mps = (target ?: speed) / 3.6
            if (mps <= 0.1) null else ceil((g.meters - stepDistanceM) / mps).toInt()
        }
        StepGoal.Open -> null
    }

    private suspend fun controlHeartRate(t: StepTarget.HrZone, hr: Int?) {
        if (override || stepElapsed % config.hrAdjustIntervalSec != 0) return
        val zones = hrZones
        if (hr == null || zones == null) {
            if (!hrMissingAnnounced) voice.announce(VoiceMessages.HR_MISSING)
            hrMissingAnnounced = true
            return
        }
        val range = zones.zone(t.zone)
        val current = target ?: treadmill.liveData.value.speedKmh
        val next = when {
            hr < range.first -> current + config.hrStepUpKmh
            hr > range.last -> current - config.hrStepDownKmh
            else -> return
        }.coerceIn(t.minKmh, t.maxKmh)
        if (abs(next - current) < 0.05) return
        if (treadmill.setSpeed(next).isSuccess) target = next
    }

    /** Re-sends the target when the belt stays off it (e.g. a command lost right after Start). */
    private suspend fun enforceTarget(speed: Double) {
        val t = target ?: return
        if (override || stepElapsed < 5 || resends >= config.maxResendsPerStep) return
        if (abs(speed - t) > config.enforceToleranceKmh) mismatchTicks++ else mismatchTicks = 0
        if (mismatchTicks >= config.enforceAfterTicks) {
            treadmill.setSpeed(t)
            resends++
            mismatchTicks = 0
        }
    }

    private suspend fun applyManualSpeed(kmh: Double) {
        val r = treadmill.setSpeed(kmh)
        if (r.isSuccess) {
            target = treadmill.capabilities.value?.let { it.speedRange.snap(kmh, it.speedIncrementKmh) } ?: kmh
            override = true
        }
        val live = treadmill.liveData.value
        publish(live.speedKmh, heartRate.value, live.inclinePercent)
    }

    private suspend fun finish(completed: Boolean) {
        update { it.copy(phase = WorkoutPhase.STOPPING) }
        treadmill.rampDownAndStop()
        voice.announce(VoiceMessages.finished(distanceM / 1000.0, elapsedSec), urgent = true)
        update {
            it.copy(
                phase = WorkoutPhase.FINISHED,
                completed = completed,
                elapsedSec = elapsedSec,
                distanceKm = distanceM / 1000.0,
                speedKmh = 0.0,
                targetSpeedKmh = null,
            )
        }
    }

    private fun isActive() = _state.value.phase == WorkoutPhase.RUNNING || _state.value.phase == WorkoutPhase.PAUSED

    private fun publish(speed: Double, hr: Int?, incline: Double?) {
        val step = steps[index]
        val remaining = remainingSec(step, speed)
        val remainingM = (step.goal as? StepGoal.Distance)?.let { (it.meters - stepDistanceM).toInt().coerceAtLeast(0) }
        val progress = when (val g = step.goal) {
            is StepGoal.Duration -> stepElapsed.toFloat() / g.seconds
            is StepGoal.Distance -> (stepDistanceM / g.meters).toFloat()
            StepGoal.Open -> null
        }?.coerceIn(0f, 1f)
        update {
            it.copy(
                stepIndex = index,
                step = step,
                nextStep = steps.getOrNull(index + 1),
                stepElapsedSec = stepElapsed,
                stepRemainingSec = remaining?.coerceAtLeast(0),
                stepRemainingMeters = remainingM,
                stepProgress = progress,
                elapsedSec = elapsedSec,
                distanceKm = distanceM / 1000.0,
                speedKmh = speed,
                targetSpeedKmh = target,
                inclinePercent = incline,
                heartRate = hr?.takeIf { h -> h > 0 },
                hrZone = hr?.let { h -> hrZones?.zoneOf(h) },
                manualOverride = override,
            )
        }
    }

    private inline fun update(f: (WorkoutState) -> WorkoutState) {
        _state.value = f(_state.value)
    }
}
