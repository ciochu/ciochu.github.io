package pl.ciochu.treadcoach.protocol.hr

/**
 * Heart Rate Measurement (0x2A37):
 * flags u8 | bpm u8 or u16 | [energy u16] | [RR u16 (1/1024 s)]…
 */
data class HeartRateMeasurement(
    val bpm: Int,
    /** null when the sensor does not support contact detection. */
    val contact: Boolean?,
    val energyKj: Int? = null,
    val rrMs: List<Int> = emptyList(),
) {
    /** A reading usable for training; chest straps report 0 or no contact when loose. */
    val isValid: Boolean get() = bpm in 30..240 && contact != false

    companion object {
        fun parse(bytes: ByteArray): HeartRateMeasurement? {
            if (bytes.size < 2) return null
            val flags = bytes[0].toInt() and 0xFF
            var i = 1
            fun u8() = bytes[i++].toInt() and 0xFF
            fun u16(): Int = (bytes[i].toInt() and 0xFF or ((bytes[i + 1].toInt() and 0xFF) shl 8)).also { i += 2 }

            val wide = flags and 0x01 != 0
            if (wide && bytes.size < 3) return null
            val bpm = if (wide) u16() else u8()
            val contact = when ((flags shr 1) and 0x03) {
                0x02 -> false
                0x03 -> true
                else -> null
            }
            val energy = if (flags and 0x08 != 0 && i + 2 <= bytes.size) u16() else null
            val rr = buildList {
                if (flags and 0x10 != 0) {
                    while (i + 2 <= bytes.size) add((u16() * 1000L / 1024).toInt())
                }
            }
            return HeartRateMeasurement(bpm, contact, energy, rr)
        }
    }
}
