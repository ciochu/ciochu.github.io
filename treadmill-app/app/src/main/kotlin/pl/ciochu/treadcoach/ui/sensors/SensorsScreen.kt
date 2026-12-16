package pl.ciochu.treadcoach.ui.sensors

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.health.connect.client.PermissionController
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.ble.footpod.FootPodState
import pl.ciochu.treadcoach.ble.footpod.RscFootPodServer
import pl.ciochu.treadcoach.ble.hr.HeartRateMonitor
import pl.ciochu.treadcoach.ble.hr.HrReading
import pl.ciochu.treadcoach.ble.hr.HrSensorState
import pl.ciochu.treadcoach.ble.scanner.BleScanner
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.entity.DeviceKind
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.domain.model.live.DiscoveredDevice
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.health.HealthConnectExporter
import pl.ciochu.treadcoach.protocol.BleUuids
import pl.ciochu.treadcoach.settings.UserPreferences
import pl.ciochu.treadcoach.settings.WorkoutPrefs
import pl.ciochu.treadcoach.ui.theme.StatusColors
import javax.inject.Inject

@HiltViewModel
class SensorsViewModel @Inject constructor(
    private val store: UserPreferences,
    footPod: RscFootPodServer,
    private val hr: HeartRateMonitor,
    private val scanner: BleScanner,
    knownDevices: KnownDeviceDao,
    treadmill: TreadmillManager,
    val health: HealthConnectExporter,
) : ViewModel() {
    val prefs: StateFlow<WorkoutPrefs> = store.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, WorkoutPrefs())
    val footPodState: StateFlow<FootPodState> = footPod.state
    val treadmillConnection: StateFlow<TreadmillConnection> = treadmill.connection
    val hrState: StateFlow<HrSensorState> = hr.state
    val hrReading: StateFlow<HrReading?> = hr.reading
    val knownHr: StateFlow<List<KnownDeviceEntity>> = knownDevices.observe(DeviceKind.HEART_RATE)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _found = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val found: StateFlow<List<DiscoveredDevice>> = _found.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private var scanJob: Job? = null

    private val _hcGranted = MutableStateFlow(false)
    val hcGranted: StateFlow<Boolean> = _hcGranted.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun refreshHealth() = viewModelScope.launch { _hcGranted.value = runCatching { health.hasPermissions() }.getOrDefault(false) }

    fun setFootPod(v: Boolean) = viewModelScope.launch { store.setFootPodEnabled(v) }
    fun setHealthExport(v: Boolean) = viewModelScope.launch { store.setHealthConnectExport(v) }

    fun scanHr() {
        scanJob?.cancel()
        _found.value = emptyList()
        _scanning.value = true
        _message.value = null
        scanJob = viewModelScope.launch {
            val timeout = launch {
                kotlinx.coroutines.delay(15_000)
                scanJob?.cancel()
            }
            try {
                scanner.scanForService(BleUuids.HEART_RATE_SERVICE)
                    .catch { _message.value = it.message }
                    .collect { d ->
                        _found.value = (_found.value.filterNot { it.address == d.address } + d).sortedByDescending { it.rssi }
                    }
            } finally {
                timeout.cancel()
                _scanning.value = false
            }
        }
    }

    fun connectHr(address: String, name: String?) {
        scanJob?.cancel()
        hr.connect(address, name)
    }

    fun disconnectHr() = hr.disconnect()
    fun forgetHr(address: String) = viewModelScope.launch { hr.forget(address) }

    override fun onCleared() {
        scanJob?.cancel()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SensorsScreen(onBack: () -> Unit, vm: SensorsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val footPod by vm.footPodState.collectAsStateWithLifecycle()
    val treadmill by vm.treadmillConnection.collectAsStateWithLifecycle()
    val hrState by vm.hrState.collectAsStateWithLifecycle()
    val hrReading by vm.hrReading.collectAsStateWithLifecycle()
    val known by vm.knownHr.collectAsStateWithLifecycle()
    val found by vm.found.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val hcGranted by vm.hcGranted.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val hcLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        vm.refreshHealth()
    }
    LaunchedEffect(Unit) { vm.refreshHealth() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Zegarek i czujniki") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // --- Foot pod ---
            item {
                Section("Foot pod dla Garmina") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Udostępniaj prędkość bieżni jako czujnik nożny (RSC)", Modifier.weight(1f))
                        Switch(checked = prefs.footPodEnabled, onCheckedChange = vm::setFootPod)
                    }
                    val (text, color) = when (val s = footPod) {
                        FootPodState.Off -> (if (prefs.footPodEnabled && treadmill !is TreadmillConnection.Connected) "Włączy się po połączeniu z bieżnią" else "Wyłączony") to null
                        FootPodState.Starting -> "Uruchamianie…" to null
                        is FootPodState.Active -> when {
                            s.subscribers > 0 -> "Wysyła dane do: ${s.connected.joinToString()}" to StatusColors.ok
                            s.connected.isNotEmpty() -> "Połączony: ${s.connected.joinToString()} (czeka na subskrypcję)" to StatusColors.warning
                            else -> "Rozgłasza się, czeka na zegarek" to StatusColors.warning
                        }
                        is FootPodState.Failed -> "Błąd: ${s.reason}" to StatusColors.critical
                    }
                    Text(text, color = color ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Na zegarku Garmin: Ustawienia → Czujniki i akcesoria → Dodaj nowy → Czujnik nożny (Foot Pod). " +
                            "Potem w czujniku ustaw „Tryb prędkości: Zawsze” (Speed Source: Always), " +
                            "kalibrację 100 % i bieg w trybie „Bieżnia”.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // --- HR sensor ---
            item {
                Section("Czujnik tętna") {
                    val (text, color) = when (val s = hrState) {
                        HrSensorState.Disconnected -> "Nie połączono" to null
                        is HrSensorState.Connecting -> "Łączenie z ${s.name}…" to null
                        is HrSensorState.Connected -> "${s.name}: ${hrReading?.bpm?.let { "$it bpm" } ?: "czekam na odczyt"}" to StatusColors.ok
                        is HrSensorState.Reconnecting -> "${s.name}: ${s.reason}, ponawiam…" to StatusColors.warning
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Favorite, null, tint = color ?: MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(" $text", Modifier.weight(1f), color = color ?: MaterialTheme.colorScheme.onSurface)
                        if (hrState !is HrSensorState.Disconnected) OutlinedButton(onClick = vm::disconnectHr) { Text("Rozłącz") }
                    }
                    Text(
                        "Pas piersiowy lub zegarek z włączonym „Nadawaniem tętna” (Garmin: menu treningu → Nadawaj tętno). " +
                            "Tętno z czujnika ma pierwszeństwo przed uchwytami bieżni.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = vm::scanHr, enabled = !scanning) { Text(if (scanning) "Szukam…" else "Szukaj czujników tętna") }
                    message?.let { Text(it, color = StatusColors.critical) }
                }
            }
            items(found, key = { "f" + it.address }) { d ->
                ListItem(
                    modifier = Modifier.clickable { vm.connectHr(d.address, d.name) },
                    supportingContent = { Text("${d.address} · ${d.rssi} dBm") },
                ) { Text(d.name ?: "Czujnik tętna") }
            }
            if (known.isNotEmpty()) {
                item { Text("Zapamiętane", style = MaterialTheme.typography.titleSmall) }
                items(known, key = { "k" + it.address }) { d ->
                    ListItem(
                        modifier = Modifier.clickable { vm.connectHr(d.address, d.name) },
                        supportingContent = { Text(d.address) },
                        trailingContent = {
                            IconButton(onClick = { vm.forgetHr(d.address) }) { Icon(Icons.Filled.Delete, "Zapomnij") }
                        },
                    ) { Text(d.name ?: d.address) }
                }
            }

            // --- Health Connect ---
            item {
                Section("Health Connect") {
                    when (vm.health.availability()) {
                        HealthConnectExporter.Availability.NOT_INSTALLED, HealthConnectExporter.Availability.NEEDS_UPDATE -> {
                            Text("Health Connect nie jest zainstalowany lub wymaga aktualizacji.")
                            Button(onClick = {
                                val uri = "market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding".toUri()
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.android.vending")) }
                            }) { Text("Otwórz Sklep Play") }
                        }
                        HealthConnectExporter.Availability.AVAILABLE -> {
                            if (hcGranted) {
                                Text("Uprawnienia nadane", color = StatusColors.ok)
                            } else {
                                Button(onClick = { hcLauncher.launch(vm.health.writePermissions) }) { Text("Nadaj uprawnienia") }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Wysyłaj zakończone treningi (dystans, prędkość, tętno, kcal)", Modifier.weight(1f))
                                Switch(
                                    checked = prefs.healthConnectExport,
                                    onCheckedChange = vm::setHealthExport,
                                    enabled = hcGranted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
