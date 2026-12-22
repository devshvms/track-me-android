package `in`.shvms.trackme.ui.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InspectionViewportTest {
    @Test
    fun spacingRejectsCrowdingAcrossCellsAndKeepsTheBoundary() {
        val points = listOf(47 to 47, 48 to 47, 80 to 80, 95 to 47, 143 to 47)
        assertEquals(listOf(points[0], points[3], points[4]), spacedInspectionMarkers(points, 48f, 300, 300) { it })
    }

    @Test
    fun overviewRetainsSpacedMarkersAndZoomInRevealsMore() {
        val markers = (0..20).toList()
        val overview = spacedInspectionMarkers(markers, 48f, 1_000, 400) { it * 8 to 50 }
        val zoomed = spacedInspectionMarkers(markers, 48f, 1_000, 400) { it * 48 to 50 }
        assertEquals(listOf(0, 6, 12, 18), overview)
        assertEquals(markers, zoomed)
    }

    @Test
    fun projectionDropsUnavailableOffscreenAndOverlappingPasses() {
        val points = listOf(-1 to 4, 20 to 20, 20 to 20, 100 to 30, 50 to 50)
        assertEquals(listOf(points[1]), spacedInspectionMarkers(points, 48f, 100, 100) {
            it.takeUnless { point -> point == points.last() }
        })
        assertTrue(spacedInspectionMarkers(points, 48f, 0, 100) { it }.isEmpty())
    }
}
