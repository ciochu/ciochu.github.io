package pl.ciochu.treadcoach.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import dagger.hilt.android.AndroidEntryPoint
import pl.ciochu.treadcoach.MainActivity
import pl.ciochu.treadcoach.R
import pl.ciochu.treadcoach.core.notifications.NotificationChannels
import pl.ciochu.treadcoach.core.permissions.AppPermissions

/**
 * Foreground service that owns everything which must survive the screen turning
 * off: the BLE GATT connection to the treadmill, the HR sensor link, the virtual
 * RSC foot pod (GATT server + advertiser) and the WorkoutEngine timer.
 *
 * Stage 1: lifecycle and notification only. BLE (Stage 2), WorkoutEngine and
 * TTS (Stage 3) and the foot pod (Stage 4) are attached here later.
 */
@AndroidEntryPoint
class WorkoutSessionService : LifecycleService() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopSession()
                return START_NOT_STICKY
            }
            else -> if (!promoteToForeground()) return START_NOT_STICKY
        }
        // Not sticky: restarting without the live BLE state would leave the belt
        // running with nobody in control. Crash recovery is handled from Room.
        return START_NOT_STICKY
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
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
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

    private fun buildNotification(): Notification {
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
        return NotificationCompat.Builder(this, NotificationChannels.SESSION)
            .setSmallIcon(R.drawable.ic_stat_treadmill)
            .setContentTitle(getString(R.string.session_notification_title))
            .setContentText(getString(R.string.session_notification_idle))
            .setContentIntent(openApp)
            .addAction(0, getString(R.string.session_action_stop), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "WorkoutSession"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "pl.ciochu.treadcoach.action.STOP_SESSION"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, WorkoutSessionService::class.java),
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, WorkoutSessionService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
