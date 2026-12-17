package pl.ciochu.treadcoach.protocol

import pl.ciochu.treadcoach.protocol.fitshow.FitShowCodec
import pl.ciochu.treadcoach.protocol.fitshow.FitShowFrameAssembler
import pl.ciochu.treadcoach.protocol.fitshow.FitShowStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FitShowTest {
    @Test
    fun `framing with xor checksum`() {
        assertContentEquals("02 51 51 03".hexToBytes(), FitShowCodec.requestStatus())
        // 53 ^ 02 ^ 50 ^ 00 = 01
        assertContentEquals("02 53 02 50 00 01 03".hexToBytes(), FitShowCodec.setTarget(8.0, 0))
        assertContentEquals("02 53 03 50 03".hexToBytes(), FitShowCodec.stop())
    }

    @Test
    fun `unframe rejects a bad checksum`() {
        assertContentEquals("51".hexToBytes(), FitShowCodec.unframe("02 51 51 03".hexToBytes()))
        assertNull(FitShowCodec.unframe("02 51 52 03".hexToBytes()))
    }

    @Test
    fun `assembler joins split frames and splits glued ones`() {
        val a = FitShowFrameAssembler()
        assertEquals(0, a.feed("02 51".hexToBytes()).size)
        val frames = a.feed("51 03 02 53 03 50 03".hexToBytes())
        assertEquals(listOf("02 51 51 03", "02 53 03 50 03"), frames.map { it.toHex() })
    }

    @Test
    fun `running status`() {
        val payload = byteArrayOf(0x51, 0x03, 50, 2, 0x3C, 0x00, 0xE8.toByte(), 0x03, 0x19, 0x00, 0x10, 0x00)
        val s = FitShowStatus.parse(payload)!!
        assertEquals(FitShowStatus.State.RUNNING, s.state)
        assertEquals(5.0, s.speedKmh)
        assertEquals(2, s.inclinePercent)
        assertEquals(60, s.elapsedSec)
        assertEquals(1000, s.distanceM)
        assertEquals(FitShowStatus.State.IDLE, FitShowStatus.parse(byteArrayOf(0x51, 0x00))!!.state)
    }
}
