package pl.ciochu.treadcoach.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.settings.UserPreferences
import pl.ciochu.treadcoach.settings.WorkoutPrefs
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(private val store: UserPreferences) : ViewModel() {
    val prefs: StateFlow<WorkoutPrefs?> = store.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setVoice(v: Boolean) = viewModelScope.launch { store.setVoiceEnabled(v) }
    fun setStep(v: Double) = viewModelScope.launch { store.setSpeedStep(v) }
    fun setMaxHr(v: Int?) = viewModelScope.launch { store.setMaxHr(v) }
    fun setPresets(v: List<Double>) = viewModelScope.launch { store.setPresets(v) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ustawienia treningu") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
            )
        },
    ) { padding ->
        val p = prefs ?: return@Scaffold
        Column(
            Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Komunikaty głosowe", style = MaterialTheme.typography.titleMedium)
                    Text("Ostrzeżenie 5 s przed zmianą prędkości", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = p.voiceEnabled, onCheckedChange = vm::setVoice)
            }

            Column {
                Text("Krok przycisków +/−", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.1, 0.5).forEach { step ->
                        FilterChip(selected = p.speedStepKmh == step, onClick = { vm.setStep(step) }, label = { Text("%.1f km/h".format(step)) })
                    }
                }
            }

            var maxHr by remember { mutableStateOf(p.maxHr?.toString().orEmpty()) }
            OutlinedTextField(
                value = maxHr,
                onValueChange = { v ->
                    maxHr = v.filter(Char::isDigit).take(3)
                    vm.setMaxHr(maxHr.toIntOrNull()?.takeIf { it in 100..230 })
                },
                label = { Text("Tętno maksymalne (bpm)") },
                supportingText = { Text("Potrzebne do programu „Strefa tętna 2” i stref na ekranie") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )

            var presets by remember { mutableStateOf(p.presetsKmh.joinToString(" ") { fmt(it) }) }
            LaunchedEffect(presets) {
                val parsed = presets.split(' ', ',', ';').mapNotNull { it.replace(',', '.').toDoubleOrNull() }
                    .filter { it in 0.5..25.0 }.take(6)
                if (parsed.isNotEmpty()) vm.setPresets(parsed)
            }
            OutlinedTextField(
                value = presets,
                onValueChange = { presets = it },
                label = { Text("Szybkie prędkości (km/h)") },
                supportingText = { Text("Oddzielone spacją, maks. 6, np. 3 5 6 8 10") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun fmt(v: Double) = if (v % 1.0 == 0.0) "%.0f".format(v) else "%.1f".format(v)
