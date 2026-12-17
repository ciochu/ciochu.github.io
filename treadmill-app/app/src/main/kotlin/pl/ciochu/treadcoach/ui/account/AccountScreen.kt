package pl.ciochu.treadcoach.ui.account

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import pl.ciochu.treadcoach.data.remote.FirebaseGate
import pl.ciochu.treadcoach.data.remote.auth.AuthManager
import pl.ciochu.treadcoach.data.remote.auth.SignedInUser
import pl.ciochu.treadcoach.data.sync.SyncManager
import pl.ciochu.treadcoach.ui.common.BackTopBar
import pl.ciochu.treadcoach.ui.theme.StatusColors
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class AccountViewModel @Inject constructor(
    val gate: FirebaseGate,
    private val auth: AuthManager,
    private val sync: SyncManager,
) : ViewModel() {
    val user: StateFlow<SignedInUser?> = auth.user
    val syncStatus: StateFlow<SyncManager.Status> = sync.status
    val unsynced: Flow<Int> = sync.unsyncedCount

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private fun run(block: suspend () -> Result<*>) = viewModelScope.launch {
        _busy.value = true
        _message.value = null
        block().onFailure { _message.value = it.message }
        _busy.value = false
    }

    fun signIn(email: String, password: String) = run { auth.signInWithEmail(email, password) }
    fun register(email: String, password: String, name: String) = run { auth.register(email, password, name) }
    fun reset(email: String) = run {
        auth.resetPassword(email).onSuccess { _message.value = "Wysłano e-mail do zmiany hasła" }
    }

    fun signInWithGoogle(context: Context) = run {
        val clientId = gate.webClientId
            ?: return@run Result.failure<Unit>(IllegalStateException("Włącz logowanie Google w konsoli Firebase i pobierz nowy google-services.json"))
        try {
            val option = GetSignInWithGoogleOption.Builder(clientId).build()
            val result = CredentialManager.create(context)
                .getCredential(context, GetCredentialRequest.Builder().addCredentialOption(option).build())
            val token = GoogleIdTokenCredential.createFrom(result.credential.data).idToken
            auth.signInWithGoogle(token)
        } catch (e: GetCredentialCancellationException) {
            Result.success(Unit)
        } catch (e: NoCredentialException) {
            Result.failure<Unit>(IllegalStateException("Brak konta Google na telefonie. Dodaj je w Ustawieniach lub zaloguj się e-mailem."))
        } catch (e: Exception) {
            Result.failure<Unit>(e)
        }
    }

    fun signOut() = viewModelScope.launch { auth.signOut() }
    fun syncNow() = viewModelScope.launch { sync.syncNow(retryFailed = true) }
}

@Composable
fun AccountScreen(onBack: () -> Unit, vm: AccountViewModel = hiltViewModel()) {
    val user by vm.user.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val status by vm.syncStatus.collectAsStateWithLifecycle()
    val unsynced by vm.unsynced.collectAsStateWithLifecycle(0)
    val context = LocalContext.current

    Scaffold(topBar = { BackTopBar("Konto i synchronizacja", onBack) }) { padding ->
        Column(
            Modifier.padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!vm.gate.available) {
                Text("Firebase nie jest skonfigurowany w tej wersji aplikacji.", style = MaterialTheme.typography.titleMedium)
                Text("Treningi zapisują się lokalnie. Aby włączyć konto, bieżnię współdzieloną i buty, dodaj app/google-services.json (README → Firebase) i zbuduj aplikację ponownie.")
                return@Column
            }
            val u = user
            if (u == null) {
                SignInForm(busy, onSignIn = vm::signIn, onRegister = vm::register, onReset = vm::reset)
                OutlinedButton(onClick = { vm.signInWithGoogle(context) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Zaloguj przez Google")
                }
            } else {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(u.displayName, style = MaterialTheme.typography.titleMedium)
                        u.email?.let { Text(it) }
                        Text(
                            when (val s = status) {
                                SyncManager.Status.Idle -> "Synchronizacja: oczekuje"
                                SyncManager.Status.Running -> "Synchronizacja…"
                                is SyncManager.Status.Done -> "Zsynchronizowano ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.atMs))}" +
                                    (if (s.uploaded + s.downloaded > 0) " (wysłano ${s.uploaded}, pobrano ${s.downloaded})" else "")
                                is SyncManager.Status.Error -> "Błąd: ${s.message}"
                            },
                            color = if (status is SyncManager.Status.Error) StatusColors.critical else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (unsynced > 0) Text("Niewysłane treningi: $unsynced", color = StatusColors.warning)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = vm::syncNow, enabled = status != SyncManager.Status.Running) { Text("Synchronizuj") }
                            OutlinedButton(onClick = vm::signOut) { Text("Wyloguj") }
                        }
                    }
                }
                Text(
                    "Treningi, programy i ustawienia są kopiowane do Twojego konta. Bieżnię i licznik serwisowy " +
                        "współdzielisz z domownikami w zakładce Serwis bieżni.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            message?.let { Text(it, color = StatusColors.warning) }
        }
    }
}

@Composable
private fun SignInForm(
    busy: Boolean,
    onSignIn: (String, String) -> Unit,
    onRegister: (String, String, String) -> Unit,
    onReset: (String) -> Unit,
) {
    var registerMode by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !registerMode, onClick = { registerMode = false }, label = { Text("Logowanie") })
        FilterChip(selected = registerMode, onClick = { registerMode = true }, label = { Text("Nowe konto") })
    }
    if (registerMode) {
        OutlinedTextField(name, { name = it }, label = { Text("Imię (widoczne dla domowników)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    OutlinedTextField(
        email, { email = it }, label = { Text("E-mail") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        password, { password = it }, label = { Text("Hasło") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
    )
    val valid = email.contains('@') && password.length >= 6
    Button(
        onClick = { if (registerMode) onRegister(email, password, name) else onSignIn(email, password) },
        enabled = valid && !busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (registerMode) "Załóż konto" else "Zaloguj") }
    if (!registerMode) TextButton(onClick = { onReset(email) }, enabled = email.contains('@') && !busy) { Text("Nie pamiętam hasła") }
}
