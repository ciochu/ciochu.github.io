package pl.ciochu.treadcoach.domain.voice

import kotlin.math.abs
import kotlin.math.roundToInt

/** Speaks text (TextToSpeech in :app). */
interface VoiceAnnouncer {
    /** [urgent] interrupts whatever is being said (speed change warnings). */
    fun announce(text: String, urgent: Boolean = false)
}

/** Polish voice prompts, with numeral declension so TTS sounds natural. */
object VoiceMessages {

    fun speed(kmh: Double): String {
        val rounded = (kmh * 10).roundToInt() / 10.0
        val isWhole = rounded % 1.0 == 0.0
        return if (isWhole) {
            val n = rounded.toInt()
            "$n ${plural(n, "kilometr", "kilometry", "kilometrów")} na godzinę"
        } else {
            // Fractions take the genitive singular: "5,5 kilometra".
            "${"%.1f".format(rounded).replace('.', ',')} kilometra na godzinę"
        }
    }

    /** After "do" (genitive): "do 1 kilometra", "do 4 kilometrów", "do 5,5 kilometra". */
    fun speedAfterDo(kmh: Double): String {
        val rounded = (kmh * 10).roundToInt() / 10.0
        return if (rounded % 1.0 == 0.0) {
            val n = rounded.toInt()
            "$n ${if (n == 1) "kilometra" else "kilometrów"} na godzinę"
        } else {
            speed(rounded)
        }
    }

    fun seconds(n: Int): String = "$n ${plural(n, "sekundę", "sekundy", "sekund")}"

    fun upcomingChange(inSeconds: Int, fromKmh: Double, toKmh: Double): String {
        val verb = if (toKmh > fromKmh) "przyspieszamy" else "zwalniamy"
        return "Za ${seconds(inSeconds)} $verb do ${speedAfterDo(toKmh)}"
    }

    fun upcomingEnd(inSeconds: Int) = "Za ${seconds(inSeconds)} koniec treningu"

    fun stepStart(name: String, targetKmh: Double?, cue: String?, speedAlreadyAnnounced: Boolean): String = buildString {
        append(name)
        if (targetKmh != null && !speedAlreadyAnnounced) append(". ").append(speed(targetKmh))
        if (cue != null) append(". ").append(cue)
    }

    fun hrControl(zone: Int) = "Sterowanie tętnem, strefa $zone"

    const val HR_MISSING = "Brak odczytu tętna. Utrzymuję prędkość."
    const val STARTING = "Start. Bieżnia rusza."
    const val PAUSED = "Pauza"
    const val RESUMED = "Wznawiam"

    fun finished(distanceKm: Double, durationSec: Int): String {
        val km = "%.2f".format(distanceKm).trimEnd('0').trimEnd('.', ',').replace('.', ',')
        val minutes = (durationSec / 60.0).roundToInt()
        val kmWord = if (km.contains(',')) "kilometra" else plural(km.toIntOrNull() ?: 0, "kilometr", "kilometry", "kilometrów")
        return "Trening zakończony. Dystans $km $kmWord, czas $minutes ${plural(minutes, "minuta", "minuty", "minut")}."
    }

    /** Polish plural: 1 → one, 2–4 (not 12–14) → few, else many. */
    fun plural(n: Int, one: String, few: String, many: String): String {
        val a = abs(n)
        return when {
            a == 1 -> one
            a % 10 in 2..4 && a % 100 !in 12..14 -> few
            else -> many
        }
    }
}
