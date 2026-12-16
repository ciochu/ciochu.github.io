package pl.ciochu.treadcoach

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import pl.ciochu.treadcoach.ble.treadmill.TreadmillAutoConnect
import pl.ciochu.treadcoach.core.notifications.NotificationChannels
import pl.ciochu.treadcoach.data.sync.SyncManager
import pl.ciochu.treadcoach.sensors.SensorHub
import javax.inject.Inject

@HiltAndroidApp
class TreadCoachApp : Application() {
    @Inject lateinit var sensorHub: SensorHub

    @Inject lateinit var syncManager: SyncManager

    @Inject lateinit var autoConnect: TreadmillAutoConnect

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.createAll(this)
        sensorHub.start()
        syncManager.start()
        autoConnect.start()
    }
}
