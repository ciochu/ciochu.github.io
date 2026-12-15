package pl.ciochu.treadcoach.core.di

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Firebase entry points. Injected lazily by repositories (Stage 5), so the app
 * still starts for BLE testing when no google-services.json is configured.
 */
@Module
@InstallIn(SingletonComponent::class)
object FirebaseModule {
    @Provides
    @Singleton
    fun provideFirebaseAuth(): FirebaseAuth = FirebaseAuth.getInstance()

    @Provides
    @Singleton
    fun provideFirestore(): FirebaseFirestore = FirebaseFirestore.getInstance().apply {
        // Offline-first: the treadmill room may have poor Wi-Fi. Writes are queued
        // locally and the shared odometer increments are applied once online.
        firestoreSettings = firestoreSettings {
            setLocalCacheSettings(persistentCacheSettings { setSizeBytes(CACHE_SIZE_BYTES) })
        }
    }

    private const val CACHE_SIZE_BYTES = 50L * 1024 * 1024
}
