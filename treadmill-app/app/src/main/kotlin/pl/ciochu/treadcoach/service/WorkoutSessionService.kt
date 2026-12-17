package pl.ciochu.treadcoach.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.MainActivity
import pl.ciochu.treadcoach.R
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.core.notifications.NotificationChannels
import pl.ciochu.treadcoach.core.permissions.AppPermissions
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.engine.WorkoutPhase
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.workout.WorkoutSessionController
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

/**
 * Foreground service that keeps the process (and so the treadmill link held by
 * [TreadmillManager]) alive while the screen is off. It runs exactly while a
 * treadmill is connected. The workout itself runs in [WorkoutSessionController]
 * (application scope); this service shows its progress and keeps it alive.
 */
@AndroidEntryPoint
class WorkoutSessionService : LifecycleService() {

    @Inject lateinit var treadmill: TreadmillManager

    @Inject lateinit var session: WorkoutSessionController

    @Inject @ApplicationScope
    lateinit var appScope: CoroutineScope

    private var observing = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            // Brake gently before dropping the link: the belt may be running.
            // Runs in the app scope so it completes even as this service stops.
            appScope.launch {
                // A running workout ramps down itself and is saved; otherwise brake directly.
                if (session.isRunning) session.stopAndJoin() else treadmill.rampDownAndStop()
                treadmill.disconnect()
            }
            return START_NOT_STICKY
        }
        if (!promoteToForeground()) return START_NOT_STICKY
        observeSession()
        // Not sticky: restarting without the live BLE state would leave the belt
        // running with nobody in control. Crash recovery is handled from Room.
        return START_NOT_STICKY
    }

    private fun observeSession() {
        if (observing) return
        observing = true
        lifecycleScope.launch {
            combine(treadmill.connection, treadmill.liveData, session.state) { conn, data, w ->
                val running = w != null && w.phase != WorkoutPhase.FINISHED && w.phase != WorkoutPhase.FAILED
                val text = when {
                    conn !is TreadmillConnection.Connected -> null
                    running -> buildString {
                        append("%.1f km/h · %.2f km · %s".format(data.speedKmh, w.distanceKm, Pace.formatDuration(w.elapsedSec)))
                        if (w.phase == WorkoutPhase.PAUSED) append(" · pauza")
                        w.step?.takeIf { w.stepCount > 1 }?.let { st ->
                            append(" · ").append(st.name)
                            w.stepRemainingSec?.let { append(" ").append(Pace.formatDuration(it)) }
                        }
                    }
                    else -> buildString {
                        append("%.1f km/h".format(data.speedKmh))
                        data.distanceKm?.let { append(" · %.2f km".format(it)) }
                        data.elapsedSec?.let { append(" · ").append(Pace.formatDuration(it)) }
                    }
                }
                conn to text
            }.distinctUntilChanged().collect { (conn, text) ->
                when (conn) {
                    is TreadmillConnection.Connected ->
                        getSystemService<NotificationManager>()?.notify(NOTIFICATION_ID, buildNotification(conn.name, text))
                    is TreadmillConnection.Connecting -> Unit
                    else -> stopSession()
                }
            }
        }
    }

    private fun promoteToForeground(): Boolean {
        // Android 14+ throws SecurityException for a connectedDevice FGS when the
        // Bluetooth runtime permissions are missing; check first.
        if (!AppPermissions.hasBluetooth(this)) {
            Log.w(TAG, "Bluetooth permissions missing; not starting session")
            stopSelf()
            return false
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(null, null), type)
            true
        } catch (e: RuntimeException) {
            // ForegroundServiceStartNotAllowedException (API 31+) or SecurityException.
            Log.e(TAG, "Cannot start foreground session", e)
            stopSelf()
            false
        }
    }

    private fun stopSession() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(deviceName: String?, text: String?): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, WorkoutSessionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val title = deviceName?.let { getString(R.string.session_notification_title) + ": " + it }
            ?: getString(R.string.session_notification_title)
        return NotificationCompat.Builder(this, NotificationChannels.SESSION)
            .setSmallIcon(R.drawable.ic_stat_treadmill)
            .setContentTitle(title)
            .setContentText(text ?: getString(R.string.session_notification_idle))
            .setContentIntent(openApp)
            .addAction(0, getString(R.string.session_action_stop), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "WorkoutSession"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "pl.ciochu.treadcoach.action.STOP_SESSION"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, WorkoutSessionService::class.java),
                )
            }.onFailure { Log.w(TAG, "Session service not started", it) }
        }
    }
}
