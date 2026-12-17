package pl.ciochu.treadcoach.health

import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import pl.ciochu.treadcoach.domain.model.TelemetrySample
import java.time.Instant

class HealthConnectRecordsTest {

    private val start = Instant.parse("2026-12-16T07:00:00Z")

    @Test
    fun `builds session with series inside its time range`() {
        val samples = (0..600 step 5).map { TelemetrySample(it, 6.0, it / 600.0, heartRate = if (it < 10) 0 else 130) }
        val records = HealthConnectExporter.buildRecords("w1", "HIIT", start, 600, 1.0, 55, samples)

        val session = records.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL, session.exerciseType)
        assertEquals(start.plusSeconds(600), session.endTime)
        assertEquals("treadcoach-w1-session", session.metadata.clientRecordId)

        assertEquals(1.0, records.filterIsInstance<DistanceRecord>().single().distance.inKilometers, 1e-9)
        assertEquals(121, records.filterIsInstance<SpeedRecord>().single().samples.size)
        val hr = records.filterIsInstance<HeartRateRecord>().single()
        assertTrue(hr.samples.none { it.beatsPerMinute < 30 }) // 0 = no contact, dropped
        assertEquals(55.0, records.filterIsInstance<TotalCaloriesBurnedRecord>().single().energy.inKilocalories, 1e-9)
    }

    @Test
    fun `no hr, no kcal, no distance gives just session and speed`() {
        val records = HealthConnectExporter.buildRecords("w2", "Manual", start, 60, 0.0, null, listOf(TelemetrySample(0, 0.0, 0.0), TelemetrySample(60, 0.0, 0.0)))
        assertEquals(listOf(ExerciseSessionRecord::class, SpeedRecord::class), records.map { it::class })
    }
}
