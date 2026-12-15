package pl.ciochu.treadcoach

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import pl.ciochu.treadcoach.core.notifications.NotificationChannels

@HiltAndroidApp
class TreadCoachApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationChannels.createAll(this)
    }
}
