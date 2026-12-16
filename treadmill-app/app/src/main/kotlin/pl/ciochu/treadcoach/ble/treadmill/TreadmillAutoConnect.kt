package pl.ciochu.treadcoach.ble.treadmill

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.core.permissions.AppPermissions
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.entity.DeviceKind
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reconnects to the last used treadmill: when the app starts or comes to the
 * foreground, when Bluetooth is switched on, and (a few times, with growing
 * pauses) after the link drops. Pressing Disconnect turns it off until the
 * user connects again.
 */
@Singleton
class TreadmillAutoConnect @Inject constructor(
    @ApplicationContext private val context: Context,
    private val treadmill: TreadmillManager,
    private val knownDevices: KnownDeviceDao,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** The treadmill auto-connect would use, for the Home screen. */
    val lastTreadmill: StateFlow<KnownDeviceEntity?> = knownDevices.observe(DeviceKind.TREADMILL)
        .map { list -> list.firstOrNull { it.autoConnect } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private var started = false
    private var retries = 0
    private var retryJob: Job? = null

    fun start() {
        if (started) return
        started = true
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON) {
                        retries = 0
                        trigger()
                    }
                }
            },
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            treadmill.connection.collect { c ->
                when (c) {
                    is TreadmillConnection.Connected -> retries = 0
                    is TreadmillConnection.Failed -> scheduleRetry()
                    else -> Unit
                }
            }
        }
        trigger()
    }

    /** App start / back to the foreground. */
    fun trigger() {
        scope.launch { connectIfIdle() }
    }

    /** "Connect" button: also re-enables auto-connect after a manual disconnect. */
    fun connectNow(): Boolean {
        val d = lastTreadmill.value ?: return false
        retries = 0
        treadmill.connect(d.address, d.name)
        return true
    }

    fun disconnect() {
        retryJob?.cancel()
        treadmill.disconnectByUser()
    }

    private fun scheduleRetry() {
        if (treadmill.userDisconnected || retries >= MAX_RETRIES) return
        retries++
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(RETRY_BASE_MS * retries)
            connectIfIdle()
        }
    }

    private suspend fun connectIfIdle() {
        if (treadmill.userDisconnected) return
        when (treadmill.connection.value) {
            is TreadmillConnection.Connected, is TreadmillConnection.Connecting -> return
            else -> Unit
        }
        if (!AppPermissions.hasBluetooth(context)) return
        if (context.getSystemService<BluetoothManager>()?.adapter?.isEnabled != true) return
        val d = runCatching { knownDevices.lastAutoConnect(DeviceKind.TREADMILL) }.getOrNull() ?: return
        treadmill.connect(d.address, d.name)
    }

    private companion object {
        const val MAX_RETRIES = 3
        const val RETRY_BASE_MS = 5_000L
    }
}
