package pl.ciochu.treadcoach.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import pl.ciochu.treadcoach.domain.model.program.SpeedProfile
import pl.ciochu.treadcoach.domain.model.program.StepGoal
import pl.ciochu.treadcoach.ui.common.ChartColors
import pl.ciochu.treadcoach.ui.common.SpeedProfileChart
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

    /** +/- either shift the remaining plan or change only the current step. */
    fun plus(wholePlan: Boolean) = change(prefs.value.speedStepKmh, wholePlan)
    fun minus(wholePlan: Boolean) = change(-prefs.value.speedStepKmh, wholePlan)
    private fun change(delta: Double, wholePlan: Boolean) =
        if (wholePlan) session.adjustPlanBy(delta) else session.changeSpeedBy(delta)
    fun resetPlan() = session.resetPlan()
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
                    onMinus = vm::minus, onPlus = vm::plus, onPreset = vm::preset, onResetPlan = vm::resetPlan,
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
    onMinus: (Boolean) -> Unit,
    onPlus: (Boolean) -> Unit,
    onPreset: (Double) -> Unit,
    onResetPlan: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onSkip: () -> Unit,
    onStop: () -> Unit,
) {
    val controlsEnabled = s.phase == WorkoutPhase.RUNNING
    // Plan mode only makes sense on fixed-speed steps of a real program.
    val planStep = s.plannedSpeedKmh != null
    var wholePlan by rememberSaveable { mutableStateOf(true) }
    val adjustPlan = planStep && wholePlan
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PhaseBanner(s)

        // Console-style profile: plan bars, actual speed line, cursor.
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0B0E11))) {
            Column(Modifier.padding(12.dp)) {
                SpeedProfileChart(
                    s.profile,
                    Modifier.fillMaxWidth().height(150.dp),
                    positionSec = s.planPositionSec,
                    trace = s.trace,
                    showAxis = true,
                )
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot(ChartColors.medium)
                    Text(" plan", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(12.dp))
                    LegendDot(ChartColors.trace)
                    Text(" rzeczywista", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    val total = SpeedProfile.totalSec(s.profile)
                    if (s.profile.size > 1 || s.step?.goal !is StepGoal.Open) {
                        Text(
                            Pace.formatDuration(s.planPositionSec.toInt()) + " / " + Pace.formatDuration(total),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        // Speed: actual vs planned, and the controls that change them.
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("AKTUALNA km/h", style = MaterialTheme.typography.labelLarge)
                        Text("%.1f".format(s.speedKmh), fontSize = 64.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                    val planned = s.targetSpeedKmh ?: s.plannedSpeedKmh
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (s.manualOverride) "CEL (ręcznie)" else "PLAN km/h", style = MaterialTheme.typography.labelLarge)
                        Text(
                            planned?.let { "%.1f".format(it) } ?: "--",
                            fontSize = 44.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = if (s.manualOverride) StatusColors.warning else MaterialTheme.colorScheme.primary,
                        )
                        if (s.planOffsetKmh != 0.0) {
                            Text(
                                "plan %+.1f km/h".format(s.planOffsetKmh),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }

                if (planStep) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        SegmentedButton(
                            selected = wholePlan,
                            onClick = { wholePlan = true },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                        ) { Text("Cały plan") }
                        SegmentedButton(
                            selected = !wholePlan,
                            onClick = { wholePlan = false },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                        ) { Text("Ten odcinek") }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(
                        onClick = { onMinus(adjustPlan) },
                        enabled = controlsEnabled,
                        modifier = Modifier.weight(1f).height(64.dp),
                    ) {
                        Icon(Icons.Filled.Remove, "Wolniej")
                        Text(" %.1f".format(prefs.speedStepKmh), fontSize = 20.sp)
                    }
                    FilledTonalButton(
                        onClick = { onPlus(adjustPlan) },
                        enabled = controlsEnabled,
                        modifier = Modifier.weight(1f).height(64.dp),
                    ) {
                        Icon(Icons.Filled.Add, "Szybciej")
                        Text(" %.1f".format(prefs.speedStepKmh), fontSize = 20.sp)
                    }
                }
                Text(
                    when {
                        adjustPlan -> "Zmienia ten i wszystkie kolejne odcinki planu"
                        planStep -> "Zmienia tylko bieżący odcinek"
                        else -> "Zmienia prędkość bieżni"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (s.planOffsetKmh != 0.0 || s.manualOverride) {
                    TextButton(onClick = onResetPlan, enabled = controlsEnabled && planStep) {
                        Icon(Icons.Filled.Refresh, null)
                        Text(" Wróć do planu")
                    }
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
private fun LegendDot(color: Color) {
    Box(Modifier.size(8.dp).background(color, CircleShape))
}

@Composable
private fun PhaseBanner(s: WorkoutState) {
    val text = when (s.phase) {
        WorkoutPhase.STARTING -> "Start… bieżnia rusza"
        WorkoutPhase.PAUSED -> s.message ?: "Pauza"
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
        s.message?.let { Text(it, color = if (s.phase == WorkoutPhase.FAILED) StatusColors.critical else StatusColors.warning) }
        if (s.trace.size >= 2) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF0B0E11))) {
                SpeedProfileChart(s.profile, Modifier.fillMaxWidth().height(120.dp).padding(12.dp), trace = s.trace, showAxis = true)
            }
        }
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
        if (s.distanceKm >= 0.1) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(
                    "Garmin: przy zapisie biegu na bieżni wybierz „Kalibruj i zapisz” i wpisz %.2f km – zegarek poprawi dystans i nauczy się Twojego kroku.".format(s.distanceKm),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text("Gotowe") }
    }
}
