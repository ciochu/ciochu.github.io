package pl.ciochu.treadcoach.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import pl.ciochu.treadcoach.domain.model.SpeedRange
import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.live.CommandResult
import pl.ciochu.treadcoach.domain.model.live.TreadmillCapabilities
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.live.TreadmillController
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TreadmillSafetyTest {

    private class FakeTreadmill(speed: Double, private val rejectAt: Double? = null) : TreadmillController {
        val commands = mutableListOf<String>()
        override val connection = MutableStateFlow<TreadmillConnection>(TreadmillConnection.Disconnected)
        override val liveData = MutableStateFlow(TreadmillLiveData(speedKmh = speed))
        override val capabilities = MutableStateFlow<TreadmillCapabilities?>(
            TreadmillCapabilities(TreadmillProtocol.FTMS, SpeedRange(1.0, 15.0), 0.1, 0.0..10.0, 0.5, canControl = true),
        )

        override suspend fun start() = CommandResult.Success.also { commands += "start" }
        override suspend fun setSpeed(kmh: Double): CommandResult {
            commands += "%.1f".format(java.util.Locale.ROOT, kmh)
            return if (rejectAt != null && kmh <= rejectAt) CommandResult.Rejected("x") else CommandResult.Success
        }
        override suspend fun setIncline(percent: Double) = CommandResult.Success
        override suspend fun pause() = CommandResult.Success
        override suspend fun stop() = CommandResult.Success.also { commands += "stop" }
    }

    @Test
    fun `ramp down lowers speed one step per second then stops`() = runTest {
        val t = FakeTreadmill(speed = 5.0)
        t.rampDownAndStop()
        assertEquals(listOf("4.0", "3.0", "2.0", "stop"), t.commands)
        assertEquals(3_000, currentTime)
    }

    @Test
    fun `ramp down at walking speed stops immediately`() = runTest {
        val t = FakeTreadmill(speed = 1.5)
        t.rampDownAndStop()
        assertEquals(listOf("stop"), t.commands)
    }

    @Test
    fun `ramp down still stops when a speed command is rejected`() = runTest {
        val t = FakeTreadmill(speed = 8.0, rejectAt = 6.0)
        t.rampDownAndStop()
        assertEquals(listOf("7.0", "6.0", "stop"), t.commands)
    }

    @Test
    fun `snap rounds to increment and clamps to range`() {
        val r = SpeedRange(1.0, 15.0)
        assertEquals(8.3, r.snap(8.299999, 0.1))
        assertEquals(15.0, r.snap(22.0, 0.1))
        assertEquals(1.0, r.snap(0.2, 0.1))
        assertEquals(5.5, r.snap(5.4, 0.5))
    }
}
