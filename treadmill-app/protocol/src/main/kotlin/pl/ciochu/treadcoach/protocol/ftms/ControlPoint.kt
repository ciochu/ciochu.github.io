package pl.ciochu.treadcoach.protocol.ftms

import pl.ciochu.treadcoach.protocol.ByteReader
import pl.ciochu.treadcoach.protocol.le16
import kotlin.math.roundToInt

/** Fitness Machine Control Point (0x2AD9) requests. */
sealed class FtmsCommand(val opCode: Int) {
    abstract fun encode(): ByteArray

    /** Must be the first command; nothing else is accepted until it succeeds. */
    data object RequestControl : FtmsCommand(0x00) {
        override fun encode() = byteArrayOf(0x00)
    }

    data object Reset : FtmsCommand(0x01) {
        override fun encode() = byteArrayOf(0x01)
    }

    /** uint16, 0.01 km/h. */
    data class SetTargetSpeed(val kmh: Double) : FtmsCommand(0x02) {
        override fun encode(): ByteArray {
            val raw = (kmh * 100).roundToInt().coerceIn(0, 0xFFFF)
            return byteArrayOf(0x02) + le16(raw)
        }
    }

    /** sint16, 0.1 %. */
    data class SetTargetInclination(val percent: Double) : FtmsCommand(0x03) {
        override fun encode(): ByteArray {
            val raw = (percent * 10).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            return byteArrayOf(0x03) + le16(raw)
        }
    }

    data object StartOrResume : FtmsCommand(0x07) {
        override fun encode() = byteArrayOf(0x07)
    }

    data object Stop : FtmsCommand(0x08) {
        override fun encode() = byteArrayOf(0x08, 0x01)
    }

    data object Pause : FtmsCommand(0x08) {
        override fun encode() = byteArrayOf(0x08, 0x02)
    }
}

/** Indication sent back on 0x2AD9: 0x80, request op code, result code. */
data class FtmsResponse(val requestOpCode: Int, val result: Result) {
    enum class Result(val code: Int, val description: String) {
        SUCCESS(0x01, "Success"),
        NOT_SUPPORTED(0x02, "Op Code not supported"),
        INVALID_PARAMETER(0x03, "Invalid parameter"),
        FAILED(0x04, "Operation failed"),
        CONTROL_NOT_PERMITTED(0x05, "Control not permitted"),
        UNKNOWN(-1, "Unknown result"),
        ;

        companion object {
            fun of(code: Int) = entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }

    companion object {
        const val RESPONSE_OP_CODE = 0x80

        fun parse(bytes: ByteArray): FtmsResponse? {
            val r = ByteReader(bytes)
            if (!r.has(3) || r.u8() != RESPONSE_OP_CODE) return null
            return FtmsResponse(requestOpCode = r.u8(), result = Result.of(r.u8()))
        }
    }
}
