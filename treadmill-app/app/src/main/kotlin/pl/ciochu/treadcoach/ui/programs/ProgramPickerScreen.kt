package pl.ciochu.treadcoach.ui.programs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import pl.ciochu.treadcoach.domain.model.program.SpeedProfile
import pl.ciochu.treadcoach.ui.common.SpeedProfileChart
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.data.repository.LocalProgramRepository
import pl.ciochu.treadcoach.data.repository.LocalUser
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.domain.model.program.WorkoutProgram
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.ui.theme.StatusColors
import pl.ciochu.treadcoach.workout.WorkoutSessionController
import pl.ciochu.treadcoach.domain.model.Shoe
import pl.ciochu.treadcoach.ui.shoes.ShoeSource
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import javax.inject.Inject

@HiltViewModel
class ProgramPickerViewModel @Inject constructor(
    private val programs: LocalProgramRepository,
    private val session: WorkoutSessionController,
    treadmill: TreadmillManager,
    shoeSource: ShoeSource,
) : ViewModel() {
    val shoes: StateFlow<List<Shoe>> = shoeSource.shoes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val builtIn: List<WorkoutProgram> = programs.builtInPrograms()
    val custom: StateFlow<List<WorkoutProgram>> = programs.observeCustomPrograms(LocalUser.UID)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val connection: StateFlow<TreadmillConnection> = treadmill.connection

    private val _events = Channel<Event>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    sealed interface Event {
        data object Started : Event
        data class Error(val message: String) : Event
    }

    fun start(p: WorkoutProgram, shoeId: String?) = viewModelScope.launch {
        val error = session.start(p, shoeId = shoeId)
        _events.send(if (error == null) Event.Started else Event.Error(error))
    }

    fun delete(p: WorkoutProgram) = viewModelScope.launch { programs.deleteCustomProgram(LocalUser.UID, p.id) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgramPickerScreen(
    onBack: () -> Unit,
    onStarted: () -> Unit,
    onEdit: (String?) -> Unit,
    onConnect: () -> Unit,
    vm: ProgramPickerViewModel = hiltViewModel(),
) {
    val custom by vm.custom.collectAsStateWithLifecycle()
    val shoes by vm.shoes.collectAsStateWithLifecycle()
    // null = not chosen yet (use the default pair), NO_SHOES = explicitly none.
    var shoeChoice by remember { mutableStateOf<String?>(null) }
    val activeShoes = shoes.filter { it.isActive }
    val shoeId = when (shoeChoice) {
        null -> (activeShoes.firstOrNull { it.isDefault } ?: activeShoes.firstOrNull())?.id
        NO_SHOES -> null
        else -> shoeChoice
    }
    val connection by vm.connection.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var preview by remember { mutableStateOf<WorkoutProgram?>(null) }
    var toDelete by remember { mutableStateOf<WorkoutProgram?>(null) }

    LaunchedEffect(Unit) {
        vm.events.collect {
            when (it) {
                ProgramPickerViewModel.Event.Started -> onStarted()
                is ProgramPickerViewModel.Event.Error -> snackbar.showSnackbar(it.message)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Programy") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { onEdit(null) }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Kreator interwałów") })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (connection !is TreadmillConnection.Connected) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Bieżnia nie jest połączona.", Modifier.weight(1f), color = StatusColors.warning)
                            Button(onClick = onConnect) { Text("Połącz") }
                        }
                    }
                }
            }
            if (custom.isNotEmpty()) {
                item { Text("Moje programy", style = MaterialTheme.typography.titleMedium) }
                items(custom, key = { it.id }) { p ->
                    ProgramCard(p, onClick = { preview = p }) {
                        IconButton(onClick = { onEdit(p.id) }) { Icon(Icons.Filled.Edit, "Edytuj") }
                        IconButton(onClick = { toDelete = p }) { Icon(Icons.Filled.Delete, "Usuń") }
                    }
                }
            }
            item { Text("Gotowe programy", style = MaterialTheme.typography.titleMedium) }
            items(vm.builtIn, key = { it.id }) { p -> ProgramCard(p, onClick = { preview = p }) }
        }
    }

    preview?.let { p ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text(p.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ProgramPreview(p)
                    if (activeShoes.isNotEmpty()) ShoePicker(activeShoes, shoeId) { shoeChoice = it ?: NO_SHOES }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    preview = null
                    vm.start(p, shoeId)
                }) { Text("Start") }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Anuluj") } },
        )
    }
    toDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Usunąć „${p.name}”?") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(p)
                    toDelete = null
                }) { Text("Usuń") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun ProgramCard(p: WorkoutProgram, onClick: () -> Unit, actions: @Composable () -> Unit = {}) {
    val bars = androidx.compose.runtime.remember(p) { SpeedProfile.of(p) }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!p.isManual) {
                SpeedProfileChart(bars, Modifier.width(96.dp).height(56.dp).padding(end = 12.dp), compact = true)
            }
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium)
                if (p.description.isNotBlank()) Text(p.description, style = MaterialTheme.typography.bodySmall)
                p.estimatedDurationSec()?.let {
                    Text("ok. ${Pace.formatDuration(it)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
            actions()
        }
    }
}

@Composable
fun ProgramPreview(p: WorkoutProgram) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!p.isManual) SpeedProfileChart(SpeedProfile.of(p), Modifier.fillMaxWidth().height(120.dp), showAxis = true)
        if (p.description.isNotBlank()) Text(p.description)
        p.blocks.forEach { b -> Text("• ${b.describe()}", style = MaterialTheme.typography.bodySmall) }
        p.estimatedDurationSec()?.let { Text("Czas: ${Pace.formatDuration(it)}", style = MaterialTheme.typography.labelLarge) }
    }
}

private const val NO_SHOES = "-"

@Composable
private fun ShoePicker(shoes: List<Shoe>, selected: String?, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = shoes.firstOrNull { it.id == selected }
    Column {
        Text("Buty", style = MaterialTheme.typography.labelLarge)
        OutlinedButton(onClick = { open = true }) {
            Text(current?.let { "${it.brand} ${it.name}".trim() + if (it.wear >= Shoe.WARN_THRESHOLD) " ⚠" else "" } ?: "Bez butów")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            shoes.forEach { s ->
                DropdownMenuItem(
                    text = { Text("${s.brand} ${s.name}".trim() + " · %.0f km".format(s.currentKm)) },
                    onClick = {
                        onSelect(s.id)
                        open = false
                    },
                )
            }
            DropdownMenuItem(text = { Text("Bez butów") }, onClick = {
                onSelect(null)
                open = false
            })
        }
    }
}
