package pl.ciochu.treadcoach.domain.engine

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import pl.ciochu.treadcoach.domain.model.live.MachineEvent
import pl.ciochu.treadcoach.domain.model.live.TreadmillController
import pl.ciochu.treadcoach.domain.model.program.ProfileBar
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.SpeedProfile
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.model.program.TracePoint
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.domain.voice.VoiceAnnouncer
import pl.ciochu.treadcoach.domain.voice.VoiceMessages
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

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
        /** Belt standing still this long while running = paused on the console. */
        val stillTicksForPause: Int = 3,
        /** No still-belt detection right after start/resume (the belt is speeding up). */
        val stillGraceTicks: Int = 8,
        /** A workout paused on the console ends after this long. */
        val machinePauseLimitSec: Int = 600,
        /** After Stop on the console the workout ends unless the belt restarts within this. */
        val machineStopLimitSec: Int = 30,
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
            profile = SpeedProfile.of(steps),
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

    // ---- paused on the treadmill itself ----
    private var pausedByMachine = false
    private var machinePausedSec = 0
    private var machinePauseLimit = 0
    private var runningTicks = 0
    private var stillTicks = 0

    // ---- plan (speed profile) ----
    private val baseKmh: List<Double?> = steps.map { (it.target as? StepTarget.Speed)?.kmh }

    /** Offset in force for each step; past steps keep the one they ran with. */
    private val stepOffset = DoubleArray(steps.size)
    private var planOffset = 0.0

    /** Bar widths of finished steps, so the chart behind the cursor never moves. */
    private val frozenDurSec = arrayOfNulls<Int>(steps.size)
    private val trace = ArrayList<TracePoint>()
    private var lastTraceSec = -1f

    /** Runs the whole workout; returns when it is finished, stopped or failed. */
    suspend fun run(): Unit = coroutineScope {
        val watcher = launch { treadmill.machineEvents.collect { onMachineEvent(it) } }
        try {
            runWorkout()
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun runWorkout() {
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
                when (_state.value.phase) {
                    WorkoutPhase.RUNNING -> tick()
                    WorkoutPhase.PAUSED -> watchMachinePause()
                    else -> Unit
                }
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

    /**
     * Shifts the current and all remaining speed steps by [deltaKmh] (the
     * "plan" +/- buttons). Steps without a fixed speed (HR zone, free) are
     * changed just for now, like [changeSpeedBy].
     */
    suspend fun adjustPlanBy(deltaKmh: Double) = mutex.withLock {
        if (!isActive()) return@withLock
        if (baseKmh[index] == null) {
            val base = target ?: treadmill.liveData.value.speedKmh
            applyManualSpeed(base + deltaKmh)
            return@withLock
        }
        setPlanOffset(planOffset + deltaKmh)
    }

    /** Back to the program's original speeds (for the current and remaining steps). */
    suspend fun resetPlan() = mutex.withLock {
        if (!isActive()) return@withLock
        setPlanOffset(0.0)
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
        clearMachinePause()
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
        runningTicks++
        if (runningTicks > config.stillGraceTicks && speed < STILL_KMH) {
            if (++stillTicks >= config.stillTicksForPause) {
                pauseByMachine(VoiceMessages.PAUSED, "Bieżnia zatrzymana na konsoli. Wznów na bieżni albo zakończ trening.", config.machinePauseLimitSec)
                return
            }
        } else {
            stillTicks = 0
        }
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
        recordTrace(speed)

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
        if (i != index && frozenDurSec[index] == null) frozenDurSec[index] = currentBarSec()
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
            is StepTarget.Speed -> plannedKmh(i) ?: t.kmh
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
        val nextKmh = plannedKmh(index + 1) ?: return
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

    private suspend fun onMachineEvent(e: MachineEvent) = mutex.withLock {
        val phase = _state.value.phase
        when (e) {
            MachineEvent.PAUSED -> if (phase == WorkoutPhase.RUNNING) {
                pauseByMachine(VoiceMessages.PAUSED, "Pauza na bieżni. Wznów na bieżni albo w aplikacji.", config.machinePauseLimitSec)
            }
            MachineEvent.STOPPED -> if (phase == WorkoutPhase.RUNNING) {
                // Some consoles report a pause as a stop: give the user a moment to restart.
                pauseByMachine(
                    VoiceMessages.PAUSED,
                    "Bieżnia zatrzymana. Trening zakończy się za ${config.machineStopLimitSec} s, jeśli jej nie uruchomisz.",
                    config.machineStopLimitSec,
                )
            }
            MachineEvent.SAFETY_KEY -> if (phase == WorkoutPhase.RUNNING || phase == WorkoutPhase.PAUSED) {
                update { it.copy(message = "Wyciągnięto klucz bezpieczeństwa") }
                finish(completed = false, gentle = false)
            }
            MachineEvent.STARTED -> if (phase == WorkoutPhase.PAUSED && pausedByMachine) resumeFromMachine()
        }
    }

    private fun pauseByMachine(voiceText: String, message: String, limitSec: Int) {
        pausedByMachine = true
        machinePausedSec = 0
        machinePauseLimit = limitSec
        stillTicks = 0
        voice.announce(voiceText, urgent = true)
        update { it.copy(phase = WorkoutPhase.PAUSED, message = message, speedKmh = 0.0) }
    }

    /** While paused on the console: resume when the belt moves again, end after the limit. */
    private suspend fun watchMachinePause() {
        if (!pausedByMachine) return
        machinePausedSec++
        if (treadmill.liveData.value.speedKmh >= MOVING_KMH) {
            resumeFromMachine()
        } else if (machinePausedSec >= machinePauseLimit) {
            update { it.copy(message = "Trening zakończony na bieżni") }
            finish(completed = false, gentle = false)
        }
    }

    private suspend fun resumeFromMachine() {
        clearMachinePause()
        voice.announce(VoiceMessages.RESUMED, urgent = true)
        target?.let { treadmill.setSpeed(it) }
        update { it.copy(phase = WorkoutPhase.RUNNING, message = null) }
    }

    private fun clearMachinePause() {
        pausedByMachine = false
        machinePausedSec = 0
        runningTicks = 0
        stillTicks = 0
    }

    private suspend fun setPlanOffset(offset: Double) {
        planOffset = ((offset * 10).roundToInt() / 10.0).coerceIn(-MAX_PLAN_OFFSET_KMH, MAX_PLAN_OFFSET_KMH)
        for (j in index until steps.size) stepOffset[j] = planOffset
        override = false
        mismatchTicks = 0
        resends = 0
        plannedKmh(index)?.let { t -> if (treadmill.setSpeed(t).isSuccess) target = t }
        val live = treadmill.liveData.value
        publish(live.speedKmh, heartRate.value, live.inclinePercent)
    }

    /** Planned speed of step [j] with the plan offset, fitted to the machine's range. */
    private fun plannedKmh(j: Int): Double? {
        val base = baseKmh.getOrNull(j) ?: return null
        val kmh = base + stepOffset[j]
        return treadmill.capabilities.value?.let { it.speedRange.snap(kmh, it.speedIncrementKmh) }
            ?: kmh.coerceAtLeast(MIN_PLANNED_KMH)
    }

    private fun profile(): List<ProfileBar> = steps.mapIndexed { j, step ->
        val openSec = if (j == index) maxOf(SpeedProfile.OPEN_STEP_SEC, stepElapsed + OPEN_STEP_LOOKAHEAD_SEC) else SpeedProfile.OPEN_STEP_SEC
        val bar = SpeedProfile.bar(step, plannedKmh(j), openSec)
        frozenDurSec[j]?.let { bar.copy(durationSec = it) } ?: bar
    }

    /** Width of the current step's bar when leaving it. */
    private fun currentBarSec(): Int =
        if (steps[index].goal == StepGoal.Open) stepElapsed.coerceAtLeast(1) else SpeedProfile.bar(steps[index], plannedKmh(index)).durationSec

    private fun planPosition(bars: List<ProfileBar>): Float {
        val before = (0 until index).sumOf { bars[it].durationSec }
        val dur = bars[index].durationSec
        val within = when (val g = steps[index].goal) {
            is StepGoal.Duration -> stepElapsed.coerceAtMost(dur).toFloat()
            is StepGoal.Distance -> (stepDistanceM / g.meters).toFloat().coerceIn(0f, 1f) * dur
            StepGoal.Open -> stepElapsed.toFloat()
        }
        return before + within
    }

    /** Keeps the actual-speed line to a few hundred points whatever the workout length. */
    private fun recordTrace(speed: Double) {
        val bars = profile()
        val pos = planPosition(bars)
        val minGap = maxOf(1f, SpeedProfile.totalSec(bars) / MAX_TRACE_POINTS.toFloat())
        if (lastTraceSec < 0 || pos - lastTraceSec >= minGap || pos < lastTraceSec) {
            trace += TracePoint(pos, speed.toFloat())
            lastTraceSec = pos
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

    private suspend fun finish(completed: Boolean, gentle: Boolean = true) {
        update { it.copy(phase = WorkoutPhase.STOPPING) }
        // The belt already stands still after a stop on the console: no ramp needed.
        if (gentle) treadmill.rampDownAndStop() else treadmill.stop()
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
        val bars = profile()
        update {
            it.copy(
                profile = bars,
                planPositionSec = planPosition(bars),
                trace = trace.toList(),
                plannedSpeedKmh = plannedKmh(index),
                planOffsetKmh = planOffset,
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

    private companion object {
        const val MAX_PLAN_OFFSET_KMH = 10.0
        const val MIN_PLANNED_KMH = 0.5
        const val OPEN_STEP_LOOKAHEAD_SEC = 120
        const val MAX_TRACE_POINTS = 400
        const val STILL_KMH = 0.1
        const val MOVING_KMH = 0.5
    }

    private inline fun update(f: (WorkoutState) -> WorkoutState) {
        _state.value = f(_state.value)
    }
}
