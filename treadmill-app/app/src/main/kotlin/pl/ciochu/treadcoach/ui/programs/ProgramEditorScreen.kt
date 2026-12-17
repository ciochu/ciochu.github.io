package pl.ciochu.treadcoach.ui.programs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.data.repository.LocalProgramRepository
import pl.ciochu.treadcoach.data.repository.LocalUser
import pl.ciochu.treadcoach.domain.model.program.StepKind
import pl.ciochu.treadcoach.domain.util.Pace
import javax.inject.Inject

@HiltViewModel
class ProgramEditorViewModel @Inject constructor(
    private val repo: LocalProgramRepository,
    savedState: SavedStateHandle,
) : ViewModel() {
    private val _draft = MutableStateFlow(ProgramDraft())
    val draft: StateFlow<ProgramDraft> = _draft.asStateFlow()

    private val _events = Channel<String?>(Channel.BUFFERED)
    /** null = saved, text = validation error. */
    val events = _events.receiveAsFlow()

    init {
        savedState.get<String>("programId")?.let { id ->
            viewModelScope.launch { repo.find(LocalUser.UID, id)?.let { _draft.value = DraftParser.fromProgram(it) } }
        }
    }

    fun setName(v: String) = _draft.update { it.copy(name = v) }
    fun setDescription(v: String) = _draft.update { it.copy(description = v) }

    fun addStep() = _draft.update { it.copy(blocks = it.blocks + BlockDraft.Single(StepDraft())) }
    fun addRepeat() = _draft.update {
        it.copy(blocks = it.blocks + BlockDraft.Repeat(3, listOf(StepDraft("Szybko", amount = "1:00", speed = "8.0"), StepDraft("Wolno", StepKind.RECOVERY, amount = "1:00", speed = "5.0"))))
    }
    fun removeBlock(i: Int) = _draft.update { it.copy(blocks = it.blocks.toMutableList().apply { removeAt(i) }) }
    fun moveBlock(i: Int, by: Int) = _draft.update {
        val j = i + by
        if (j !in it.blocks.indices) it else it.copy(blocks = it.blocks.toMutableList().apply { add(j, removeAt(i)) })
    }

    fun setTimes(i: Int, times: Int) = updateBlock(i) { (it as BlockDraft.Repeat).copy(times = times.coerceIn(1, 99)) }
    fun addInnerStep(i: Int) = updateBlock(i) { b -> (b as BlockDraft.Repeat).let { it.copy(steps = it.steps + StepDraft()) } }
    fun removeInnerStep(i: Int, j: Int) = updateBlock(i) { b ->
        (b as BlockDraft.Repeat).let { it.copy(steps = it.steps.toMutableList().apply { removeAt(j) }) }
    }

    /** [j] is the step inside a repeat block, null for a single step. */
    fun updateStep(i: Int, j: Int?, f: (StepDraft) -> StepDraft) = updateBlock(i) { b ->
        when (b) {
            is BlockDraft.Single -> b.copy(step = f(b.step))
            is BlockDraft.Repeat -> b.copy(steps = b.steps.mapIndexed { k, s -> if (k == j) f(s) else s })
        }
    }

    private fun updateBlock(i: Int, f: (BlockDraft) -> BlockDraft) =
        _draft.update { d -> d.copy(blocks = d.blocks.mapIndexed { k, b -> if (k == i) f(b) else b }) }

    fun estimate(): Int? = DraftParser.toProgram(_draft.value.copy(name = "x")).getOrNull()?.estimatedDurationSec()

    fun save() = viewModelScope.launch {
        val program = DraftParser.toProgram(_draft.value).getOrElse {
            _events.send(it.message)
            return@launch
        }
        repo.saveCustomProgram(LocalUser.UID, program)
            .onSuccess { _events.send(null) }
            .onFailure { _events.send("Nie udało się zapisać: ${it.message}") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgramEditorScreen(onBack: () -> Unit, vm: ProgramEditorViewModel = hiltViewModel()) {
    val draft by vm.draft.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        vm.events.collect { err -> if (err == null) onBack() else snackbar.showSnackbar(err) }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (draft.id.isEmpty()) "Nowy program" else "Edycja programu") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
                actions = { TextButton(onClick = { vm.save() }) { Text("Zapisz") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedTextField(draft.name, vm::setName, label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item {
                OutlinedTextField(draft.description, vm::setDescription, label = { Text("Opis (opcjonalnie)") }, modifier = Modifier.fillMaxWidth())
            }
            item {
                val est = vm.estimate()
                Text(
                    est?.let { "Szacowany czas: ${Pace.formatDuration(it)}" } ?: "Uzupełnij poprawnie wszystkie kroki",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            itemsIndexed(draft.blocks) { i, block ->
                BlockEditor(
                    block = block,
                    canUp = i > 0,
                    canDown = i < draft.blocks.lastIndex,
                    onUp = { vm.moveBlock(i, -1) },
                    onDown = { vm.moveBlock(i, 1) },
                    onRemove = { vm.removeBlock(i) },
                    onTimes = { vm.setTimes(i, it) },
                    onAddInner = { vm.addInnerStep(i) },
                    onRemoveInner = { j -> vm.removeInnerStep(i, j) },
                    onStep = { j, f -> vm.updateStep(i, j, f) },
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = vm::addStep, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Add, null)
                        Text(" Krok")
                    }
                    OutlinedButton(onClick = vm::addRepeat, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Repeat, null)
                        Text(" Powtórzenia")
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockEditor(
    block: BlockDraft,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
    onTimes: (Int) -> Unit,
    onAddInner: () -> Unit,
    onRemoveInner: (Int) -> Unit,
    onStep: (Int?, (StepDraft) -> StepDraft) -> Unit,
) {
    Card(
        colors = if (block is BlockDraft.Repeat) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (block is BlockDraft.Repeat) {
                    Text("Powtórz", style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { onTimes(block.times - 1) }) { Icon(Icons.Filled.Remove, "Mniej") }
                    Text("${block.times}×", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { onTimes(block.times + 1) }) { Icon(Icons.Filled.Add, "Więcej") }
                } else {
                    Text("Krok", style = MaterialTheme.typography.titleSmall)
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = onUp, enabled = canUp) { Icon(Icons.Filled.ArrowUpward, "W górę") }
                    IconButton(onClick = onDown, enabled = canDown) { Icon(Icons.Filled.ArrowDownward, "W dół") }
                    IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, "Usuń") }
                }
            }
            when (block) {
                is BlockDraft.Single -> StepEditor(block.step) { f -> onStep(null, f) }
                is BlockDraft.Repeat -> {
                    block.steps.forEachIndexed { j, s ->
                        Card {
                            Column(Modifier.padding(8.dp)) {
                                StepEditor(s) { f -> onStep(j, f) }
                                if (block.steps.size > 1) {
                                    TextButton(onClick = { onRemoveInner(j) }) { Text("Usuń krok") }
                                }
                            }
                        }
                    }
                    TextButton(onClick = onAddInner) { Text("+ krok w grupie") }
                }
            }
        }
    }
}

@Composable
private fun StepEditor(s: StepDraft, onChange: ((StepDraft) -> StepDraft) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                s.name, { v -> onChange { it.copy(name = v) } },
                label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.weight(1f),
            )
            KindPicker(s.kind) { k -> onChange { it.copy(kind = k) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !s.byDistance, onClick = { onChange { it.copy(byDistance = false, amount = "2:00") } }, label = { Text("Czas") })
            FilterChip(selected = s.byDistance, onClick = { onChange { it.copy(byDistance = true, amount = "400") } }, label = { Text("Dystans") })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                s.amount, { v -> onChange { it.copy(amount = v) } },
                label = { Text(if (s.byDistance) "metry" else "m:ss") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (s.byDistance) KeyboardType.Number else KeyboardType.Text),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                s.speed, { v -> onChange { it.copy(speed = v) } },
                label = { Text("km/h") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                s.incline, { v -> onChange { it.copy(incline = v) } },
                label = { Text("nachyl. %") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun KindPicker(kind: StepKind, onPick: (StepKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text(kind.label) }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        StepKind.entries.forEach { k ->
            DropdownMenuItem(text = { Text(k.label) }, onClick = {
                onPick(k)
                open = false
            })
        }
    }
}
