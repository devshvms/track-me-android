package `in`.shvms.trackme.domain.recap

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecapRouteProcessorTest {

    private fun pt(index: Int, lat: Double, lng: Double, tsSeconds: Long = index * 5L) = GPSPointEntity(
        rideId = 1L,
        latitude = lat,
        longitude = lng,
        altitude = 0.0,
        timestamp = tsSeconds * 1_000L,
        speed = 5f,
        accuracy = 5f,
        isPaused = false,
    )

    @Test
    fun `short route under 600 m hides coordinates after 300 m endpoint trim`() {
        val points = listOf(
            pt(0, 28.6000, 77.2000, 0),
            pt(1, 28.6010, 77.2000, 10),
            pt(2, 28.6020, 77.2000, 20),
        )
        val processed = RecapRouteProcessor.process(points, RidePersona.WALK)
        assertTrue(processed.coordinates.isEmpty())
        assertNull(processed.normalizedCardShape)
    }

    @Test
    fun `long route trims 300 m ends, drops GPS spikes, preserves gaps, and builds card shape`() {
        val points = ArrayList<GPSPointEntity>()
        // ~2.5 km northbound track at 5 s per 0.0005 deg (~55 m per step -> ~40 km/h)
        for (i in 0..45) {
            points += pt(i, 28.6000 + i * 0.0005, 77.2000, i * 5L)
        }
        // Inject an obvious 10 km single-point GPS spike in 2 s
        points[20] = pt(20, 28.7500, 77.3500, 20 * 5L)
        // Inject a 60 s unrecorded jump of 5 km (> max speed for WALK)
        val baseIdx = 46
        for (i in 0..30) {
            points += pt(baseIdx + i, 28.6700 + i * 0.0005, 77.2000, (45 * 5L) + 60L + i * 5L)
        }

        val processed = RecapRouteProcessor.process(points, RidePersona.CYCLING)
        assertTrue("Route has processed coordinates", processed.coordinates.size >= 4)
        assertTrue("Spike point dropped", processed.coordinates.none { it.latitude > 28.70 })
        assertTrue("Gap segment preserved as dashed", processed.gapSegmentIndices.isNotEmpty())
        assertNotNull(processed.normalizedCardShape)
        assertEquals(processed.coordinates.size * 2, processed.normalizedCardShape!!.size)
    }
}
