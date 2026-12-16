package pl.ciochu.treadcoach.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ciochu.treadcoach.protocol.hr.HeartRateMeasurement
import pl.ciochu.treadcoach.protocol.rsc.RscMeasurement

class SensorsTest {

    @Test
    fun `rsc encodes speed in 1-256 mps, stride and distance`() {
        // 10 km/h = 2.7778 m/s → 711 = 0x02C7; 165 spm (running)
        val bytes = RscMeasurement(speedMps = 10 / 3.6, cadenceSpm = 165, strideM = 1.01, totalDistanceM = 1234.5, running = true).encode()
        assertEquals("07c702a5650039300000", bytes.toHex().replace(" ", "").lowercase())
    }

    @Test
    fun `rsc minimal frame`() {
        val bytes = RscMeasurement(speedMps = 1.0, cadenceSpm = 100).encode()
        assertEquals(listOf(0x00, 0x00, 0x01, 100), bytes.map { it.toInt() and 0xFF })
    }

    @Test
    fun `rsc from treadmill`() {
        val walk = RscMeasurement.fromTreadmill(5.0, 1.5)
        assertFalse(walk.running)
        assertEquals(115, walk.cadenceSpm)
        assertEquals(1500.0, walk.totalDistanceM!!, 1e-9)
        val run = RscMeasurement.fromTreadmill(10.0, 0.0)
        assertTrue(run.running)
        assertEquals(156, run.cadenceSpm)
        assertEquals(0, RscMeasurement.fromTreadmill(0.0, 0.0).cadenceSpm)
    }

    @Test
    fun `hr uint8 with contact`() {
        val m = HeartRateMeasurement.parse(byteArrayOf(0x06, 0x48))!!
        assertEquals(72, m.bpm)
        assertEquals(true, m.contact)
        assertTrue(m.isValid)
    }

    @Test
    fun `hr uint16 with energy and rr, no contact`() {
        // flags 0x1D: u16, contact supported but not detected, energy, RR
        val m = HeartRateMeasurement.parse("1D 96 00 10 00 00 04 00 02".hexToBytes())!!
        assertEquals(150, m.bpm)
        assertEquals(false, m.contact)
        assertEquals(16, m.energyKj)
        assertEquals(listOf(1000, 500), m.rrMs)
        assertFalse(m.isValid)
    }

    @Test
    fun `hr garbage`() {
        assertNull(HeartRateMeasurement.parse(byteArrayOf(0x01)))
        assertNull(HeartRateMeasurement.parse(byteArrayOf(0x01, 0x10)))
    }
}
