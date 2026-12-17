package pl.ciochu.treadcoach.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import pl.ciochu.treadcoach.domain.model.HrZones
import pl.ciochu.treadcoach.domain.model.UserProfile
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "user_prefs")

/** Device-local settings used during a workout. Mirrored from the Firestore profile once signed in. */
data class WorkoutPrefs(
    val voiceEnabled: Boolean = true,
    val speedStepKmh: Double = 0.1,
    val presetsKmh: List<Double> = UserProfile.DEFAULT_PRESETS,
    val maxHr: Int? = null,
    val activeShoeId: String? = null,
    /** Serve the virtual RSC foot pod whenever the treadmill is connected. */
    val footPodEnabled: Boolean = false,
    /** Write finished workouts to Health Connect. */
    val healthConnectExport: Boolean = false,
) {
    val hrZones: HrZones? get() = maxHr?.let(HrZones::fromMaxHr)
}

@Singleton
class UserPreferences @Inject constructor(@ApplicationContext private val context: Context) {

    private object Keys {
        val VOICE = booleanPreferencesKey("voice_enabled")
        val STEP = doublePreferencesKey("speed_step_kmh")
        val PRESETS = stringPreferencesKey("speed_presets")
        val MAX_HR = intPreferencesKey("max_hr")
        val SHOE = stringPreferencesKey("active_shoe_id")
        val FOOT_POD = booleanPreferencesKey("foot_pod_enabled")
        val HEALTH_CONNECT = booleanPreferencesKey("health_connect_export")
    }

    val prefs: Flow<WorkoutPrefs> = context.dataStore.data.map { p ->
        WorkoutPrefs(
            voiceEnabled = p[Keys.VOICE] ?: true,
            speedStepKmh = p[Keys.STEP] ?: 0.1,
            presetsKmh = p[Keys.PRESETS]?.split(';')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.isNotEmpty() }
                ?: UserProfile.DEFAULT_PRESETS,
            maxHr = p[Keys.MAX_HR],
            activeShoeId = p[Keys.SHOE],
            footPodEnabled = p[Keys.FOOT_POD] ?: false,
            healthConnectExport = p[Keys.HEALTH_CONNECT] ?: false,
        )
    }

    suspend fun current(): WorkoutPrefs = prefs.first()

    suspend fun setVoiceEnabled(v: Boolean) = context.dataStore.edit { it[Keys.VOICE] = v }

    suspend fun setSpeedStep(v: Double) = context.dataStore.edit { it[Keys.STEP] = v }

    suspend fun setPresets(v: List<Double>) = context.dataStore.edit { it[Keys.PRESETS] = v.joinToString(";") }

    suspend fun setMaxHr(v: Int?) = context.dataStore.edit { if (v == null) it.remove(Keys.MAX_HR) else it[Keys.MAX_HR] = v }

    suspend fun setActiveShoe(id: String?) = context.dataStore.edit { if (id == null) it.remove(Keys.SHOE) else it[Keys.SHOE] = id }

    suspend fun setFootPodEnabled(v: Boolean) = context.dataStore.edit { it[Keys.FOOT_POD] = v }

    suspend fun setHealthConnectExport(v: Boolean) = context.dataStore.edit { it[Keys.HEALTH_CONNECT] = v }
}
