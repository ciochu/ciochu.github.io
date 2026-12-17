package pl.ciochu.treadcoach.protocol.fitshow

import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.protocol.ByteReader
import kotlin.math.roundToInt

/*
 * FitShow treadmill modules (service 0xFFF0, write 0xFFF2, notify 0xFFF1).
 *
 * Frame: 0x02 | payload... | XOR(payload) | 0x03
 *
 * Command layout follows public reverse-engineering of FitShow modules; it is
 * NOT verified on hardware here (the Corciano Giro speaks FTMS). The machine
 * does not push data by itself: the client polls SYS_STATUS about once a second.
 */
object FitShowCodec {
    const val START: Byte = 0x02
    const val END: Byte = 0x03

    const val SYS_INFO = 0x50
    const val SYS_STATUS = 0x51
    const val SYS_DATA = 0x52
    const val SYS_CONTROL = 0x53

    const val CONTROL_READY_OR_START = 0x01
    const val CONTROL_TARGET = 0x02
    const val CONTROL_STOP = 0x03
    const val CONTROL_PAUSE = 0x06

    fun frame(vararg payload: Int): ByteArray {
        val body = ByteArray(payload.size) { payload[it].toByte() }
        return byteArrayOf(START) + body + checksum(body) + byteArrayOf(END)
    }

    fun checksum(body: ByteArray): Byte = body.fold(0) { acc, b -> acc xor (b.toInt() and 0xFF) }.toByte()

    /** Returns the payload of a well-formed frame, or null (bad markers or checksum). */
    fun unframe(frame: ByteArray): ByteArray? {
        if (frame.size < 3 || frame.first() != START || frame.last() != END) return null
        val body = frame.copyOfRange(1, frame.size - 2)
        return if (checksum(body) == frame[frame.size - 2]) body else null
    }

    fun requestStatus() = frame(SYS_STATUS)

    /** Start with a 3 s countdown and no program targets. */
    fun start() = frame(SYS_CONTROL, CONTROL_READY_OR_START, 0, 0, 0, 0, 0, 0, 0, 0)

    /** Speed in 0.1 km/h, incline in whole percent. */
    fun setTarget(speedKmh: Double, inclinePercent: Int) =
        frame(SYS_CONTROL, CONTROL_TARGET, (speedKmh * 10).roundToInt().coerceIn(0, 255), inclinePercent.coerceIn(0, 255))

    fun stop() = frame(SYS_CONTROL, CONTROL_STOP)

    fun pause() = frame(SYS_CONTROL, CONTROL_PAUSE)
}

/**
 * Re-assembles frames from notifications. Modules sometimes split a frame
 * across two notifications or glue two frames together.
 */
class FitShowFrameAssembler {
    private val buffer = ArrayList<Byte>()

    fun feed(chunk: ByteArray): List<ByteArray> {
        buffer.addAll(chunk.toList())
        val frames = mutableListOf<ByteArray>()
        while (true) {
            val start = buffer.indexOf(FitShowCodec.START)
            if (start < 0) {
                buffer.clear()
                break
            }
            if (start > 0) repeat(start) { buffer.removeAt(0) }
            // Shortest frame: START, cmd, checksum, END. Look for an END that closes a valid frame.
            var end = -1
            for (i in 3 until buffer.size) {
                if (buffer[i] == FitShowCodec.END &&
                    FitShowCodec.unframe(buffer.subList(0, i + 1).toByteArray()) != null
                ) {
                    end = i
                    break
                }
            }
            if (end < 0) {
                if (buffer.size > 64) buffer.removeAt(0) // garbage, resync
                break
            }
            frames += buffer.subList(0, end + 1).toByteArray()
            repeat(end + 1) { buffer.removeAt(0) }
        }
        return frames
    }
}

data class FitShowStatus(
    val state: State,
    val speedKmh: Double? = null,
    val inclinePercent: Int? = null,
    val elapsedSec: Int? = null,
    val distanceM: Int? = null,
    val caloriesKcal: Int? = null,
    val steps: Int? = null,
) {
    enum class State(val code: Int) {
        IDLE(0), END(1), STARTING(2), RUNNING(3), STOPPING(4), ERROR(5), SAFETY_KEY(6), PAUSED(10), UNKNOWN(-1);

        companion object {
            fun of(code: Int) = entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }

    fun mergeInto(previous: TreadmillLiveData, nowMs: Long): TreadmillLiveData = previous.copy(
        speedKmh = speedKmh ?: if (state == State.RUNNING) previous.speedKmh else 0.0,
        distanceKm = distanceM?.let { it / 1000.0 } ?: previous.distanceKm,
        elapsedSec = elapsedSec ?: previous.elapsedSec,
        inclinePercent = inclinePercent?.toDouble() ?: previous.inclinePercent,
        caloriesKcal = caloriesKcal ?: previous.caloriesKcal,
        timestampMs = nowMs,
    )

    companion object {
        /** Parses the payload (unframed) of a SYS_STATUS reply. */
        fun parse(payload: ByteArray): FitShowStatus? {
            val r = ByteReader(payload)
            if (!r.has(2) || r.u8() != FitShowCodec.SYS_STATUS) return null
            val state = State.of(r.u8())
            if (state != State.RUNNING && state != State.PAUSED) return FitShowStatus(state)
            if (!r.has(10)) return FitShowStatus(state)
            return FitShowStatus(
                state = state,
                speedKmh = r.u8() / 10.0,
                inclinePercent = r.s8(),
                elapsedSec = r.u16(),
                // Units of the next fields vary between FitShow firmwares; verify on hardware.
                distanceM = r.u16(),
                caloriesKcal = r.u16(),
                steps = r.u16(),
            )
        }
    }
}
