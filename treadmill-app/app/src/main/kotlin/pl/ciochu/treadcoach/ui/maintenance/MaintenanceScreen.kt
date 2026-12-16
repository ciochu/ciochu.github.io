package pl.ciochu.treadcoach.ui.maintenance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.ble.treadmill.TreadmillManager
import pl.ciochu.treadcoach.data.local.dao.KnownDeviceDao
import pl.ciochu.treadcoach.data.local.entity.DeviceKind
import pl.ciochu.treadcoach.data.remote.FirebaseGate
import pl.ciochu.treadcoach.data.remote.auth.AuthManager
import pl.ciochu.treadcoach.data.remote.auth.SignedInUser
import pl.ciochu.treadcoach.data.repository.FirestoreTreadmillRepository
import pl.ciochu.treadcoach.domain.model.MaintenanceEvent
import pl.ciochu.treadcoach.domain.model.MaintenanceType
import pl.ciochu.treadcoach.domain.model.ServiceCounter
import pl.ciochu.treadcoach.domain.model.SpeedRange
import pl.ciochu.treadcoach.domain.model.Treadmill
import pl.ciochu.treadcoach.domain.model.live.TreadmillConnection
import pl.ciochu.treadcoach.ui.common.BackTopBar
import pl.ciochu.treadcoach.ui.common.CloudRequired
import pl.ciochu.treadcoach.ui.common.WearBar
import pl.ciochu.treadcoach.ui.common.color
import pl.ciochu.treadcoach.ui.common.km
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

