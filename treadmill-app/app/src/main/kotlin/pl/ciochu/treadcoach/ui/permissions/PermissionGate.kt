package pl.ciochu.treadcoach.ui.permissions

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import pl.ciochu.treadcoach.R
import pl.ciochu.treadcoach.core.permissions.AppPermissions

/**
 * Shows [content] only once the Bluetooth runtime permissions are granted and the
 * adapter is on. Notification permission is requested alongside but is optional.
 * State is re-checked on every ON_RESUME (user may come back from Settings).
 */
@Composable
fun PermissionGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var askedOnce by rememberSaveable { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        askedOnce = true
        refresh++
    }
    val enableBt = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { refresh++ }

    // Reading `refresh` makes these recompute after every check trigger.
    val missingBt = remember(refresh) { AppPermissions.missing(context, AppPermissions.bluetooth) }
    val btEnabled = remember(refresh) { context.bluetoothAdapter()?.isEnabled == true }

    // Ask automatically on the very first launch.
    LaunchedEffect(Unit) {
        if (AppPermissions.missing(context).isNotEmpty() && !askedOnce) {
            launcher.launch(AppPermissions.startup.toTypedArray())
        }
    }

    when {
        missingBt.isNotEmpty() -> {
            val activity = context.findActivity()
            // After a denial, no rationale flag on any permission means "don't ask again".
            val permanentlyDenied = askedOnce && activity != null && missingBt.none {
                ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
            }
            PermissionRequestScreen(
                permanentlyDenied = permanentlyDenied,
                onGrant = { launcher.launch(AppPermissions.startup.toTypedArray()) },
                onOpenSettings = { context.openAppSettings() },
            )
        }
        !btEnabled -> BluetoothDisabledScreen(
            onEnable = {
                @Suppress("MissingPermission") // CONNECT is granted at this point (checked above).
                enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            },
        )
        else -> content()
    }
}

@Composable
private fun PermissionRequestScreen(
    permanentlyDenied: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    CenteredColumn {
        Icon(Icons.Filled.Bluetooth, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.perm_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.perm_body), style = MaterialTheme.typography.bodyLarge)
        if (AppPermissions.needsLegacyLocation) {
            Text(
                stringResource(R.string.perm_body_legacy_location),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (permanentlyDenied) {
            Text(
                stringResource(R.string.perm_denied_forever),
                color = MaterialTheme.colorScheme.error,
            )
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.perm_open_settings))
            }
        } else {
            Button(onClick = onGrant, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.perm_grant))
            }
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.perm_open_settings))
            }
        }
    }
}

@Composable
private fun BluetoothDisabledScreen(onEnable: () -> Unit) {
    CenteredColumn {
        Icon(Icons.Filled.Bluetooth, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.bt_disabled_title), style = MaterialTheme.typography.headlineMedium)
        Button(onClick = onEnable, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.bt_enable))
        }
    }
}

@Composable
private fun CenteredColumn(content: @Composable () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

private fun Context.bluetoothAdapter(): BluetoothAdapter? =
    getSystemService<BluetoothManager>()?.adapter

private fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

private fun Context.openAppSettings() {
    startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
