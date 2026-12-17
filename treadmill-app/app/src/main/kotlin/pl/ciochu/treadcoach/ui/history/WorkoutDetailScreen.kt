package pl.ciochu.treadcoach.ui.history

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.ciochu.treadcoach.data.local.dao.WorkoutDao
import pl.ciochu.treadcoach.data.local.mapper.toDomain
import pl.ciochu.treadcoach.data.sync.SyncManager
import pl.ciochu.treadcoach.domain.export.FitWriter
import pl.ciochu.treadcoach.domain.export.TcxWriter
import pl.ciochu.treadcoach.domain.model.Workout
import pl.ciochu.treadcoach.domain.util.Pace
import pl.ciochu.treadcoach.health.HealthConnectExporter
import pl.ciochu.treadcoach.ui.common.BackTopBar
import pl.ciochu.treadcoach.ui.theme.StatusColors
import java.io.File
import java.text.DateFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class WorkoutDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val dao: WorkoutDao,
    private val sync: SyncManager,
    private val health: HealthConnectExporter,
) : ViewModel() {
    private val id: String = savedState["workoutId"] ?: ""
    private val _workout = MutableStateFlow<Workout?>(null)
    val workout: StateFlow<Workout?> = _workout.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        viewModelScope.launch { _workout.value = dao.getWithTelemetry(id)?.toDomain() }
    }

    /** Writes the export to the cache and returns a share intent. */
    fun export(context: Context, fit: Boolean, onReady: (Intent) -> Unit) = viewModelScope.launch {
        val w = _workout.value ?: return@launch
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm").withZone(ZoneId.systemDefault()).format(w.startedAt)
            File(dir, "TreadCoach_$stamp.${if (fit) "fit" else "tcx"}").apply {
                if (fit) writeBytes(FitWriter.write(w)) else writeText(TcxWriter.write(w))
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(if (fit) "application/vnd.ant.fit" else "application/vnd.garmin.tcx+xml")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, w.programName)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        onReady(Intent.createChooser(send, "Eksportuj trening"))
    }

    fun exportToHealthConnect() = viewModelScope.launch {
        _message.value = health.export(id) ?: "Wysłano do Health Connect"
    }

    fun delete(onDone: () -> Unit) = viewModelScope.launch {
        dao.delete(id)
        sync.deleteRemoteWorkout(id)
        onDone()
    }
}

@Composable
fun WorkoutDetailScreen(onBack: () -> Unit, vm: WorkoutDetailViewModel = hiltViewModel()) {
    val w by vm.workout.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BackTopBar(w?.programName ?: "Trening", onBack) {
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Usuń") }
            }
        },
    ) { padding ->
        val workout = w ?: return@Scaffold
        Column(
            Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT).format(Date.from(workout.startedAt)))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Stat("Dystans", "%.2f km".format(workout.distanceKm), Modifier.weight(1f))
                        Stat("Czas", Pace.formatDuration(workout.durationSec), Modifier.weight(1f))
                        Stat("Tempo", Pace.formatFromSpeed(workout.avgSpeedKmh), Modifier.weight(1f))
                    }
                    Row {
                        Stat("Śr. km/h", "%.1f".format(workout.avgSpeedKmh), Modifier.weight(1f))
                        Stat("Maks. km/h", "%.1f".format(workout.maxSpeedKmh), Modifier.weight(1f))
                        Stat("Tętno", workout.avgHr?.let { "$it/${workout.maxHr}" } ?: "--", Modifier.weight(1f))
                    }
                    workout.caloriesKcal?.let { Stat("Energia", "$it kcal") }
                }
            }
            if (workout.telemetry.size >= 2) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("— prędkość", color = SPEED_COLOR, style = MaterialTheme.typography.labelMedium)
                            if (workout.telemetry.any { (it.heartRate ?: 0) > 0 }) Text("— tętno", color = HR_COLOR, style = MaterialTheme.typography.labelMedium)
                        }
                        WorkoutChart(workout, Modifier.fillMaxWidth().height(200.dp))
                        Row {
                            Text("0:00", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                            Text(Pace.formatDuration(workout.durationSec), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.export(context, fit = false) { context.startActivity(it) } }, Modifier.weight(1f)) { Text("Eksport TCX") }
                Button(onClick = { vm.export(context, fit = true) { context.startActivity(it) } }, Modifier.weight(1f)) { Text("Eksport FIT") }
            }
            OutlinedButton(onClick = vm::exportToHealthConnect, modifier = Modifier.fillMaxWidth()) { Text("Wyślij do Health Connect") }
            message?.let { Text(it, color = StatusColors.warning) }
            Text(
                "FIT importuje się do Garmin Connect i Stravy jako bieg na bieżni; TCX także do innych serwisów.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Usunąć trening?") },
            text = { Text("Zostanie usunięty z telefonu i z konta. Przebieg butów i bieżni się nie zmieni.") },
            confirmButton = { TextButton(onClick = { vm.delete(onBack) }) { Text("Usuń") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Anuluj") } },
        )
    }
}

private val SPEED_COLOR = Color(0xFF4FC3F7)
private val HR_COLOR = Color(0xFFEF5350)

/** Speed (left scale) and heart rate (own scale) over elapsed time. */
@Composable
private fun WorkoutChart(w: Workout, modifier: Modifier) {
    val samples = w.telemetry.sortedBy { it.elapsedSec }
    val maxT = samples.last().elapsedSec.coerceAtLeast(1).toFloat()
    val maxV = (samples.maxOf { it.speedKmh }.coerceAtLeast(1.0) * 1.1).toFloat()
    val hr = samples.mapNotNull { s -> s.heartRate?.takeIf { it > 0 }?.let { s.elapsedSec to it } }
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        for (i in 0..4) {
            val y = size.height * i / 4f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        fun x(t: Int) = t / maxT * size.width
        val speed = Path()
        samples.forEachIndexed { i, s ->
            val p = Offset(x(s.elapsedSec), size.height - (s.speedKmh.toFloat() / maxV) * size.height)
            if (i == 0) speed.moveTo(p.x, p.y) else speed.lineTo(p.x, p.y)
        }
        drawPath(speed, SPEED_COLOR, style = Stroke(width = 3.dp.toPx()))
        if (hr.size >= 2) {
            val lo = (hr.minOf { it.second } - 10).toFloat()
            val hi = (hr.maxOf { it.second } + 10).toFloat()
            val path = Path()
            hr.forEachIndexed { i, (t, b) ->
                val p = Offset(x(t), size.height - (b - lo) / (hi - lo) * size.height)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, HR_COLOR, style = Stroke(width = 2.dp.toPx()))
        }
    }
}
