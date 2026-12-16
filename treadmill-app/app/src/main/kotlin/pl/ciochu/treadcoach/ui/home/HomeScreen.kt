package pl.ciochu.treadcoach.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import androidx.lifecycle.viewModelScope
import pl.ciochu.treadcoach.data.remote.auth.AuthManager
import pl.ciochu.treadcoach.data.repository.FirestoreTreadmillRepository
import pl.ciochu.treadcoach.domain.model.ServiceStatus
import pl.ciochu.treadcoach.ui.common.color
import pl.ciochu.treadcoach.ui.common.km
import pl.ciochu.treadcoach.ui.shoes.ShoeSource
import pl.ciochu.treadcoach.domain.engine.WorkoutPhase
import pl.ciochu.treadcoach.domain.engine.WorkoutState
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.workout.WorkoutSessionController
import javax.inject.Inject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import pl.ciochu.treadcoach.ui.navigation.Route

private data class HomeEntry(val title: String, val subtitle: String, val icon: ImageVector, val route: Route)

private val entries = listOf(
    HomeEntry("Połącz z bieżnią", "Skaner i diagnostyka BLE (FTMS / FitShow)", Icons.Filled.Bluetooth, Route.BleDiagnostics),
    HomeEntry("Rozpocznij trening", "Wolny trening, interwały, gotowe programy", Icons.AutoMirrored.Filled.DirectionsRun, Route.ProgramPicker),
    HomeEntry("Zegarek i czujniki", "Foot pod dla Garmina, tętno BLE, Health Connect", Icons.Filled.Watch, Route.Sensors),
    HomeEntry("Serwis bieżni", "Smarowanie i wymiana pasa", Icons.Filled.Build, Route.Maintenance),
    HomeEntry("Buty", "Przebieg i zużycie", Icons.Filled.FitnessCenter, Route.Shoes),
    HomeEntry("Historia", "Treningi i statystyki", Icons.Filled.History, Route.History),
)

data class HomeAlert(val text: String, val status: ServiceStatus, val route: Route)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    session: WorkoutSessionController,
    auth: AuthManager,
    treadmills: FirestoreTreadmillRepository,
    shoes: ShoeSource,
) : ViewModel() {
    val workout: StateFlow<WorkoutState?> = session.state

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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onNavigate: (Route) -> Unit, vm: HomeViewModel = hiltViewModel()) {
    val workout by vm.workout.collectAsStateWithLifecycle()
    val alerts by vm.alerts.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TreadCoach") },
                actions = {
                    IconButton(onClick = { onNavigate(Route.Account) }) { Icon(Icons.Filled.AccountCircle, "Konto") }
                    IconButton(onClick = { onNavigate(Route.Settings) }) { Icon(Icons.Filled.Settings, "Ustawienia") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(alerts) { a ->
                ListItem(
                    modifier = Modifier.clickable { onNavigate(a.route) },
                    leadingContent = { Icon(Icons.Filled.Warning, null, tint = a.status.color()) },
                ) { Text(a.text, color = a.status.color()) }
            }
            workout?.let { w ->
                item {
                    val active = w.phase != WorkoutPhase.FINISHED && w.phase != WorkoutPhase.FAILED
                    Card(
                        onClick = { onNavigate(Route.ActiveWorkout) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        ListItem(
                            supportingContent = {
                                Text("%.1f km/h · %.2f km · %s".format(w.speedKmh, w.distanceKm, Pace.formatDuration(w.elapsedSec)))
                            },
                            leadingContent = { Icon(Icons.AutoMirrored.Filled.DirectionsRun, null) },
                        ) { Text(if (active) "Trwa: ${w.programName}" else "Zakończono: ${w.programName}") }
                    }
                }
            }
            items(entries) { entry ->
                ListItem(
                    modifier = Modifier.clickable { onNavigate(entry.route) },
                    supportingContent = { Text(entry.subtitle) },
                    leadingContent = { Icon(entry.icon, contentDescription = null) },
                ) { Text(entry.title) }
            }
        }
    }
}
