package `in`.shvms.trackme.ui.home

import `in`.shvms.trackme.ui.components.MapAttribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TASK-446: idle Home keeps its faded look with a scrim over a full-strength map, clear over a strip
 * at the bottom so Google's logo and the TrackMe mark are never faded or covered.
 */
class HomeIdleBackdropTest {
    private val density = 1.875f // the USB phone, 300 dpi
    private val mapHeightPx = 1300f

    @Test
    fun `Google's mark on its margin fits inside the clear strip`() {
        assertTrue(
            MapAttribution.GOOGLE_MARK_HEIGHT_DP + MapAttribution.MARK_MARGIN_DP <= HomeIdleBackdrop.ATTRIBUTION_STRIP_DP,
        )
    }

    @Test
    fun `the map shows at about ten percent above the strip, as it did when the map itself was faded`() {
        val stops = HomeIdleBackdrop.scrimStops(mapHeightPx, density)
        assertEquals(0f, stops.first().first, 0f)
        assertEquals(0.9f, stops.first().second, 0f)
        assertEquals(0.9f, stops[1].second, 0f)
    }

    @Test
    fun `the scrim is fully clear over the bottom 32 dp`() {
        val stops = HomeIdleBackdrop.scrimStops(mapHeightPx, density)
        val clearFrom = stops.first { it.second == 0f }.first
        assertEquals(mapHeightPx - 32f * density, clearFrom * mapHeightPx, 0.5f)
        assertTrue(stops.filter { it.first >= clearFrom }.all { it.second == 0f })
        assertEquals(1f, stops.last().first, 0f)
    }

    @Test
    fun `stops run top to bottom, so the gradient is valid`() {
        for (height in listOf(1f, 40f, 100f, mapHeightPx, 4000f)) {
            val fractions = HomeIdleBackdrop.scrimStops(height, density).map { it.first }
            assertEquals(height.toString(), fractions.sorted(), fractions)
            assertTrue(height.toString(), fractions.all { it in 0f..1f })
        }
    }

    @Test
    fun `a map not laid out yet gets a plain scrim rather than a broken gradient`() {
        assertEquals(listOf(0f to 0.9f, 1f to 0.9f), HomeIdleBackdrop.scrimStops(0f, density))
    }
}
