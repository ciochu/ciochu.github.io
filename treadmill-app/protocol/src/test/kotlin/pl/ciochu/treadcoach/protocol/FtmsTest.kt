package pl.ciochu.treadcoach.protocol

import pl.ciochu.treadcoach.domain.model.TreadmillProtocol
import pl.ciochu.treadcoach.domain.model.live.TreadmillLiveData
import pl.ciochu.treadcoach.protocol.ftms.FtmsCommand
import pl.ciochu.treadcoach.protocol.ftms.FtmsFeatures
import pl.ciochu.treadcoach.protocol.ftms.FtmsInclineRange
import pl.ciochu.treadcoach.protocol.ftms.FtmsResponse
import pl.ciochu.treadcoach.protocol.ftms.FtmsSpeedRange
import pl.ciochu.treadcoach.protocol.ftms.FtmsStatus
import pl.ciochu.treadcoach.protocol.ftms.FtmsTreadmillData
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FtmsTest {

    @Test
    fun `commands verified on the Corciano Giro encode as sent from nRF Connect`() {
        assertContentEquals("00".hexToBytes(), FtmsCommand.RequestControl.encode())
        assertContentEquals("07".hexToBytes(), FtmsCommand.StartOrResume.encode())
        assertContentEquals("02 F4 01".hexToBytes(), FtmsCommand.SetTargetSpeed(5.0).encode())
        assertContentEquals("08 01".hexToBytes(), FtmsCommand.Stop.encode())
        assertContentEquals("08 02".hexToBytes(), FtmsCommand.Pause.encode())
    }

    @Test
    fun `speed rounding avoids floating point truncation`() {
        // 8.3 * 100 = 829.9999… must become 830, not 829.
        assertContentEquals("02 3E 03".hexToBytes(), FtmsCommand.SetTargetSpeed(8.3).encode())
        assertContentEquals("03 0F 00".hexToBytes(), FtmsCommand.SetTargetInclination(1.5).encode())
        assertContentEquals("03 F6 FF".hexToBytes(), FtmsCommand.SetTargetInclination(-1.0).encode())
    }

    @Test
    fun `control point responses`() {
        assertEquals(FtmsResponse(0x00, FtmsResponse.Result.SUCCESS), FtmsResponse.parse("80 00 01".hexToBytes()))
        assertEquals(FtmsResponse(0x02, FtmsResponse.Result.CONTROL_NOT_PERMITTED), FtmsResponse.parse("80 02 05".hexToBytes()))
        assertNull(FtmsResponse.parse("02 F4 01".hexToBytes()))
        assertNull(FtmsResponse.parse("80 00".hexToBytes()))
    }

    @Test
    fun `treadmill data with every field the Giro declares`() {
        // flags 0x058C: speed, total distance, inclination, energy, HR, elapsed time
        val frame = "8C 05  F4 01  D2 04 00  0F 00 00 00  32 00 FF FF FF  78  58 02".hexToBytes()
        val d = FtmsTreadmillData.parse(frame)
        assertEquals(5.0, d.speedKmh)
        assertEquals(1234, d.totalDistanceM)
        assertEquals(1.5, d.inclinePercent)
        assertEquals(0.0, d.rampAngleDeg)
        assertEquals(50, d.totalEnergyKcal)
        assertNull(d.energyPerHourKcal)
        assertEquals(120, d.heartRate)
        assertEquals(600, d.elapsedTimeSec)
        assertFalse(d.truncated)
    }

    @Test
    fun `more data bit means speed is absent and frames are merged`() {
        val first = FtmsTreadmillData.parse("00 00 F4 01".hexToBytes()) // speed only
        val second = FtmsTreadmillData.parse("05 04 E8 03 00 3C 00".hexToBytes()) // more data, distance, elapsed
        assertNull(second.speedKmh)
        val merged = second.mergeInto(first.mergeInto(TreadmillLiveData(), 1), 2)
        assertEquals(5.0, merged.speedKmh)
        assertEquals(1.0, merged.distanceKm)
        assertEquals(60, merged.elapsedSec)
        assertEquals(2, merged.timestampMs)
    }

    @Test
    fun `truncated frame keeps what was read`() {
        val d = FtmsTreadmillData.parse("04 00 F4 01 D2".hexToBytes())
        assertEquals(5.0, d.speedKmh)
        assertNull(d.totalDistanceM)
        assertTrue(d.truncated)
    }

    @Test
    fun `zero heart rate from hand grips is treated as no contact`() {
        val prev = TreadmillLiveData(heartRate = 110)
        val d = FtmsTreadmillData.parse("00 01 F4 01 00".hexToBytes())
        assertNull(d.mergeInto(prev, 0).heartRate)
    }

    @Test
    fun `ranges as reported by the Giro`() {
        // 1.0–15.0 km/h step 0.1 ; 0–10 % step 0.5
        val speed = FtmsSpeedRange.parse("64 00 DC 05 0A 00".hexToBytes())
        assertEquals(FtmsSpeedRange(1.0, 15.0, 0.1), speed)
        val incline = FtmsInclineRange.parse("00 00 64 00 05 00".hexToBytes())
        assertEquals(FtmsInclineRange(0.0, 10.0, 0.5), incline)
    }

    @Test
    fun `features as reported by the Giro`() {
        // distance(2), inclination(3), energy(9), HR(10), elapsed(12) ; speed + incline targets
        val machine = (1 shl 2) or (1 shl 3) or (1 shl 9) or (1 shl 10) or (1 shl 12)
        val bytes = byteArrayOf(
            machine.toByte(), (machine shr 8).toByte(), 0, 0,
            0x03, 0, 0, 0,
        )
        val f = FtmsFeatures.parse(bytes)!!
        assertEquals(
            listOf("Total Distance", "Inclination", "Expended Energy", "Heart Rate", "Elapsed Time"),
            f.machineFeatureNames,
        )
        assertTrue(f.supportsSpeedTarget)
        assertTrue(f.supportsInclineTarget)
    }

    @Test
    fun `machine status events`() {
        assertEquals(FtmsStatus.StartedOrResumed, FtmsStatus.parse("04".hexToBytes()))
        assertEquals(FtmsStatus.StoppedOrPaused(paused = true), FtmsStatus.parse("02 02".hexToBytes()))
        assertEquals(FtmsStatus.TargetSpeedChanged(8.0), FtmsStatus.parse("05 20 03".hexToBytes()))
        assertEquals(FtmsStatus.ControlPermissionLost, FtmsStatus.parse("FF".hexToBytes()))
    }

    @Test
    fun `detector handles a module that does not advertise FTMS`() {
        val adv = TreadmillDetector.fromAdvertisement(
            "LJJ-sports",
            listOf(uuid16(0x180A), uuid16(0xFEE7), uuid16(0xFFB0)),
        )
        assertTrue(adv.isLikelyTreadmill)
        assertTrue(adv.protocols.isEmpty())
        assertFalse(TreadmillDetector.fromAdvertisement("Galaxy Buds", emptyList()).isLikelyTreadmill)

        val gatt = mapOf(
            BleUuids.FTMS_SERVICE to setOf(BleUuids.FTMS_TREADMILL_DATA, BleUuids.FTMS_CONTROL_POINT),
            BleUuids.LJJ_VENDOR_SERVICE to emptySet(),
        )
        assertEquals(TreadmillProtocol.FTMS, TreadmillDetector.fromGatt(gatt))
        assertEquals(
            TreadmillProtocol.FITSHOW,
            TreadmillDetector.fromGatt(mapOf(BleUuids.FITSHOW_SERVICE to setOf(BleUuids.FITSHOW_NOTIFY, BleUuids.FITSHOW_WRITE))),
        )
        assertNull(TreadmillDetector.fromGatt(mapOf(BleUuids.DEVICE_INFO_SERVICE to emptySet())))
    }

    @Test
    fun `hex helpers`() {
        assertEquals("02 F4 01", "02f401".hexToBytes().toHex())
        assertContentEquals(byteArrayOf(2, -12, 1), "0x02,0xF4,0x01".hexToBytes())
        assertEquals("0x2ACD", BleUuids.FTMS_TREADMILL_DATA.shortName())
    }
}
