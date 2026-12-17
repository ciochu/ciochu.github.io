package pl.ciochu.treadcoach.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import pl.ciochu.treadcoach.domain.voice.VoiceAnnouncer
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TextToSpeech in Polish. Requests transient "may duck" audio focus, so music
 * or a podcast gets quieter for the prompt instead of pausing.
 */
@Singleton
class AndroidVoiceAnnouncer @Inject constructor(
    @ApplicationContext private val context: Context,
) : VoiceAnnouncer {

    @Volatile var enabled: Boolean = true

    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private val pending = ArrayList<Pair<String, Boolean>>()
    private val ids = AtomicInteger()

    private val audio = context.getSystemService<AudioManager>()
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    /** Starts the engine early so the first prompt is not delayed. */
    @Synchronized
    fun warmUp() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            if (status != TextToSpeech.SUCCESS) {
                Log.w(TAG, "TTS init failed: $status")
                return@TextToSpeech
            }
            val engine = tts ?: return@TextToSpeech
            val lang = engine.setLanguage(Locale.forLanguageTag("pl-PL"))
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.w(TAG, "Polish voice not installed; using the default voice")
            }
            engine.setAudioAttributes(attributes)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = release()
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = release()
            })
            ready = true
            synchronized(pending) {
                pending.forEach { (text, urgent) -> speak(text, urgent) }
                pending.clear()
            }
        }
    }

    override fun announce(text: String, urgent: Boolean) {
        if (!enabled) return
        warmUp()
        if (!ready) {
            synchronized(pending) { pending += text to urgent }
            return
        }
        speak(text, urgent)
    }

    private fun speak(text: String, urgent: Boolean) {
        val engine = tts ?: return
        audio?.requestAudioFocus(focusRequest) // idempotent while held
        val mode = if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        engine.speak(text, mode, Bundle(), "u${ids.incrementAndGet()}")
    }

    /** Gives focus back once the queue is empty, so ducked music returns to full volume. */
    private fun release() {
        if (tts?.isSpeaking != true) audio?.abandonAudioFocusRequest(focusRequest)
    }

    fun shutdown() {
        tts?.shutdown()
        tts = null
        ready = false
    }

    private companion object {
        const val TAG = "Voice"
    }
}
