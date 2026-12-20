package `in`.shvms.trackme.domain.route

import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.processor.RouteCoordinate
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunWalkRouteOverlayTest {

    private fun straightWalk(lengthMeters: Int, stepMeters: Double = 10.0): List<RouteOverlaySample> {
        // ~1 degree latitude ~= 111,195 m
        val count = (lengthMeters / stepMeters).toInt() + 1
        val dLat = stepMeters / 111_195.0
        val baseTs = 1_700_000_000_000L
        return List(count) { i ->
            RouteOverlaySample(
                rawIndex = i,
                latitude = 12.9000 + i * dLat,
                longitude = 77.6000,
                timestampMillis = baseTs + i * 5_000L,
                isPaused = false,
                cumulativeDistanceMeters = i * stepMeters,
            )
        }
    }

    @Test
    fun `eligibility restricts km markers to Run and Walk only`() {
        assertTrue(RunWalkRouteOverlay.isEligible(RidePersona.RUN))
        assertTrue(RunWalkRouteOverlay.isEligible(RidePersona.WALK))
        assertFalse(RunWalkRouteOverlay.isEligible(RidePersona.CYCLING))
        assertFalse(RunWalkRouteOverlay.isEligible(RidePersona.BIKE_DRIVE))
        assertFalse(RunWalkRouteOverlay.isEligible(RidePersona.CAR_DRIVE))
        assertFalse(RunWalkRouteOverlay.isEligible(RidePersona.AUTO))

        listOf(2.0f, 2.625f, 3.0f, 3.5f).forEach { density ->
            val runOverview = RunWalkRouteOverlay.strokeWidthPx(RidePersona.RUN, isZoomedIn = false, density = density)
            val runZoomed = RunWalkRouteOverlay.strokeWidthPx(RidePersona.RUN, isZoomedIn = true, density = density)
            val car = RunWalkRouteOverlay.strokeWidthPx(RidePersona.CAR_DRIVE, isZoomedIn = true, density = density)
            assertEquals(10f, car, 0.001f)
            assertTrue("run overview ($runOverview) must be thinner than shipped 10px at $density", runOverview < 10f)
            assertTrue("run zoomed ($runZoomed) must be thinner than shipped 10px at $density", runZoomed < 10f)
        }
    }

    @Test
    fun `legacy ride without checkpoints scales raw haversine to official distance`() {
        val walk = straightWalk(lengthMeters = 5_090, stepMeters = 10.0).map {
            it.copy(cumulativeDistanceMeters = null)
        }
        val markers = RunWalkRouteOverlay.buildDistanceMarkers(
            walk,
            imperial = false,
            authoritativeTotalDistanceMeters = 4_800.0,
        )
        assertEquals(listOf(1, 2, 3, 4), markers.map { it.unitNumber })
    }

    @Test
    fun `straight walk emits completed km and mile markers without altering canonical distance`() {
        val walk = straightWalk(lengthMeters = 3_400, stepMeters = 10.0)
        val kmMarkers = RunWalkRouteOverlay.buildDistanceMarkers(walk, imperial = false)
        assertEquals(listOf(1, 2, 3), kmMarkers.map { it.unitNumber })
        assertEquals(100, kmMarkers[0].rawIndex)
        assertEquals(200, kmMarkers[1].rawIndex)
        assertEquals(300, kmMarkers[2].rawIndex)

        val mileMarkers = RunWalkRouteOverlay.buildDistanceMarkers(walk, imperial = true)
        assertEquals(listOf(1, 2), mileMarkers.map { it.unitNumber })

        val rawCoords = walk.map { RouteCoordinate(it.latitude, it.longitude) }
        val dejittered = RunWalkRouteOverlay.dejitterDisplayCoordinates(rawCoords)
        assertEquals(rawCoords.first(), dejittered.first())
        assertEquals(rawCoords.last(), dejittered.last())
        val distAfter = RunWalkRouteOverlay.canonicalCumulativeDistances(walk).last()
        assertEquals(3_400.0, distAfter, 0.001)
    }

    @Test
    fun `repeated lap colliding markers group into time-ordered pass picker pair`() {
        val base = 1_700_000_000_000L
        val markers = listOf(
            RouteDistanceMarker(unitNumber = 2, rawIndex = 200, latitude = 12.9000, longitude = 77.6000, timestampMillis = base + 600_000L, bearingDegrees = 90.0),
            RouteDistanceMarker(unitNumber = 5, rawIndex = 500, latitude = 12.9001, longitude = 77.6001, timestampMillis = base + 1_500_000L, bearingDegrees = 270.0),
            RouteDistanceMarker(unitNumber = 3, rawIndex = 300, latitude = 12.9050, longitude = 77.6050, timestampMillis = base + 900_000L, bearingDegrees = 180.0),
        )
        val clusters = RunWalkRouteOverlay.clusterMarkers(markers, overviewScale = false, clusterRadiusMeters = 40.0)
        assertEquals(2, clusters.size)

        val colliding = clusters.first { it.isMultiPass }
        assertEquals("2 · 5", colliding.label)
        assertEquals(listOf(2, 5), colliding.markers.map { it.unitNumber })

        val solo = clusters.first { !it.isMultiPass }
        assertEquals("3", solo.label)
    }

    @Test
    fun `dejitter clamps displacement to preserve parallel footpaths and R3 stub stays off`() {
        val raw = listOf(
            RouteCoordinate(12.9000, 77.6000),
            RouteCoordinate(12.90005, 77.60008), // lateral GPS spike ~9 m
            RouteCoordinate(12.9001, 77.6000),
        )
        val smoothed = RunWalkRouteOverlay.dejitterDisplayCoordinates(raw)
        val shift = RunWalkRouteOverlay.haversineMeters(raw[1].latitude, raw[1].longitude, smoothed[1].latitude, smoothed[1].longitude)
        assertTrue("De-jitter shift ($shift m) must be capped at 3.5 m", shift <= 3.51)

        // R3 path matching stub returns recorded trace unchanged even if flag is hypothetically enabled
        val matched = RunWalkRouteOverlay.resolveDisplayPath(raw, RidePersona.RUN, isPathMatchingEnabled = true)
        assertEquals(raw, matched)

        // When flag is off, custom provider must never even run
        var providerInvoked = false
        val untouched = RunWalkRouteOverlay.resolveDisplayPath(
            raw,
            RidePersona.WALK,
            isPathMatchingEnabled = false,
            provider = object : PathMatchingProvider {
                override fun matchPedestrianPath(coordinates: List<RouteCoordinate>, persona: RidePersona): PathMatchResult {
                    providerInvoked = true
                    return PathMatchResult.Matched(emptyList())
                }
            },
        )
        assertFalse(providerInvoked)
        assertEquals(raw, untouched)
    }

    @Test
    fun `pass picker title is localized across all 6 languages`() {
        val en = getAppStrings("en").routePassesTitle
        listOf("es", "fr", "de", "hi", "ja", "zh").forEach { code ->
            val localized = getAppStrings(code).routePassesTitle
            assertTrue("$code routePassesTitle should differ from English", localized != en)
        }
    }
}
