package pl.ciochu.treadcoach.domain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import pl.ciochu.treadcoach.domain.engine.WorkoutEngine
import pl.ciochu.treadcoach.domain.engine.WorkoutPhase
import pl.ciochu.treadcoach.domain.model.HrZones
import pl.ciochu.treadcoach.domain.model.SpeedRange
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.live.CommandResult
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.live.TreadmillController
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.ProgramStep
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.domain.model.program.StepKind
import pl.ciochu.treadcoach.domain.model.program.StepTarget
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.domain.programs.BuiltInPrograms
import pl.ciochu.treadcoach.domain.voice.VoiceAnnouncer
import pl.ciochu.treadcoach.domain.voice.VoiceMessages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Treadmill whose belt follows commands instantly. */
private class InstantTreadmill : TreadmillController {
    val events = kotlinx.coroutines.flow.MutableSharedFlow<pl.ciochu.treadcoach.domain.model.live.MachineEvent>(extraBufferCapacity = 8)
    override val machineEvents = events
    val log = mutableListOf<String>()
    override val connection = MutableStateFlow<TreadmillConnection>(TreadmillConnection.Disconnected)
    override val liveData = MutableStateFlow(TreadmillLiveData())
    override val capabilities = MutableStateFlow<TreadmillCapabilities?>(
        TreadmillCapabilities(TreadmillProtocol.FTMS, SpeedRange(1.0, 15.0), 0.1, 0.0..10.0, 0.5, canControl = true),
    )
    var ignoreSpeed = false

    override suspend fun start(): CommandResult {
        log += "start"
        liveData.value = liveData.value.copy(speedKmh = 1.0)
        return CommandResult.Success
    }

    override suspend fun setSpeed(kmh: Double): CommandResult {
        val v = capabilities.value!!.speedRange.snap(kmh, 0.1)
        log += "speed $v"
        if (!ignoreSpeed) liveData.value = liveData.value.copy(speedKmh = v)
        return CommandResult.Success
    }

    override suspend fun setIncline(percent: Double) = CommandResult.Success
    override suspend fun pause(): CommandResult {
        log += "pause"
        liveData.value = liveData.value.copy(speedKmh = 0.0)
        return CommandResult.Success
    }

    override suspend fun stop(): CommandResult {
        log += "stop"
        liveData.value = liveData.value.copy(speedKmh = 0.0)
        return CommandResult.Success
    }
}

