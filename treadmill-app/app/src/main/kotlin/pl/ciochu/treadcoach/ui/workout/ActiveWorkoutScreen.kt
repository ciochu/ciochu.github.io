package pl.ciochu.treadcoach.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import pl.ciochu.treadcoach.domain.engine.WorkoutPhase
import pl.ciochu.treadcoach.domain.engine.WorkoutState
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.settings.UserPreferences
import pl.ciochu.treadcoach.settings.WorkoutPrefs
import pl.ciochu.treadcoach.ui.programs.describe
import pl.ciochu.treadcoach.ui.programs.label
import pl.ciochu.treadcoach.ui.theme.StatusColors
import pl.ciochu.treadcoach.workout.WorkoutSessionController
import javax.inject.Inject

@HiltViewModel
class ActiveWorkoutViewModel @Inject constructor(
    private val session: WorkoutSessionController,
    prefs: UserPreferences,
) : ViewModel() {
    val state: StateFlow<WorkoutState?> = session.state
    val prefs: StateFlow<WorkoutPrefs> = prefs.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, WorkoutPrefs())

    fun plus() = session.changeSpeedBy(prefs.value.speedStepKmh)
    fun minus() = session.changeSpeedBy(-prefs.value.speedStepKmh)
    fun preset(kmh: Double) = session.setSpeed(kmh)
    fun pause() = session.pause()
    fun resume() = session.resume()
    fun skip() = session.skipStep()
    fun stop() = session.stop()
    fun dismiss() = session.dismiss()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveWorkoutScreen(onBack: () -> Unit, vm: ActiveWorkoutViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    var confirmStop by remember { mutableStateOf(false) }
    KeepScreenOn()

    val s = state
    val ended = s == null || s.phase == WorkoutPhase.FINISHED || s.phase == WorkoutPhase.FAILED
    val close = {
        if (ended) vm.dismiss()
        onBack()
    }
    BackHandler(onBack = close)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s?.programName ?: "Trening") },
                navigationIcon = { IconButton(onClick = close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                s == null -> Text("Brak aktywnego treningu", Modifier.align(Alignment.Center))
                ended -> Summary(s, onClose = close)
                else -> Dashboard(
                    s, prefs,
                    onMinus = vm::minus, onPlus = vm::plus, onPreset = vm::preset,
                    onPause = vm::pause, onResume = vm::resume, onSkip = vm::skip,
                    onStop = { confirmStop = true },
                )
            }
        }
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Zakończyć trening?") },
            text = { Text("Bieżnia łagodnie zwolni i zatrzyma się.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = false
                    vm.stop()
                }) { Text("Zakończ") }
            },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("Kontynuuj") } },
        )
    }
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun Dashboard(
    s: WorkoutState,
    prefs: WorkoutPrefs,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    onPreset: (Double) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSkip: () -> Unit,
    onStop: () -> Unit,
) {
    val controlsEnabled = s.phase == WorkoutPhase.RUNNING
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PhaseBanner(s)

        // Speed: the biggest number on screen.
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("PRĘDKOŚĆ km/h", style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = onMinus, enabled = controlsEnabled, modifier = Modifier.padding(8.dp)) {
                        Icon(Icons.Filled.Remove, "Wolniej")
                    }
                    Text(
                        "%.1f".format(s.speedKmh),
                        fontSize = 72.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                    )
                    FilledTonalIconButton(onClick = onPlus, enabled = controlsEnabled, modifier = Modifier.padding(8.dp)) {
                        Icon(Icons.Filled.Add, "Szybciej")
                    }
                }
                s.targetSpeedKmh?.let {
                    Text(
                        "cel %.1f km/h".format(it) + if (s.manualOverride) " · ręcznie" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (s.manualOverride) StatusColors.warning else MaterialTheme.colorScheme.primary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                    prefs.presetsKmh.forEach { p ->
                        OutlinedButton(
                            onClick = { onPreset(p) },
                            enabled = controlsEnabled,
                            contentPadding = ButtonDefaults.TextButtonContentPadding,
                            modifier = Modifier.weight(1f),
                        ) { Text(if (p % 1.0 == 0.0) "%.0f".format(p) else "%.1f".format(p)) }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("CZAS", Pace.formatDuration(s.elapsedSec))
            Tile("DYSTANS km", "%.2f".format(s.distanceKm))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("TEMPO /km", Pace.formatFromSpeed(s.speedKmh))
            Tile(
                "TĘTNO" + (s.hrZone?.let { " · S$it" } ?: ""),
                s.heartRate?.toString() ?: "--",
            )
        }

        StepCard(s)

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (s.phase == WorkoutPhase.PAUSED) {
                Button(onClick = onResume, modifier = Modifier.weight(1f).height(56.dp)) {
                    Icon(Icons.Filled.PlayArrow, null)
                    Text(" Wznów")
                }
            } else {
                FilledTonalButton(onClick = onPause, enabled = controlsEnabled, modifier = Modifier.weight(1f).height(56.dp)) {
                    Icon(Icons.Filled.Pause, null)
                    Text(" Pauza")
                }
            }
            if (s.stepCount > 1) {
                FilledTonalButton(onClick = onSkip, enabled = controlsEnabled, modifier = Modifier.weight(1f).height(56.dp)) {
                    Icon(Icons.Filled.SkipNext, null)
                    Text(" Dalej")
                }
            }
        }
        Button(
            onClick = onStop,
            enabled = s.phase != WorkoutPhase.STOPPING,
            colors = ButtonDefaults.buttonColors(containerColor = StatusColors.critical),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Icon(Icons.Filled.Stop, null)
            Text(" Zakończ trening")
        }
    }
}

