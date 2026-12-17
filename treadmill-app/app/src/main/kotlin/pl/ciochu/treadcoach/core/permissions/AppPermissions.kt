package pl.ciochu.treadcoach.core.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord

/**
 * Single source of truth for which runtime permissions the app needs on the
 * current API level. Must stay in sync with AndroidManifest.xml.
 */
object AppPermissions {

    /** BLE scan/connect (treadmill, HR) + advertise (virtual foot pod). */
    val bluetooth: List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            )
        } else {
            // API 26–30: BLE scan results are delivered only with location granted.
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    /** Foreground-service notification; without it the session runs but is invisible. */
    val notifications: List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyList()
        }

    /** Asked for together on first launch. */
    val startup: List<String> = bluetooth + notifications

    val needsLegacyLocation: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

    fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun missing(context: Context, permissions: List<String> = startup): List<String> =
        permissions.filterNot { isGranted(context, it) }

    fun hasBluetooth(context: Context): Boolean = missing(context, bluetooth).isEmpty()

    /** Health Connect permissions, requested from the HC screen (Stage 4), not at startup. */
    val healthConnect: Set<String> = setOf(
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getWritePermission(SpeedRecord::class),
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
    )

    fun healthConnectStatus(context: Context): Int = HealthConnectClient.getSdkStatus(context)
}