private class RecordingVoice : VoiceAnnouncer {
    val said = mutableListOf<Pair<Long, String>>()
    var now: () -> Long = { 0 }
    override fun announce(text: String, urgent: Boolean) {
        said += now() to text
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class WorkoutEngineTest {

    private val twoSteps = WorkoutProgram(
        id = "t",
        name = "Test",
        category = ProgramCategory.CUSTOM_INTERVALS,
        blocks = listOf(
            ProgramStep("Marsz", StepKind.WALK, StepGoal.Duration(20), StepTarget.Speed(5.0)),
            ProgramStep("Bieg", StepKind.RUN, StepGoal.Duration(10), StepTarget.Speed(8.0)),
        ),
    )

    private fun TestScope.engine(
        program: WorkoutProgram,
        treadmill: InstantTreadmill = InstantTreadmill(),
        voice: RecordingVoice = RecordingVoice(),
        hr: MutableStateFlow<Int?> = MutableStateFlow(null),
        zones: HrZones? = null,
    ): WorkoutEngine {
        voice.now = { testScheduler.currentTime }
        return WorkoutEngine(program, treadmill, voice, hr, zones)
    }

    @Test
    fun `warns five seconds before speeding up and switches on time`() = runTest {
        val t = InstantTreadmill()
        val v = RecordingVoice()
        val e = engine(twoSteps, t, v)
        val job = launch { e.run() }

        advanceTimeBy(3_000 + 15_000 + 1) // countdown + 15 s of the 20 s step
        runCurrent()
        val warning = v.said.last()
        assertEquals(VoiceMessages.upcomingChange(5, 5.0, 8.0), warning.second)
        assertEquals("Za 5 sekund przyspieszamy do 8 kilometrów na godzinę", warning.second)
        assertEquals(18_000, warning.first) // exactly 5 s before the change

        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("Bieg", e.state.value.step?.name)
        assertEquals(8.0, t.liveData.value.speedKmh)
        // The step start does not repeat the speed that was just announced.
        assertEquals("Bieg", v.said.last().second)

        job.join()
        assertEquals(WorkoutPhase.FINISHED, e.state.value.phase)
        assertTrue(e.state.value.completed)
        assertEquals(30, e.state.value.elapsedSec)
        // 20 s at 5 km/h + 10 s at 8 km/h
        assertEquals((20 * 5.0 + 10 * 8.0) / 3.6 / 1000, e.state.value.distanceKm, 1e-6)
        // Gentle stop from 8 km/h: 7, 6, 5, 4, 3, 2 then Stop.
        assertEquals(listOf("speed 7.0", "speed 6.0", "speed 5.0", "speed 4.0", "speed 3.0", "speed 2.0", "stop"), t.log.takeLast(7))
        assertTrue(v.said.any { it.second == "Za 5 sekund koniec treningu" })
    }

    @Test
    fun `distance step ends after the distance`() = runTest {
        val p = twoSteps.copy(
            blocks = listOf(ProgramStep("400 m", StepKind.RUN, StepGoal.Distance(100), StepTarget.Speed(9.0))),
        )
        val e = engine(p)
        launch { e.run() }.join()
        // 100 m at 2.5 m/s = 40 s
        assertEquals(40, e.state.value.elapsedSec)
    }

    @Test
    fun `pause freezes the clock and resume restores the target speed`() = runTest {
        val t = InstantTreadmill()
        val e = engine(twoSteps, t)
        val job = launch { e.run() }
        advanceTimeBy(3_000 + 5_000 + 1)
        e.pause()
        val frozen = e.state.value.elapsedSec
        advanceTimeBy(60_000)
        assertEquals(frozen, e.state.value.elapsedSec)
        assertEquals(WorkoutPhase.PAUSED, e.state.value.phase)
        e.resume()
        assertEquals(5.0, t.liveData.value.speedKmh)
        e.stop()
        job.join()
        assertEquals(WorkoutPhase.FINISHED, e.state.value.phase)
        assertEquals(false, e.state.value.completed)
    }

    @Test
    fun `manual change overrides the step and the next step resets it`() = runTest {
        val t = InstantTreadmill()
        val e = engine(twoSteps, t)
        val job = launch { e.run() }
        advanceTimeBy(3_000 + 2_000 + 1)
        e.changeSpeedBy(0.5)
        assertEquals(5.5, t.liveData.value.speedKmh)
        assertTrue(e.state.value.manualOverride)
        advanceTimeBy(20_000)
        assertEquals("Bieg", e.state.value.step?.name)
        assertEquals(8.0, t.liveData.value.speedKmh)
        assertEquals(false, e.state.value.manualOverride)
        job.join()
    }

    @Test
    fun `target is re-sent when the belt ignores the first command`() = runTest {
        val t = InstantTreadmill().apply { ignoreSpeed = true }
        val e = engine(twoSteps, t)
        val job = launch { e.run() }
        advanceTimeBy(3_000 + 9_000 + 1)
        assertEquals(2, t.log.count { it == "speed 5.0" }) // initial + one re-send
        e.stop()
        job.join()
    }

    @Test
    fun `hr zone control speeds up below the zone and slows down above it`() = runTest {
        val p = twoSteps.copy(
            blocks = listOf(ProgramStep("Z2", StepKind.WORK, StepGoal.Duration(100), StepTarget.HrZone(2, 4.0, 9.0))),
        )
        val zones = HrZones.fromMaxHr(200) // zone 2 = 121..140
        val hr = MutableStateFlow<Int?>(100)
        val t = InstantTreadmill()
        val e = engine(p, t, hr = hr, zones = zones)
        val job = launch { e.run() }
        // Start: belt at 1.0 → clamped into the step range, 4.0
        advanceTimeBy(3_000 + 1)
        assertEquals(4.0, t.liveData.value.speedKmh)
        advanceTimeBy(20_000)
        assertEquals(4.3, t.liveData.value.speedKmh, 1e-9)
        hr.value = 130 // in zone: hold
        advanceTimeBy(20_000)
        assertEquals(4.3, t.liveData.value.speedKmh, 1e-9)
        hr.value = 160 // above: slow down faster
        advanceTimeBy(20_000)
        assertEquals(4.0, t.liveData.value.speedKmh, 1e-9) // 3.8 clamped to the 4.0 minimum
        e.stop()
        job.join()
    }

    @Test
    fun `every built-in program runs to completion`() = runTest {
        BuiltInPrograms.all.filterNot { it.isManual }.forEach { p ->
            val e = engine(p)
            launch { e.run() }.join()
            assertEquals(WorkoutPhase.FINISHED, e.state.value.phase, p.name)
            assertEquals(p.estimatedDurationSec(), e.state.value.elapsedSec, p.name)
        }
    }

    @Test
    fun `polish voice phrases`() {
        assertEquals("1 kilometr na godzinę", VoiceMessages.speed(1.0))
        assertEquals("3 kilometry na godzinę", VoiceMessages.speed(3.0))
        assertEquals("12 kilometrów na godzinę", VoiceMessages.speed(12.0))
        assertEquals("5,5 kilometra na godzinę", VoiceMessages.speed(5.5))
        assertEquals("Za 3 sekundy zwalniamy do 4 kilometrów na godzinę", VoiceMessages.upcomingChange(3, 8.0, 4.0))
        assertEquals("Za 1 sekundę zwalniamy do 1 kilometra na godzinę", VoiceMessages.upcomingChange(1, 3.0, 1.0))
        assertEquals("Za 5 sekund przyspieszamy do 6,5 kilometra na godzinę", VoiceMessages.upcomingChange(5, 5.0, 6.5))
        assertEquals("Trening zakończony. Dystans 3,2 kilometra, czas 25 minut.", VoiceMessages.finished(3.2, 1500))
    }

    @Test
    fun `plan buttons shift the current and remaining steps`() = runTest {
        val t = InstantTreadmill()
        val e = engine(twoSteps, t)
        val job = launch { e.run() }
        advanceTimeBy(3_000 + 5_000 + 1)
        runCurrent()

        e.adjustPlanBy(0.5)
        e.adjustPlanBy(0.5)
        assertEquals(6.0, t.liveData.value.speedKmh)
        assertEquals(1.0, e.state.value.planOffsetKmh)
        assertEquals(6.0, e.state.value.plannedSpeedKmh)
        assertEquals(listOf(6.0, 9.0), e.state.value.profile.map { it.kmh })
        assertEquals(false, e.state.value.manualOverride)

        advanceTimeBy(15_000)
        runCurrent()
        assertEquals("Bieg", e.state.value.step?.name)
        assertEquals(9.0, t.liveData.value.speedKmh)

        e.resetPlan()
        assertEquals(8.0, t.liveData.value.speedKmh)
        // The finished step keeps the speed it ran with.
        assertEquals(listOf(6.0, 8.0), e.state.value.profile.map { it.kmh })
        assertTrue(e.state.value.trace.isNotEmpty())
        assertTrue(e.state.value.planPositionSec in 20f..30f)
        e.stop()
        job.join()
    }

    @Test
    fun `belt stopped on the console pauses the workout and moving again resumes it`() = runTest {
        val t = InstantTreadmill()
        val e = engine(twoSteps, t)
        val job = launch { e.run() }
        advanceTimeBy(3_000 + 10_000 + 1)
        runCurrent()
        assertEquals(WorkoutPhase.RUNNING, e.state.value.phase)

        t.liveData.value = t.liveData.value.copy(speedKmh = 0.0) // pause button on the console
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(WorkoutPhase.PAUSED, e.state.value.phase)
        val elapsed = e.state.value.elapsedSec
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(WorkoutPhase.PAUSED, e.state.value.phase)

        t.liveData.value = t.liveData.value.copy(speedKmh = 3.0) // resumed on the console
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(WorkoutPhase.RUNNING, e.state.value.phase)
        assertEquals(5.0, t.liveData.value.speedKmh) // plan speed restored
        assertTrue(e.state.value.elapsedSec - elapsed <= 1) // paused time not counted
        e.stop()
        job.join()
    }

    @Test
    fun `stop on the console ends the workout unless restarted`() = runTest {
        val t = InstantTreadmill()
        val e = engine(twoSteps, t)
        val job = launch { e.run() }
        advanceTimeBy(3_000 + 5_000 + 1)
        runCurrent()

        t.liveData.value = t.liveData.value.copy(speedKmh = 0.0)
        t.events.tryEmit(pl.ciochu.treadcoach.domain.model.live.MachineEvent.STOPPED)
        runCurrent()
        assertEquals(WorkoutPhase.PAUSED, e.state.value.phase)
        advanceTimeBy(31_000)
        runCurrent()
        job.join()
        assertEquals(WorkoutPhase.FINISHED, e.state.value.phase)
        assertEquals(false, e.state.value.completed)
    }

    @Test
    fun `safety key ends the workout at once`() = runTest {
        val t = InstantTreadmill()
        val e = engine(twoSteps, t)
        val job = launch { e.run() }
        advanceTimeBy(3_000 + 5_000 + 1)
        runCurrent()
        t.events.tryEmit(pl.ciochu.treadcoach.domain.model.live.MachineEvent.SAFETY_KEY)
        runCurrent()
        job.join()
        assertEquals(WorkoutPhase.FINISHED, e.state.value.phase)
        assertEquals("Wyciągnięto klucz bezpieczeństwa", e.state.value.message)
    }
}
