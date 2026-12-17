package pl.ciochu.treadcoach.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import pl.ciochu.treadcoach.data.local.dao.WorkoutDao
import pl.ciochu.treadcoach.data.local.entity.SyncStatus
import pl.ciochu.treadcoach.data.local.entity.WorkoutEntity
import pl.ciochu.treadcoach.data.repository.LocalUser
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.ui.common.BackTopBar
import pl.ciochu.treadcoach.ui.theme.StatusColors
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

enum class Period(val label: String, val days: Long?) {
    WEEK("7 dni", 7), MONTH("30 dni", 30), YEAR("Rok", 365), ALL("Wszystko", null)
}

data class HistoryUi(
    val period: Period = Period.MONTH,
    val program: String? = null,
    val programs: List<String> = emptyList(),
    val workouts: List<WorkoutEntity> = emptyList(),
) {
    val totalKm: Double get() = workouts.sumOf { it.distanceKm }
    val totalSec: Int get() = workouts.sumOf { it.durationSec }
}

@HiltViewModel
class HistoryViewModel @Inject constructor(dao: WorkoutDao) : ViewModel() {
    private val period = MutableStateFlow(Period.MONTH)
    private val program = MutableStateFlow<String?>(null)

    val ui: StateFlow<HistoryUi> = combine(dao.observeFinished(LocalUser.UID), period, program) { all, p, prog ->
        val from = p.days?.let { System.currentTimeMillis() - it * 86_400_000L } ?: 0L
        val inPeriod = all.filter { it.startedAtMs >= from }
        HistoryUi(
            period = p,
            program = prog,
            programs = inPeriod.map { it.programName }.distinct().sorted(),
            workouts = inPeriod.filter { prog == null || it.programName == prog },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUi())

    fun setPeriod(p: Period) {
        period.value = p
    }

    fun setProgram(p: String?) {
        program.value = if (program.value == p) null else p
    }
}

@Composable
fun HistoryScreen(onBack: () -> Unit, onOpen: (String) -> Unit, vm: HistoryViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    Scaffold(topBar = { BackTopBar("Historia", onBack) }) { padding ->
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Period.entries.forEach { p -> FilterChip(selected = ui.period == p, onClick = { vm.setPeriod(p) }, label = { Text(p.label) }) }
                }
            }
            if (ui.programs.size > 1) {
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ui.programs.forEach { p -> FilterChip(selected = ui.program == p, onClick = { vm.setProgram(p) }, label = { Text(p) }) }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Stat("Treningi", ui.workouts.size.toString(), Modifier.weight(1f))
                        Stat("Dystans", "%.1f km".format(ui.totalKm), Modifier.weight(1f))
                        Stat("Czas", Pace.formatDuration(ui.totalSec), Modifier.weight(1f))
                    }
                }
            }
            if (ui.workouts.isEmpty()) item { Text("Brak treningów w tym okresie.") }
            items(ui.workouts, key = { it.id }) { w ->
                ListItem(
                    modifier = Modifier.clickable { onOpen(w.id) },
                    supportingContent = {
                        Text(
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(w.startedAtMs)) +
                                " · " + Pace.formatDuration(w.durationSec) + (w.avgHr?.let { " · śr. $it bpm" } ?: ""),
                        )
                    },
                    trailingContent = {
                        Column {
                            Text("%.2f km".format(w.distanceKm), style = MaterialTheme.typography.titleMedium)
                            if (w.syncStatus == SyncStatus.FAILED) Text("nie wysłano", color = StatusColors.critical, style = MaterialTheme.typography.labelSmall)
                        }
                    },
                ) { Text(w.programName) }
            }
        }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
}
