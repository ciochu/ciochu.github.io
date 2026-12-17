package pl.ciochu.treadcoach.core.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.getSystemService
import pl.ciochu.treadcoach.R

object NotificationChannels {
    /** Ongoing notification of the foreground workout service. Silent. */
    const val SESSION = "workout_session"

    /** Maintenance due / shoe wear alerts. */
    const val ALERTS = "maintenance_alerts"

    fun createAll(context: Context) {
        val manager = context.getSystemService<NotificationManager>() ?: return
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(
                    SESSION,
                    context.getString(R.string.channel_session_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = context.getString(R.string.channel_session_desc)
                    setShowBadge(false)
                },
                NotificationChannel(
                    ALERTS,
                    context.getString(R.string.channel_alerts_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.channel_alerts_desc)
                },
            ),
        )
    }
}
