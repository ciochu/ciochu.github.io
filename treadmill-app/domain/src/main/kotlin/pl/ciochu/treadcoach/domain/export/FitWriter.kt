package pl.ciochu.treadcoach.domain.export

import pl.ciochu.treadcoach.domain.model.Workout
import java.io.ByteArrayOutputStream
import kotlin.math.roundToLong

/**
 * Minimal FIT activity file (treadmill run): file_id, timer start event, one
 * record per sample, timer stop, lap, session and activity. Enough for Garmin
 * Connect and Strava to import it as an indoor running activity.
 *
 * Format: 14-byte header, definition/data messages (little-endian), CRC-16.
 */
object FitWriter {
    private const val FIT_EPOCH_OFFSET = 631_065_600L // 1989-12-31T00:00:00Z in Unix seconds
    private const val PROFILE_VERSION = 2132

    // Base types
    private const val ENUM = 0x00
    private const val UINT8 = 0x02
    private const val UINT16 = 0x84
    private const val UINT32 = 0x86
    private const val UINT32Z = 0x8C

    private class Field(val num: Int, val size: Int, val type: Int)

    private class Def(val local: Int, val global: Int, val fields: List<Field>)

    private val FILE_ID = Def(0, 0, listOf(Field(0, 1, ENUM), Field(1, 2, UINT16), Field(2, 2, UINT16), Field(3, 4, UINT32Z), Field(4, 4, UINT32)))
    private val EVENT = Def(1, 21, listOf(Field(253, 4, UINT32), Field(0, 1, ENUM), Field(1, 1, ENUM), Field(4, 1, UINT8)))
    private val RECORD = Def(2, 20, listOf(Field(253, 4, UINT32), Field(5, 4, UINT32), Field(6, 2, UINT16), Field(3, 1, UINT8), Field(4, 1, UINT8)))
    private val LAP = Def(
        3, 19,
        listOf(
            Field(253, 4, UINT32), Field(2, 4, UINT32), Field(7, 4, UINT32), Field(8, 4, UINT32), Field(9, 4, UINT32),
            Field(0, 1, ENUM), Field(1, 1, ENUM), Field(25, 1, ENUM), Field(39, 1, ENUM),
        ),
    )
    private val SESSION = Def(
        4, 18,
        listOf(
            Field(253, 4, UINT32), Field(2, 4, UINT32), Field(7, 4, UINT32), Field(8, 4, UINT32), Field(9, 4, UINT32),
            Field(14, 2, UINT16), Field(15, 2, UINT16), Field(11, 2, UINT16), Field(16, 1, UINT8), Field(17, 1, UINT8),
            Field(25, 2, UINT16), Field(26, 2, UINT16),
            Field(0, 1, ENUM), Field(1, 1, ENUM), Field(5, 1, ENUM), Field(6, 1, ENUM),
        ),
    )
    private val ACTIVITY = Def(
        5, 34,
        listOf(Field(253, 4, UINT32), Field(0, 4, UINT32), Field(1, 2, UINT16), Field(2, 1, ENUM), Field(3, 1, ENUM), Field(4, 1, ENUM)),
    )

    private const val SPORT_RUNNING = 1
    private const val SUB_SPORT_TREADMILL = 1
    private const val EVENT_TIMER = 0
    private const val EVENT_LAP = 9
    private const val EVENT_SESSION = 8
    private const val EVENT_ACTIVITY = 26
    private const val TYPE_START = 0
    private const val TYPE_STOP = 1
    private const val TYPE_STOP_ALL = 4

