package `in`.shvms.trackme.domain.export

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ExportPrivacyTrimTest {
    private fun point(index: Int) = GPSPointEntity(
        id = index.toLong(),
        rideId = 7L,
        latitude = index.toDouble(),
        longitude = index.toDouble(),
        altitude = 0.0,
        accuracy = 1f,
        speed = 1f,
        timestamp = index.toLong(),
        isPaused = false
    )

    @Test
    fun trimsPresentationRouteFromBothEnds() {
        val points = (0..5).map(::point)
        val trimmed = trimGpsPointsForExport(points, trimMeters = 200.0) { _, _ -> 100.0 }

        assertEquals(listOf(points[2], points[3]), trimmed)
    }

    @Test
    fun shortRouteIsHiddenWhenTrimOnAndPreservedWhenTrimOff() {
        val points = listOf(point(0), point(1), point(2)) // 200 m <= 400 m

        val hidden = trimGpsPointsWithOutcome(points, trimMeters = 200.0) { _, _ -> 100.0 }
        assertEquals(emptyList<GPSPointEntity>(), hidden.points)
        assertEquals(true, hidden.hiddenTooShortToTrim)
        assertEquals(emptyList<GPSPointEntity>(), trimGpsPointsForExport(points, trimMeters = 200.0) { _, _ -> 100.0 })

        // Trim off preserves the route verbatim
        val untrimmed = trimGpsPointsWithOutcome(points, trimMeters = 0.0) { _, _ -> 100.0 }
        assertEquals(points, untrimmed.points)
        assertEquals(false, untrimmed.hiddenTooShortToTrim)

        // Exact 400 m boundary is hidden when trim is 200 m
        val exactly400 = (0..4).map(::point)
        assertEquals(true, trimGpsPointsWithOutcome(exactly400, trimMeters = 200.0) { _, _ -> 100.0 }.hiddenTooShortToTrim)

        // Above 400 m trims both ends cleanly
        val above400 = (0..5).map(::point)
        val ok = trimGpsPointsWithOutcome(above400, trimMeters = 200.0) { _, _ -> 100.0 }
        assertEquals(false, ok.hiddenTooShortToTrim)
        assertEquals(listOf(above400[2], above400[3]), ok.points)
    }

    @Test
    fun staticMapDimensionsPreserveStoryRatioWithinApiLimit() {
        assertEquals(Pair(360, 640), staticMapRequestDimensions(9, 16))
        assertEquals(Pair(640, 640), staticMapRequestDimensions(1, 1))
    }
}
