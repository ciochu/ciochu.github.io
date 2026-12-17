package pl.ciochu.treadcoach.ui.shoes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.data.remote.FirebaseGate
import pl.ciochu.treadcoach.data.remote.auth.AuthManager
import pl.ciochu.treadcoach.data.remote.auth.SignedInUser
import pl.ciochu.treadcoach.data.repository.FirestoreShoeRepository
import pl.ciochu.treadcoach.domain.model.ServiceStatus
import pl.ciochu.treadcoach.domain.model.Shoe
import pl.ciochu.treadcoach.ui.common.BackTopBar
import pl.ciochu.treadcoach.ui.common.CloudRequired
import pl.ciochu.treadcoach.ui.common.WearBar
import pl.ciochu.treadcoach.ui.common.color
import pl.ciochu.treadcoach.ui.common.km
import javax.inject.Inject
import javax.inject.Singleton

/** Signed-in user's shoes, shared by the shoe screen, the picker and Home alerts. */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ShoeSource @Inject constructor(auth: AuthManager, repo: FirestoreShoeRepository) {
    val shoes: Flow<List<Shoe>> = auth.user.flatMapLatest { u ->
        u?.let { repo.observeShoes(it.uid).catch { emit(emptyList()) } } ?: flowOf(emptyList())
    }
}

@HiltViewModel
class ShoesViewModel @Inject constructor(
    val gate: FirebaseGate,
    private val auth: AuthManager,
    private val repo: FirestoreShoeRepository,
    source: ShoeSource,
) : ViewModel() {
    val user: StateFlow<SignedInUser?> = auth.user
    val shoes: StateFlow<List<Shoe>> = source.shoes.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun uid() = auth.uid
    fun save(shoe: Shoe) = viewModelScope.launch { uid()?.let { repo.upsert(it, shoe) } }
    fun setDefault(s: Shoe) = viewModelScope.launch { uid()?.let { repo.setDefault(it, s.id) } }
    fun retire(s: Shoe) = viewModelScope.launch { uid()?.let { repo.retire(it, s.id) } }
    fun restore(s: Shoe) = viewModelScope.launch { uid()?.let { repo.restore(it, s.id) } }
}

@Composable
fun ShoesScreen(onBack: () -> Unit, onAccount: () -> Unit, vm: ShoesViewModel = hiltViewModel()) {
    val user by vm.user.collectAsStateWithLifecycle()
    val shoes by vm.shoes.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Shoe?>(null) }
    val signedIn = vm.gate.available && user != null

    Scaffold(
        topBar = { BackTopBar("Buty", onBack) },
        floatingActionButton = {
            if (signedIn) {
                ExtendedFloatingActionButton(
                    onClick = { editing = Shoe("", "", "", 0.0, 0.0, Shoe.DEFAULT_MAX_KM) },
                    icon = { Icon(Icons.Filled.Add, null) },
                    text = { Text("Dodaj parę") },
                )
            }
        },
    ) { padding ->
        if (!signedIn) {
            CloudRequired(vm.gate.available, onAccount, Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (shoes.isEmpty()) item { Text("Dodaj buty, aby liczyć ich przebieg. Przed treningiem wybierzesz parę.") }
            items(shoes.filter { it.isActive }, key = { it.id }) { s ->
                ShoeCard(s, onEdit = { editing = s }, onDefault = { vm.setDefault(s) }, onRetire = { vm.retire(s) })
            }
            val retired = shoes.filterNot { it.isActive }
            if (retired.isNotEmpty()) {
                item { Text("Wycofane", style = MaterialTheme.typography.titleSmall) }
                items(retired, key = { it.id }) { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${s.name} · ${km(s.currentKm)}", Modifier.weight(1f))
                        TextButton(onClick = { vm.restore(s) }) { Text("Przywróć") }
                    }
                }
            }
        }
    }
    editing?.let { s -> ShoeDialog(s, onDismiss = { editing = null }, onSave = { vm.save(it); editing = null }) }
}

@Composable
private fun ShoeCard(s: Shoe, onEdit: () -> Unit, onDefault: () -> Unit, onRetire: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(listOf(s.brand, s.name).filter { it.isNotBlank() }.joinToString(" "), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (s.isDefault) Icon(Icons.Filled.Star, "Domyślne", tint = MaterialTheme.colorScheme.primary)
            }
            WearBar(s.wear, s.wearStatus)
            Text("${km(s.currentKm)} z ${km(s.maxKm)} · w aplikacji ${km(s.kmInApp)}")
            when (s.wearStatus) {
                ServiceStatus.OVERDUE -> Text("Czas na nowe buty: amortyzacja jest już słaba.", color = s.wearStatus.color())
                ServiceStatus.DUE_SOON -> Text("Zbliża się limit przebiegu (zostało ${km(s.maxKm - s.currentKm)}).", color = s.wearStatus.color())
                ServiceStatus.OK -> Unit
            }
            Row {
                TextButton(onClick = onEdit) { Text("Edytuj") }
                if (!s.isDefault) TextButton(onClick = onDefault) { Text("Ustaw domyślne") }
                TextButton(onClick = onRetire) { Text("Wycofaj") }
            }
        }
    }
}

@Composable
private fun ShoeDialog(s: Shoe, onDismiss: () -> Unit, onSave: (Shoe) -> Unit) {
    val isNew = s.id.isBlank()
    var brand by remember { mutableStateOf(s.brand) }
    var name by remember { mutableStateOf(s.name) }
    var initial by remember { mutableStateOf(if (isNew) "0" else "%.0f".format(s.initialKm)) }
    var current by remember { mutableStateOf("%.1f".format(s.currentKm)) }
    var max by remember { mutableStateOf("%.0f".format(s.maxKm)) }
    fun num(t: String) = t.replace(',', '.').toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Nowe buty" else "Edycja butów") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(brand, { brand = it }, label = { Text("Marka") }, singleLine = true)
                OutlinedTextField(name, { name = it }, label = { Text("Model / nazwa") }, singleLine = true)
                val decimal = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                if (isNew) {
                    OutlinedTextField(initial, { initial = it }, label = { Text("Przebieg na start (km)") }, singleLine = true, keyboardOptions = decimal)
                } else {
                    OutlinedTextField(current, { current = it }, label = { Text("Aktualny przebieg (km)") }, singleLine = true, keyboardOptions = decimal)
                }
                OutlinedTextField(max, { max = it }, label = { Text("Limit (km)") }, singleLine = true, keyboardOptions = decimal)
                Text("Buty do biegania zwykle wytrzymują 500–800 km.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val i = num(initial) ?: 0.0
                val c = num(current) ?: s.currentKm
                val m = num(max)?.takeIf { it > 0 } ?: Shoe.DEFAULT_MAX_KM
                if (name.isNotBlank() || brand.isNotBlank()) {
                    onSave(if (isNew) s.copy(brand = brand.trim(), name = name.trim(), initialKm = i, currentKm = i, maxKm = m) else s.copy(brand = brand.trim(), name = name.trim(), currentKm = c, maxKm = m))
                }
            }) { Text("Zapisz") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } },
    )
}