/** What to offer for the treadmill connected right now. */
sealed interface NearbyAction {
    data object None : NearbyAction
    data class Register(val address: String, val suggestedName: String) : NearbyAction
    data class Join(val address: String) : NearbyAction
    data class Linked(val treadmillId: String) : NearbyAction
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MaintenanceViewModel @Inject constructor(
    val gate: FirebaseGate,
    auth: AuthManager,
    private val repo: FirestoreTreadmillRepository,
    private val treadmill: TreadmillManager,
    private val knownDevices: KnownDeviceDao,
) : ViewModel() {
    val user: StateFlow<SignedInUser?> = auth.user

    val treadmills: StateFlow<List<Treadmill>> = auth.user
        .flatMapLatest { u -> u?.let { repo.observeMyTreadmills(it.uid).catch { e -> message(e.message); emit(emptyList()) } } ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _nearby = MutableStateFlow<NearbyAction>(NearbyAction.None)
    val nearby: StateFlow<NearbyAction> = _nearby.asStateFlow()

    private val _invite = MutableStateFlow<Pair<String, String>?>(null) // treadmill name to code
    val invite: StateFlow<Pair<String, String>?> = _invite.asStateFlow()

    private val _events = Channel<String>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    init {
        // Keep paired devices linked to the shared treadmills they belong to, and
        // work out what to offer for the treadmill connected now.
        viewModelScope.launch {
            combine(treadmills, knownDevices.observe(DeviceKind.TREADMILL), treadmill.connection, user) { list, known, conn, u ->
                for (t in list) {
                    val k = known.firstOrNull { it.address.equals(t.bleDeviceId, ignoreCase = true) }
                    if (k != null && k.treadmillId != t.id) knownDevices.linkTreadmill(k.address, t.id)
                }
                if (u == null || conn !is TreadmillConnection.Connected) return@combine NearbyAction.None
                list.firstOrNull { it.bleDeviceId.equals(conn.address, ignoreCase = true) }?.let { return@combine NearbyAction.Linked(it.id) }
                val registered = runCatching { repo.findByBleId(conn.address) }.getOrNull()
                if (registered != null) NearbyAction.Join(conn.address) else NearbyAction.Register(conn.address, conn.name ?: "Bieżnia")
            }.collect { _nearby.value = it }
        }
    }

    private fun message(m: String?) {
        if (m != null) _events.trySend(m)
    }

    fun log(id: String): Flow<List<MaintenanceEvent>> =
        if (gate.available) repo.observeMaintenanceLog(id).catch { emit(emptyList()) } else emptyFlow()

    fun register(name: String) = viewModelScope.launch {
        val conn = treadmill.connection.value as? TreadmillConnection.Connected ?: return@launch
        val caps = treadmill.capabilities.value
        val t = Treadmill(
            id = "",
            name = name.ifBlank { conn.name ?: "Bieżnia" },
            bleDeviceId = conn.address,
            protocol = conn.protocol,
            ownerUid = "",
            authorizedUserUids = emptyList(),
            totalDistanceKm = 0.0,
            lubrication = ServiceCounter(0.0, Treadmill.DEFAULT_LUBRICATION_INTERVAL_KM),
            beltChange = ServiceCounter(0.0, Treadmill.DEFAULT_BELT_CHANGE_INTERVAL_KM),
            speedLimits = caps?.speedRange ?: SpeedRange.DEFAULT,
        )
        repo.register(t).onSuccess { message("Bieżnia zarejestrowana") }.onFailure { message(it.message) }
    }

    fun joinNearby() = viewModelScope.launch {
        val conn = treadmill.connection.value as? TreadmillConnection.Connected ?: return@launch
        repo.joinWithBleId(conn.address).onSuccess { message("Dołączono do: ${it.name}") }.onFailure { message(it.message) }
    }

    fun joinWithCode(code: String) = viewModelScope.launch {
        repo.joinWithInviteCode(code).onSuccess { message("Dołączono do: ${it.name}") }.onFailure { message(it.message) }
    }

    fun createInvite(t: Treadmill) = viewModelScope.launch {
        repo.createInviteCode(t.id).onSuccess { _invite.value = t.name to it }.onFailure { message(it.message) }
    }

    fun dismissInvite() {
        _invite.value = null
    }

    fun confirm(t: Treadmill, type: MaintenanceType, note: String) = viewModelScope.launch {
        repo.confirmMaintenance(t.id, type, note)
            .onSuccess { message(if (type == MaintenanceType.LUBRICATION) "Smarowanie zapisane" else "Wymiana pasa zapisana") }
            .onFailure { message("Nie zapisano (potrzebny internet): ${it.message}") }
    }

    fun saveSettings(t: Treadmill, name: String, lub: Double, belt: Double) = viewModelScope.launch {
        repo.updateSettings(t.id, name, lub, belt).onFailure { message(it.message) }
    }

    fun leave(t: Treadmill) = viewModelScope.launch {
        repo.leave(t.id).onSuccess { message("Opuszczono: ${t.name}") }.onFailure { message(it.message) }
    }
}

@Composable
fun MaintenanceScreen(onBack: () -> Unit, onAccount: () -> Unit, vm: MaintenanceViewModel = hiltViewModel()) {
    val user by vm.user.collectAsStateWithLifecycle()
    val list by vm.treadmills.collectAsStateWithLifecycle()
    val nearby by vm.nearby.collectAsStateWithLifecycle()
    val invite by vm.invite.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it) } }

    Scaffold(topBar = { BackTopBar("Serwis bieżni", onBack) }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        val u = user
        if (!vm.gate.available || u == null) {
            CloudRequired(vm.gate.available, onAccount, Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { NearbyCard(nearby, onRegister = vm::register, onJoin = vm::joinNearby) }
            items(list, key = { it.id }) { t ->
                TreadmillCard(
                    t = t,
                    myUid = u.uid,
                    isNearby = (nearby as? NearbyAction.Linked)?.treadmillId == t.id,
                    log = vm.log(t.id),
                    onConfirm = { type, note -> vm.confirm(t, type, note) },
                    onInvite = { vm.createInvite(t) },
                    onSave = { name, lub, belt -> vm.saveSettings(t, name, lub, belt) },
                    onLeave = { vm.leave(t) },
                )
            }
            item { JoinWithCode(vm::joinWithCode) }
        }
    }

    invite?.let { (name, code) ->
        AlertDialog(
            onDismissRequest = vm::dismissInvite,
            title = { Text("Kod do bieżni „$name”") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(code, style = MaterialTheme.typography.displayMedium)
                    Text("Ważny 48 godzin. Domownik wpisuje go w Serwis bieżni → Dołącz kodem.")
                }
            },
            confirmButton = { TextButton(onClick = vm::dismissInvite) { Text("OK") } },
        )
    }
}

@Composable
private fun NearbyCard(nearby: NearbyAction, onRegister: (String) -> Unit, onJoin: () -> Unit) {
    when (nearby) {
        NearbyAction.None, is NearbyAction.Linked -> Unit
        is NearbyAction.Register -> Card(Modifier.fillMaxWidth()) {
            var name by remember(nearby) { mutableStateOf(nearby.suggestedName) }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Połączona bieżnia nie jest jeszcze zarejestrowana", style = MaterialTheme.typography.titleMedium)
                Text("Zarejestruj ją, by liczyć wspólny przebieg i serwis. Zostaniesz właścicielem.")
                OutlinedTextField(name, { name = it }, label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = { onRegister(name) }) { Text("Zarejestruj bieżnię") }
            }
        }
        is NearbyAction.Join -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ta bieżnia jest już zarejestrowana", style = MaterialTheme.typography.titleMedium)
                Text("Jesteś obok niej (połączenie Bluetooth), więc możesz dołączyć bez kodu.")
                Button(onClick = onJoin) { Text("Dołącz do bieżni") }
            }
        }
    }
}

