package pl.ciochu.treadcoach.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import pl.ciochu.treadcoach.domain.model.ServiceStatus
import pl.ciochu.treadcoach.ui.theme.StatusColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
        actions = { actions() },
    )
}

/** Shown by cloud features when Firebase is missing or the user is signed out. */
@Composable
fun CloudRequired(firebaseAvailable: Boolean, onAccount: () -> Unit, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!firebaseAvailable) {
                Text("Firebase nie jest skonfigurowany", style = MaterialTheme.typography.titleMedium)
                Text("Ta wersja aplikacji nie ma pliku google-services.json. Instrukcja jest w README (sekcja Firebase).")
            } else {
                Text("Zaloguj się", style = MaterialTheme.typography.titleMedium)
                Text("Bieżnia współdzielona, serwis i buty są zapisywane w chmurze, aby widzieli je wszyscy domownicy.")
                Button(onClick = onAccount) { Text("Przejdź do konta") }
            }
        }
    }
}

fun ServiceStatus.color(): Color = when (this) {
    ServiceStatus.OK -> StatusColors.ok
    ServiceStatus.DUE_SOON -> StatusColors.warning
    ServiceStatus.OVERDUE -> StatusColors.critical
}

@Composable
fun WearBar(progress: Double, status: ServiceStatus, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { progress.toFloat().coerceIn(0f, 1f) },
        color = status.color(),
        modifier = modifier.fillMaxWidth(),
    )
}

fun km(v: Double): String = if (v >= 100) "%.0f km".format(v) else "%.1f km".format(v)
