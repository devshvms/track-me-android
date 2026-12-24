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
    fun `empty route returns null endpoints and empty geometry`() {
        val processed = RecapRouteProcessor.process(emptyList(), RidePersona.WALK)
        assertTrue(processed.coordinates.isEmpty())
        assertNull(processed.normalizedCardShape)
        assertNull(processed.anchorLat)
        assertNull(processed.anchorLng)
        assertNull(processed.destinationLat)
        assertNull(processed.destinationLng)
    }

    @Test
    fun `short route under 600 m hides coordinates and returns null endpoints after 300 m trim`() {
        val points = listOf(
            pt(0, 28.6000, 77.2000, 0),
            pt(1, 28.6010, 77.2000, 10),
            pt(2, 28.6020, 77.2000, 20),
        )
        val processed = RecapRouteProcessor.process(points, RidePersona.WALK)
        assertTrue(processed.coordinates.isEmpty())
        assertNull(processed.normalizedCardShape)
        assertNull(processed.anchorLat)
        assertNull(processed.anchorLng)
        assertNull(processed.destinationLat)
        assertNull(processed.destinationLng)
    }

    @Test
    fun `route with no usable recorded runs after trim returns null endpoints`() {
        // Each step is > 25 s and > walk maxPlausibleSpeedMps (500 m in 40 s = 12.5 m/s),
        // so RideGaps splits every point into a 1-point run and no usable run remains.
        val points = (0..5).map { i ->
            pt(i, 28.6000 + i * 0.0045, 77.2000, i * 40L)
        }
        val processed = RecapRouteProcessor.process(points, RidePersona.WALK)
        assertTrue(processed.coordinates.isEmpty())
        assertNull(processed.normalizedCardShape)
        assertNull(processed.anchorLat)
        assertNull(processed.anchorLng)
        assertNull(processed.destinationLat)
        assertNull(processed.destinationLng)
    }

    @Test
    fun `route whose trimmed runs collapse on spike removal returns null endpoints`() {
        // Outer 400 m ends get trimmed; remaining 3 points [1, 2, 3] have two > maxSpeed spikes in <= 10 s,
        // so dropSpikesAndJitter drops both 2 and 3, leaving < 2 points.
        val points = listOf(
            pt(0, 28.6000, 77.2000, 0),
            pt(1, 28.6036, 77.2000, 120),
            pt(2, 28.6500, 77.2000, 122),
            pt(3, 28.6600, 77.2000, 124),
            pt(4, 28.6636, 77.2000, 244),
        )
        val processed = RecapRouteProcessor.process(points, RidePersona.WALK)
        assertTrue(processed.coordinates.isEmpty())
        assertNull(processed.normalizedCardShape)
        assertNull(processed.anchorLat)
        assertNull(processed.anchorLng)
        assertNull(processed.destinationLat)
        assertNull(processed.destinationLng)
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
