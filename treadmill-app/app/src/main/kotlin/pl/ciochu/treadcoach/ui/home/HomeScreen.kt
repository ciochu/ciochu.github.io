package pl.ciochu.treadcoach.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.ble.treadmill.TreadmillAutoConnect
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.data.local.entity.KnownDeviceEntity
import pl.ciochu.treadcoach.data.remote.auth.AuthManager
import pl.ciochu.treadcoach.data.repository.FirestoreTreadmillRepository
import pl.ciochu.treadcoach.data.repository.LocalProgramRepository
import pl.ciochu.treadcoach.data.repository.LocalUser
import pl.ciochu.treadcoach.domain.engine.WorkoutPhase
import pl.ciochu.treadcoach.domain.engine.WorkoutState
import pl.ciochu.treadcoach.domain.model.ServiceStatus
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.domain.model.program.ProgramCategory
import pl.ciochu.treadcoach.domain.model.program.SpeedProfile
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.domain.model.program.estimatedKm
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.ui.common.SpeedProfileChart
import pl.ciochu.treadcoach.ui.common.color
import pl.ciochu.treadcoach.ui.common.km
import pl.ciochu.treadcoach.ui.navigation.Route
import pl.ciochu.treadcoach.ui.shoes.ShoeSource
import pl.ciochu.treadcoach.ui.theme.StatusColors
import pl.ciochu.treadcoach.workout.WorkoutSessionController
import javax.inject.Inject

