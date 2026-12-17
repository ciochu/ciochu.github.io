package pl.ciochu.treadcoach.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ciochu.treadcoach.domain.export.FitWriter
import pl.ciochu.treadcoach.domain.export.TcxWriter
import pl.ciochu.treadcoach.domain.model.TelemetrySample
import pl.ciochu.treadcoach.domain.model.Workout
import java.io.File
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory

class ExportTest {

    private val workout = Workout(
        id = "w1", userUid = "u", treadmillId = null, programId = "builtin-hiit", programName = "HIIT <test> & co",
        startedAt = Instant.parse("2026-12-16T07:00:00Z"), durationSec = 600, distanceKm = 1.0,
        avgSpeedKmh = 6.0, maxSpeedKmh = 10.0, avgHr = 140, maxHr = 170, caloriesKcal = 80,
        telemetry = (0..600 step 5).map { TelemetrySample(it, if (it % 60 < 30) 10.0 else 5.0, it / 600.0, heartRate = 120 + it / 20, cadenceSpm = 160) },
    )

    @Test
    fun `tcx is well-formed with one trackpoint per sample`() {
        val xml = TcxWriter.write(workout)
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(xml.byteInputStream())
        assertEquals(121, doc.getElementsByTagName("Trackpoint").length)
        assertEquals("2026-12-16T07:00:00Z", doc.getElementsByTagName("Id").item(0).textContent)
        assertEquals("1000.00", doc.getElementsByTagName("DistanceMeters").item(0).textContent)
        assertTrue(xml.contains("HIIT &lt;test&gt; &amp; co"))
    }

    @Test
    fun `fit has valid header and crc`() {
        val fit = FitWriter.write(workout)
        assertEquals(14, fit[0].toInt())
        assertEquals(".FIT", String(fit, 8, 4, Charsets.US_ASCII))
        val dataSize = (0 until 4).sumOf { (fit[4 + it].toInt() and 0xFF) shl (8 * it) }
        assertEquals(fit.size, 14 + dataSize + 2)
        assertEquals(0, FitWriter.crc(fit, 0, 14)) // header CRC residue
        assertEquals(0, FitWriter.crc(fit, 0, fit.size)) // file CRC residue
        File("build").takeIf { it.isDirectory }?.let { File(it, "sample.fit").writeBytes(fit) } // for manual checks
    }

    @Test
    fun `crc known vector`() {
        // CRC-16/ARC of "123456789" is 0xBB3D
        assertEquals(0xBB3D, FitWriter.crc("123456789".toByteArray(), 0, 9))
    }
}
