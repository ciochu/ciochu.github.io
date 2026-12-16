package pl.ciochu.treadcoach.sensors

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.ble.footpod.RscFootPodServer
import pl.ciochu.treadcoach.ble.hr.HeartRateMonitor
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.settings.UserPreferences
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Starts and stops the sensors around the treadmill session:
 * - the foot pod runs while the treadmill is connected and the user enabled it,
 * - the last used heart-rate sensor reconnects when the treadmill connects.
 */
@Singleton
class SensorHub @Inject constructor(
    private val treadmill: TreadmillManager,
    private val footPod: RscFootPodServer,
    private val hr: HeartRateMonitor,
    private val prefs: UserPreferences,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var started = false

    fun start() {
        if (started) return
        started = true
        val connected = treadmill.connection.map { it is TreadmillConnection.Connected }.distinctUntilChanged()

        scope.launch {
            combine(connected, prefs.prefs.map { it.footPodEnabled }.distinctUntilChanged()) { c, enabled -> c && enabled }
                .distinctUntilChanged()
                .collectLatest { run ->
                    if (run) {
                        // Let the treadmill link and HR reconnect settle: the controller
                        // tends to refuse advertising while it is busy connecting.
                        delay(FOOT_POD_START_DELAY_MS)
                        footPod.start { treadmill.liveData.value.speedKmh }
                    } else {
                        footPod.stop()
                    }
                }
        }
        scope.launch {
            connected.collect { if (it) hr.autoConnect() }
        }
    }

    private companion object {
        const val FOOT_POD_START_DELAY_MS = 4_000L
    }
}