data class HomeAlert(val text: String, val status: ServiceStatus, val route: Route)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val session: WorkoutSessionController,
    private val autoConnect: TreadmillAutoConnect,
    treadmill: TreadmillManager,
    auth: AuthManager,
    treadmills: FirestoreTreadmillRepository,
    programRepo: LocalProgramRepository,
    private val shoes: ShoeSource,
) : ViewModel() {
    val workout: StateFlow<WorkoutState?> = session.state
    val connection: StateFlow<TreadmillConnection> = treadmill.connection
    val live: StateFlow<TreadmillLiveData> = treadmill.liveData
    val lastTreadmill: StateFlow<KnownDeviceEntity?> = autoConnect.lastTreadmill

    /** Own programs first, then the built-in ones. */
    val programs: StateFlow<List<WorkoutProgram>> = programRepo.observeCustomPrograms(LocalUser.UID)
        .map { it + programRepo.builtInPrograms() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), programRepo.builtInPrograms())

    private val _errors = Channel<String>(Channel.BUFFERED)
    val errors = _errors.receiveAsFlow()
    private val _started = Channel<Unit>(Channel.BUFFERED)
    val started = _started.receiveAsFlow()

    fun onResume() = autoConnect.trigger()
    fun connect(): Boolean = autoConnect.connectNow()
    fun disconnect() = autoConnect.disconnect()
    val isWorkoutRunning: Boolean get() = session.isRunning

    fun start(p: WorkoutProgram) = viewModelScope.launch {
        val list = shoes.shoes.first().filter { it.isActive }
        val shoe = (list.firstOrNull { it.isDefault } ?: list.firstOrNull())?.id
        val error = session.start(p, shoe)
        if (error == null) _started.send(Unit) else _errors.send(error)
    }

    /** Service due on a shared treadmill, worn-out shoes. */
    val alerts: StateFlow<List<HomeAlert>> = combine(
        auth.user.flatMapLatest { u -> u?.let { treadmills.observeMyTreadmills(it.uid).catch { emit(emptyList()) } } ?: flowOf(emptyList()) },
        shoes.shoes,
    ) { tms, sh ->
        buildList {
            for (t in tms) {
                val l = t.lubrication.status(t.totalDistanceKm)
                if (l != ServiceStatus.OK) {
                    add(HomeAlert("${t.name}: " + if (l == ServiceStatus.OVERDUE) "czas nasmarować pas" else "smarowanie za ${km(t.lubrication.kmRemaining(t.totalDistanceKm))}", l, Route.Maintenance))
                }
                val b = t.beltChange.status(t.totalDistanceKm)
                if (b != ServiceStatus.OK) add(HomeAlert("${t.name}: " + if (b == ServiceStatus.OVERDUE) "czas wymienić pas" else "wymiana pasa wkrótce", b, Route.Maintenance))
            }
            for (s in sh.filter { it.isActive && it.wearStatus != ServiceStatus.OK }) {
                add(HomeAlert("Buty ${s.brand} ${s.name}".trim() + ": %.0f z %.0f km".format(s.currentKm, s.maxKm), s.wearStatus, Route.Shoes))
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

private data class Shortcut(val title: String, val icon: ImageVector, val route: Route)

private val shortcuts = listOf(
    Shortcut("Historia", Icons.Filled.History, Route.History),
    Shortcut("Zegarek i czujniki", Icons.Filled.Watch, Route.Sensors),
    Shortcut("Buty", Icons.Filled.FitnessCenter, Route.Shoes),
    Shortcut("Serwis bieżni", Icons.Filled.Build, Route.Maintenance),
    Shortcut("Kreator interwałów", Icons.Filled.Add, Route.ProgramEditor(null)),
    Shortcut("Diagnostyka BLE", Icons.Filled.Bluetooth, Route.BleDiagnostics),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onNavigate: (Route) -> Unit, vm: HomeViewModel = hiltViewModel()) {
    val workout by vm.workout.collectAsStateWithLifecycle()
    val alerts by vm.alerts.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val last by vm.lastTreadmill.collectAsStateWithLifecycle()
    val programs by vm.programs.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var preview by remember { mutableStateOf<WorkoutProgram?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume() }
    LaunchedEffect(Unit) { launch { vm.errors.collect { snackbar.showSnackbar(it) } }; vm.started.collect { onNavigate(Route.ActiveWorkout) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TreadCoach", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { onNavigate(Route.Account) }) { Icon(Icons.Filled.AccountCircle, "Konto") }
                    IconButton(onClick = { onNavigate(Route.Settings) }) { Icon(Icons.Filled.Settings, "Ustawienia") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ConnectionCard(
                    connection, live, last,
                    onConnect = { if (!vm.connect()) onNavigate(Route.BleDiagnostics) },
                    onDisconnect = { if (vm.isWorkoutRunning) confirmDisconnect = true else vm.disconnect() },
                    onPick = { onNavigate(Route.BleDiagnostics) },
                )
            }
            items(alerts) { a -> AlertRow(a) { onNavigate(a.route) } }
            workout?.let { w -> item { ActiveWorkoutCard(w) { onNavigate(Route.ActiveWorkout) } } }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Treningi", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onNavigate(Route.ProgramPicker) }) { Text("Wszystkie") }
                }
            }
            items(programs.chunked(2), key = { row -> row.joinToString { it.id } }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { p -> ProgramTile(p, Modifier.weight(1f)) { preview = p } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            item { Text("Więcej", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
            items(shortcuts.chunked(2)) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { s -> ShortcutTile(s, Modifier.weight(1f)) { onNavigate(s.route) } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    preview?.let { p ->
        val connected = connection is TreadmillConnection.Connected
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(p.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SpeedProfileChart(SpeedProfile.of(p), Modifier.fillMaxWidth().height(140.dp), showAxis = true)
                    ProgramFacts(p)
                    if (p.description.isNotBlank()) Text(p.description, style = MaterialTheme.typography.bodyMedium)
                    if (!connected) Text("Bieżnia nie jest połączona.", color = StatusColors.warning)
                }
            },
            confirmButton = {
                Button(enabled = connected, onClick = {
                    preview = null
                    vm.start(p)
                }) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Text(" Start")
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Anuluj") } },
        )
    }
    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Rozłączyć bieżnię?") },
            text = { Text("Trwa trening. Po rozłączeniu aplikacja przestanie sterować bieżnią, a trening zostanie zapisany w obecnym stanie.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDisconnect = false
                    vm.disconnect()
                }) { Text("Rozłącz") }
            },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun ConnectionCard(
    c: TreadmillConnection,
    live: TreadmillLiveData,
    last: KnownDeviceEntity?,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onPick: () -> Unit,
) {
    val (dot, title, subtitle) = when (c) {
        is TreadmillConnection.Connected -> Triple(
            StatusColors.ok,
            c.name ?: "Bieżnia",
            "Połączono · ${c.protocol.name}" + (if (!c.hasControl) " · tylko odczyt" else "") +
                if (live.speedKmh > 0) " · %.1f km/h".format(live.speedKmh) else "",
        )
        is TreadmillConnection.Connecting -> Triple(StatusColors.warning, last?.name ?: "Bieżnia", "Łączenie…")
        is TreadmillConnection.Scanning -> Triple(StatusColors.warning, "Bieżnia", "Wyszukiwanie…")
        is TreadmillConnection.Failed -> Triple(StatusColors.critical, last?.name ?: "Bieżnia", c.reason)
        TreadmillConnection.Disconnected -> Triple(
            MaterialTheme.colorScheme.outline,
            last?.name ?: "Brak bieżni",
            if (last != null) "Rozłączono" else "Wyszukaj bieżnię, aby się połączyć",
        )
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.BottomEnd) {
                Icon(
                    if (c is TreadmillConnection.Connected) Icons.Filled.BluetoothConnected else if (c is TreadmillConnection.Failed) Icons.Filled.BluetoothDisabled else Icons.Filled.Bluetooth,
                    null,
                    modifier = Modifier.size(32.dp),
                )
                Box(Modifier.size(10.dp).background(dot, CircleShape))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            when (c) {
                is TreadmillConnection.Connected -> OutlinedButton(onClick = onDisconnect) { Text("Rozłącz") }
                is TreadmillConnection.Connecting, TreadmillConnection.Scanning -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    TextButton(onClick = onDisconnect) { Text("Anuluj") }
                }
                else -> Column(horizontalAlignment = Alignment.End) {
                    Button(onClick = if (last != null) onConnect else onPick) { Text(if (last != null) "Połącz" else "Znajdź") }
                    if (last != null) TextButton(onClick = onPick) { Text("Inna bieżnia") }
                }
            }
        }
    }
}

@Composable
private fun AlertRow(a: HomeAlert, onClick: () -> Unit) {
    Card(onClick = onClick, colors = CardDefaults.cardColors(containerColor = a.status.color().copy(alpha = 0.12f))) {
        Row(Modifier.padding(12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, tint = a.status.color())
            Text(a.text, color = a.status.color(), modifier = Modifier.padding(start = 12.dp))
        }
    }
}

@Composable
private fun ActiveWorkoutCard(w: WorkoutState, onClick: () -> Unit) {
    val active = w.phase != WorkoutPhase.FINISHED && w.phase != WorkoutPhase.FAILED
    Card(onClick = onClick, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.DirectionsRun, null)
                Text(
                    if (active) "Trwa: ${w.programName}" else "Zakończono: ${w.programName}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                Text("%.1f km/h".format(w.speedKmh), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            SpeedProfileChart(w.profile, Modifier.fillMaxWidth().height(64.dp), positionSec = w.planPositionSec, trace = w.trace, compact = true)
            Text("%.2f km · %s".format(w.distanceKm, Pace.formatDuration(w.elapsedSec)), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ProgramTile(p: WorkoutProgram, modifier: Modifier, onClick: () -> Unit) {
    val bars = remember(p) { SpeedProfile.of(p) }
    Card(onClick = onClick, modifier = modifier) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.fillMaxWidth().height(72.dp)
                    .background(Color(0xFF0B0E11), MaterialTheme.shapes.small)
                    .padding(6.dp),
            ) {
                if (p.category == ProgramCategory.MANUAL) {
                    Icon(
                        Icons.AutoMirrored.Filled.ShowChart, null,
                        modifier = Modifier.align(Alignment.Center).size(36.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    SpeedProfileChart(bars, Modifier.fillMaxWidth().height(60.dp), compact = true)
                }
            }
            Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, minLines = 2)
            ProgramFacts(p, small = true)
        }
    }
}

@Composable
private fun ProgramFacts(p: WorkoutProgram, small: Boolean = false) {
    val bars = remember(p) { SpeedProfile.of(p) }
    val parts = buildList {
        if (p.category == ProgramCategory.MANUAL) add("Ty sterujesz") else {
            p.estimatedDurationSec()?.let { add(Pace.formatDuration(it)) }
            bars.estimatedKm()?.let { add("%.1f km".format(it)) }
            bars.filter { it.kmh > 0 }.maxOfOrNull { it.kmh }?.let { add("max %.1f km/h".format(it)) }
            if (bars.any { it.mode == pl.ciochu.treadcoach.domain.model.program.BarMode.HR }) add("wg tętna")
        }
    }
    Text(
        parts.joinToString(" · "),
        style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ShortcutTile(s: Shortcut, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier) {
        Row(Modifier.padding(14.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(s.icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(s.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp), maxLines = 2)
        }
    }
}
