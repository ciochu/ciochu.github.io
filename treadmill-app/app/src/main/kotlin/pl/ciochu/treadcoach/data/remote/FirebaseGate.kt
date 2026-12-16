package pl.ciochu.treadcoach.data.remote

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Firebase entry point. Without app/google-services.json (BLE-only builds) no
 * FirebaseApp exists and getInstance() would throw, so every cloud feature
 * checks [available] and degrades to local-only.
 */
@Singleton
class FirebaseGate @Inject constructor(@ApplicationContext context: Context) {
    val available: Boolean = FirebaseApp.getApps(context).isNotEmpty()

    val auth: FirebaseAuth? by lazy { if (available) FirebaseAuth.getInstance() else null }

    val db: FirebaseFirestore? by lazy {
        if (!available) return@lazy null
        FirebaseFirestore.getInstance(FirebaseApp.getInstance(), DATABASE_ID).apply {
            // Offline-first: the treadmill room may have poor Wi-Fi. Writes are
            // queued in the persistent cache and sent once online.
            firestoreSettings = firestoreSettings {
                setLocalCacheSettings(persistentCacheSettings { setSizeBytes(CACHE_SIZE_BYTES) })
            }
        }
    }

    /** Firebase OAuth web client id generated from google-services.json, for Google sign-in. */
    @Suppress("DiscouragedApi") // the resource only exists when google-services.json is present
    val webClientId: String? = context.resources
        .getIdentifier("default_web_client_id", "string", context.packageName)
        .takeIf { it != 0 }
        ?.let(context::getString)

    companion object {
        /** Named Firestore database in the shared Firebase project (other apps use their own). */
        const val DATABASE_ID = "treadcoach"
        private const val CACHE_SIZE_BYTES = 50L * 1024 * 1024
    }
}