@Composable
private fun TreadmillCard(
    t: Treadmill,
    myUid: String,
    isNearby: Boolean,
    log: Flow<List<MaintenanceEvent>>,
    onConfirm: (MaintenanceType, String) -> Unit,
    onInvite: () -> Unit,
    onSave: (String, Double, Double) -> Unit,
    onLeave: () -> Unit,
) {
    var confirm by remember { mutableStateOf<MaintenanceType?>(null) }
    var settings by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t.name + if (isNearby) " · połączona" else "", style = MaterialTheme.typography.titleLarge)
            Text("Przebieg: ${km(t.totalDistanceKm)} · użytkowników: ${t.authorizedUserUids.size}" + if (t.isOwner(myUid)) " · właściciel" else "")
            Counter("Smarowanie pasa", t.lubrication, t.totalDistanceKm)
            Button(onClick = { confirm = MaintenanceType.LUBRICATION }) { Text("Zatwierdź smarowanie") }
            Counter("Wymiana pasa", t.beltChange, t.totalDistanceKm)
            OutlinedButton(onClick = { confirm = MaintenanceType.BELT_CHANGE }) { Text("Zatwierdź wymianę pasa") }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onInvite) { Text("Zaproś") }
                TextButton(onClick = { showLog = !showLog }) { Text(if (showLog) "Ukryj historię" else "Historia serwisu") }
                if (t.isOwner(myUid)) TextButton(onClick = { settings = true }) { Text("Ustawienia") } else TextButton(onClick = onLeave) { Text("Opuść") }
            }
            if (showLog) {
                val events by log.collectAsStateWithLifecycle(emptyList())
                if (events.isEmpty()) Text("Brak wpisów", style = MaterialTheme.typography.bodySmall)
                events.forEach { e ->
                    Text(
                        "${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date.from(e.performedAt))} · " +
                            (if (e.type == MaintenanceType.LUBRICATION) "smarowanie" else "wymiana pasa") +
                            " przy ${km(e.atKm)} · ${e.performedByName}" + (e.note?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    confirm?.let { type ->
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (type == MaintenanceType.LUBRICATION) "Potwierdzić smarowanie?" else "Potwierdzić wymianę pasa?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Licznik zostanie wyzerowany przy przebiegu ${km(t.totalDistanceKm)}. Wymaga internetu.")
                    OutlinedTextField(note, { note = it }, label = { Text("Notatka (opcjonalnie)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onConfirm(type, note)
                    confirm = null
                }) { Text("Zatwierdź") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Anuluj") } },
        )
    }
    if (settings) {
        var name by remember { mutableStateOf(t.name) }
        var lub by remember { mutableStateOf("%.0f".format(t.lubrication.intervalKm)) }
        var belt by remember { mutableStateOf("%.0f".format(t.beltChange.intervalKm)) }
        AlertDialog(
            onDismissRequest = { settings = false },
            title = { Text("Ustawienia bieżni") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nazwa") }, singleLine = true)
                    OutlinedTextField(lub, { lub = it }, label = { Text("Smarowanie co (km)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(belt, { belt = it }, label = { Text("Wymiana pasa co (km)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Text("Instrukcja producenta zwykle podaje smarowanie co 300–500 km lub co 3 miesiące.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val l = lub.toDoubleOrNull()
                    val b = belt.toDoubleOrNull()
                    if (l != null && b != null && l > 0 && b > 0) {
                        onSave(name, l, b)
                        settings = false
                    }
                }) { Text("Zapisz") }
            },
            dismissButton = { TextButton(onClick = { settings = false }) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun Counter(label: String, c: ServiceCounter, totalKm: Double) {
    val status = c.status(totalKm)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            val remaining = c.kmRemaining(totalKm)
            Text(
                if (remaining >= 0) "za ${km(remaining)}" else "po terminie o ${km(-remaining)}",
                color = status.color(),
            )
        }
        WearBar(c.progress(totalKm), status)
        Text(
            "${km(c.kmSinceService(totalKm))} z ${km(c.intervalKm)}" +
                (c.lastServiceAt?.let { " · ostatnio ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date.from(it))}" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun JoinWithCode(onJoin: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Dołącz kodem", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(6) },
                    label = { Text("Kod od domownika") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { onJoin(code) }, enabled = code.length == 6) { Text("Dołącz") }
            }
        }
    }
}
