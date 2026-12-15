package pl.ciochu.treadcoach.protocol

import java.util.UUID

/** Little-endian reader over a BLE payload. Every read is bounds-checked. */
class ByteReader(private val bytes: ByteArray) {
    var offset = 0
        private set

    val remaining: Int get() = bytes.size - offset

    fun has(n: Int): Boolean = remaining >= n

    fun u8(): Int = bytes[offset++].toInt() and 0xFF

    fun s8(): Int = bytes[offset++].toInt()

    fun u16(): Int = u8() or (u8() shl 8)

    fun s16(): Int = u16().toShort().toInt()

    fun u24(): Int = u8() or (u8() shl 8) or (u8() shl 16)

    fun u32(): Long = (u16().toLong()) or (u16().toLong() shl 16)

    fun skip(n: Int) {
        offset += n
    }
}

fun ByteArray.toHex(separator: String = " "): String =
    joinToString(separator) { "%02X".format(it.toInt() and 0xFF) }

/** Parses "02 F4 01", "02F401", "02-F4-01" or "0x02,0xF4". Throws on odd length or bad digits. */
fun String.hexToBytes(): ByteArray {
    val clean = replace("0x", "", ignoreCase = true).filter { it.isLetterOrDigit() }
    require(clean.length % 2 == 0) { "Odd number of hex digits" }
    return ByteArray(clean.length / 2) { i -> clean.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
}

internal fun le16(value: Int): ByteArray = byteArrayOf((value and 0xFF).toByte(), ((value shr 8) and 0xFF).toByte())

/** Expands a 16-bit SIG UUID (e.g. 0x1826) to its 128-bit form. */
fun uuid16(short: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(short))

/** "0x2ACD" for SIG base UUIDs, the full string otherwise. */
fun UUID.shortName(): String {
    val s = toString()
    return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805f9b34fb")) {
        "0x" + s.substring(4, 8).uppercase()
    } else {
        s
    }
}
