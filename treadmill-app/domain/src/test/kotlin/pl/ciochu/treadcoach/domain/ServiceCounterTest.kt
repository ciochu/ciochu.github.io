package pl.ciochu.treadcoach.domain

import pl.ciochu.treadcoach.domain.model.ServiceCounter
import pl.ciochu.treadcoach.domain.model.ServiceStatus
import pl.ciochu.treadcoach.domain.model.Shoe
import kotlin.test.Test
import kotlin.test.assertEquals

class ServiceCounterTest {
    private val lube = ServiceCounter(lastServiceKm = 1000.0, intervalKm = 300.0)

    @Test
    fun `progress is measured from last service on the shared odometer`() {
        assertEquals(150.0, lube.kmSinceService(1150.0), 1e-9)
        assertEquals(0.5, lube.progress(1150.0), 1e-9)
        assertEquals(150.0, lube.kmRemaining(1150.0), 1e-9)
    }

    @Test
    fun `status thresholds`() {
        assertEquals(ServiceStatus.OK, lube.status(1200.0))
        assertEquals(ServiceStatus.DUE_SOON, lube.status(1270.0))
        assertEquals(ServiceStatus.OVERDUE, lube.status(1300.0))
    }

    @Test
    fun `odometer below last service never goes negative`() {
        assertEquals(0.0, lube.kmSinceService(900.0), 1e-9)
    }

    @Test
    fun `shoe wear`() {
        val shoe = Shoe("s", "Pegasus", "Nike", initialKm = 100.0, currentKm = 320.0, maxKm = 600.0)
        assertEquals(220.0, shoe.kmInApp, 1e-9)
        assertEquals(ServiceStatus.OK, shoe.wearStatus)
        assertEquals(ServiceStatus.DUE_SOON, shoe.copy(currentKm = 540.0).wearStatus)
    }
}