@Composable
private fun PhaseBanner(s: WorkoutState) {
    val text = when (s.phase) {
        WorkoutPhase.STARTING -> "Start… bieżnia rusza"
        WorkoutPhase.PAUSED -> "Pauza"
        WorkoutPhase.STOPPING -> "Zwalnianie i zatrzymanie…"
        else -> s.message
    } ?: return
    Text(text, style = MaterialTheme.typography.titleMedium, color = StatusColors.warning, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}

@Composable
private fun RowScope.Tile(label: String, value: String) {
    Card(Modifier.weight(1f)) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value, fontSize = 36.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun StepCard(s: WorkoutState) {
    val step = s.step ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(
                    "${step.name} (${step.kind.label})",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (s.stepCount > 1) Text("${s.stepIndex + 1}/${s.stepCount}", style = MaterialTheme.typography.labelLarge)
            }
            val remaining = s.stepRemainingSec?.let { "zostało " + Pace.formatDuration(it) }
                ?: s.stepRemainingMeters?.let { "zostało $it m" }
            if (remaining != null) Text(remaining, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            s.stepProgress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            step.cue?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            s.nextStep?.let {
                Spacer(Modifier.height(4.dp))
                Text("Następnie: ${it.name} · ${it.goal.describe()} @ ${it.target.describe()}", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Summary(s: WorkoutState, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val title = when {
            s.phase == WorkoutPhase.FAILED -> "Trening przerwany"
            s.completed -> "Program ukończony!"
            else -> "Trening zakończony"
        }
        Text(title, style = MaterialTheme.typography.headlineMedium)
        s.message?.takeIf { s.phase == WorkoutPhase.FAILED }?.let { Text(it, color = StatusColors.critical) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("CZAS", Pace.formatDuration(s.elapsedSec))
            Tile("DYSTANS km", "%.2f".format(s.distanceKm))
        }
        val avg = if (s.elapsedSec > 0) s.distanceKm / (s.elapsedSec / 3600.0) else 0.0
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("ŚR. km/h", "%.1f".format(avg))
            Tile("ŚR. TEMPO", Pace.formatFromSpeed(avg))
        }
        Text("Trening zapisany w historii.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Gotowe") }
    }
}
