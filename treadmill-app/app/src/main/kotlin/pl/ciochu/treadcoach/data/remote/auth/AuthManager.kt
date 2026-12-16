package pl.ciochu.treadcoach.data.remote.auth

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.userProfileChangeRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.tasks.await
import pl.ciochu.treadcoach.core.di.ApplicationScope
import pl.ciochu.treadcoach.data.remote.FirebaseGate
import pl.ciochu.treadcoach.domain.repository.AuthRepository
import javax.inject.Inject
import javax.inject.Singleton

data class SignedInUser(val uid: String, val displayName: String, val email: String?)

@Singleton
class AuthManager @Inject constructor(
    private val gate: FirebaseGate,
    @ApplicationScope scope: CoroutineScope,
) : AuthRepository {

    val user: StateFlow<SignedInUser?> = (gate.auth?.let(::userFlow) ?: flowOf(null))
        .stateIn(scope, SharingStarted.Eagerly, gate.auth?.currentUser?.toSignedIn())

    override val currentUid: Flow<String?> = user.map { it?.uid }

    val uid: String? get() = user.value?.uid

    private fun userFlow(auth: FirebaseAuth): Flow<SignedInUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.toSignedIn()) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    private fun FirebaseUser.toSignedIn() = SignedInUser(
        uid = uid,
        displayName = displayName?.takeIf { it.isNotBlank() } ?: email?.substringBefore('@') ?: "Użytkownik",
        email = email,
    )

    private fun auth(): FirebaseAuth = gate.auth ?: error("Firebase nie jest skonfigurowany")

    override suspend fun signInWithGoogle(idToken: String): Result<String> = call {
        auth().signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await().user!!.uid
    }

    override suspend fun signInWithEmail(email: String, password: String): Result<String> = call {
        auth().signInWithEmailAndPassword(email.trim(), password).await().user!!.uid
    }

    override suspend fun register(email: String, password: String, displayName: String): Result<String> = call {
        val u = auth().createUserWithEmailAndPassword(email.trim(), password).await().user!!
        if (displayName.isNotBlank()) {
            u.updateProfile(userProfileChangeRequest { this.displayName = displayName.trim() }).await()
            u.reload().await()
        }
        u.uid
    }

    suspend fun resetPassword(email: String): Result<Unit> = call {
        auth().sendPasswordResetEmail(email.trim()).await()
        Unit
    }

    override suspend fun signOut() {
        gate.auth?.signOut()
    }

    private suspend fun <T> call(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: FirebaseAuthException) {
        Result.failure(IllegalStateException(polish(e.errorCode, e.message)))
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun polish(code: String, fallback: String?): String = when (code) {
        "ERROR_INVALID_EMAIL" -> "Nieprawidłowy adres e-mail"
        "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL" -> "Błędny e-mail lub hasło"
        "ERROR_USER_NOT_FOUND" -> "Nie ma konta z tym adresem"
        "ERROR_EMAIL_ALREADY_IN_USE" -> "Konto z tym adresem już istnieje"
        "ERROR_WEAK_PASSWORD" -> "Hasło jest za słabe (min. 6 znaków)"
        "ERROR_TOO_MANY_REQUESTS" -> "Za dużo prób, spróbuj później"
        "ERROR_OPERATION_NOT_ALLOWED" -> "Ta metoda logowania jest wyłączona w konsoli Firebase"
        else -> fallback ?: code
    }
}