    fun write(w: Workout): ByteArray {
        val start = w.startedAt.epochSecond - FIT_EPOCH_OFFSET
        val end = start + w.durationSec
        val samples = w.sortedSamples()
        val timeMs = w.durationSec * 1000L
        val distCm = (w.distanceKm * 100_000).roundToLong()

        val body = ByteArrayOutputStream()
        fun def(d: Def) {
            body.write(0x40 or d.local)
            body.write(0) // reserved
            body.write(0) // little-endian
            body.write(d.global and 0xFF)
            body.write(d.global shr 8)
            body.write(d.fields.size)
            d.fields.forEach { f ->
                body.write(f.num)
                body.write(f.size)
                body.write(f.type)
            }
        }
        fun data(d: Def, vararg values: Long?) {
            require(values.size == d.fields.size)
            body.write(d.local)
            d.fields.forEachIndexed { i, f -> writeValue(body, values[i], f) }
        }

        def(FILE_ID)
        data(FILE_ID, 4, 255, 1, 1, start)
        def(EVENT)
        data(EVENT, start, EVENT_TIMER.toLong(), TYPE_START.toLong(), 0)
        def(RECORD)
        for (s in samples) {
            data(
                RECORD,
                start + s.elapsedSec,
                (s.distanceKm * 100_000).roundToLong(),
                (s.speedKmh / 3.6 * 1000).roundToLong(),
                s.heartRate?.takeIf { it in 1..254 }?.toLong(),
                s.cadenceSpm?.let { (it / 2).toLong() }, // FIT running cadence is strides/min
            )
        }
        data(EVENT, end, EVENT_TIMER.toLong(), TYPE_STOP_ALL.toLong(), 0)
        def(LAP)
        data(LAP, end, start, timeMs, timeMs, distCm, EVENT_LAP.toLong(), TYPE_STOP.toLong(), SPORT_RUNNING.toLong(), SUB_SPORT_TREADMILL.toLong())
        def(SESSION)
        data(
            SESSION, end, start, timeMs, timeMs, distCm,
            (w.avgSpeedKmh / 3.6 * 1000).roundToLong(), (w.maxSpeedKmh / 3.6 * 1000).roundToLong(),
            w.caloriesKcal?.toLong(), w.avgHr?.toLong(), w.maxHr?.toLong(),
            0, 1, EVENT_SESSION.toLong(), TYPE_STOP.toLong(), SPORT_RUNNING.toLong(), SUB_SPORT_TREADMILL.toLong(),
        )
        def(ACTIVITY)
        data(ACTIVITY, end, timeMs, 1, 0, EVENT_ACTIVITY.toLong(), TYPE_STOP.toLong())

        val payload = body.toByteArray()
        val header = ByteArray(14)
        header[0] = 14
        header[1] = 0x20 // protocol 2.0
        header[2] = (PROFILE_VERSION and 0xFF).toByte()
        header[3] = (PROFILE_VERSION shr 8).toByte()
        for (i in 0 until 4) header[4 + i] = (payload.size shr (8 * i)).toByte()
        ".FIT".toByteArray(Charsets.US_ASCII).copyInto(header, 8)
        val hcrc = crc(header, 0, 12)
        header[12] = (hcrc and 0xFF).toByte()
        header[13] = (hcrc shr 8).toByte()

        val out = ByteArrayOutputStream()
        out.write(header)
        out.write(payload)
        val all = out.toByteArray()
        val fcrc = crc(all, 0, all.size)
        out.write(fcrc and 0xFF)
        out.write(fcrc shr 8)
        return out.toByteArray()
    }

    private fun writeValue(out: ByteArrayOutputStream, v: Long?, f: Field) {
        val invalid: Long = when (f.type) {
            ENUM, UINT8 -> 0xFF
            UINT16 -> 0xFFFF
            UINT32 -> 0xFFFF_FFFFL
            UINT32Z -> 0L
            else -> error("type")
        }
        val max = invalid - if (f.type == UINT32Z) 0 else 1
        val value = v?.coerceIn(0, if (f.type == UINT32Z) 0xFFFF_FFFFL else max) ?: invalid
        for (i in 0 until f.size) out.write(((value shr (8 * i)) and 0xFF).toInt())
    }

    private val CRC_TABLE = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400,
    )

    fun crc(bytes: ByteArray, from: Int, to: Int): Int {
        var crc = 0
        for (i in from until to) {
            val b = bytes[i].toInt() and 0xFF
            var tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[b and 0xF]
            tmp = CRC_TABLE[crc and 0xF]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp xor CRC_TABLE[(b shr 4) and 0xF]
        }
        return crc
    }
}
