package `in`.shvms.trackme.domain.qa

import `in`.shvms.trackme.data.local.achievementFacts
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.ui.onboarding.sampleRideWithMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK-441 / SCOPE_1.9.6 §4: the synthetic 1 h and 8 h performance rides. */
class QaFixtureRidesTest {
    private val start = 1_766_000_000_000L

    @Test
    fun `the rides are 1 Hz traces of one and eight hours`() {
        for ((length, points) in listOf(QaFixtureRides.Length.ONE_HOUR to 3_601, QaFixtureRides.Length.EIGHT_HOURS to 28_801)) {
            val fixture = QaFixtureRides.build(length, start)
            assertEquals(points, fixture.points.size)
            assertTrue(fixture.points.zipWithNext().all { (a, b) -> b.timestamp - a.timestamp == 1_000L })
            assertEquals(start + length.hours * 3_600_000L, fixture.ride.endTime)
            assertEquals(points, fixture.ride.postRideCalculation!!.rawPointCount)
        }
    }

    @Test
    fun `the same length and start always give the same ride`() {
        assertEquals(
            QaFixtureRides.build(QaFixtureRides.Length.ONE_HOUR, start),
            QaFixtureRides.build(QaFixtureRides.Length.ONE_HOUR, start),
        )
    }

    @Test
    fun `the trace carries the load the chart and map are measured on`() {
        val fixture = QaFixtureRides.build(QaFixtureRides.Length.EIGHT_HOURS, start)
        val calc = fixture.ride.postRideCalculation!!
        // An auto-pause every 20 minutes: 23 two-minute stops in 8 h, each one a chart strip.
        val paused = fixture.points.filter { it.isPaused }
        assertEquals(23 * 120, paused.size)
        assertTrue(paused.all { it.pauseOrigin == PauseOrigin.AUTO && it.speed == 0f })
        assertEquals(paused.size * 1_000L, calc.pauseDuration)
        assertTrue("realistic cycling speed", calc.avgSpeed in 5f..8f)
        assertTrue(calc.maxSpeed > calc.avgSpeed)
        val altitudes = fixture.points.map { it.altitude }
        assertTrue("altitude varies", altitudes.max() - altitudes.min() > 50.0)
        assertTrue(fixture.points.all { it.latitude in 12.0..14.0 && it.longitude in 77.0..78.5 })
    }

    @Test
    fun `a fixture is a local sample that never earns or syncs`() {
        val ride = sampleRideWithMetadata(QaFixtureRides.build(QaFixtureRides.Length.ONE_HOUR, start))
        assertEquals(RideSource.QA_FIXTURE, ride.source)
        assertTrue("samples are never synced", ride.isSample)
        assertFalse(RideSource.earnsProgress(ride.source))
        assertFalse("out of stats and the dashboard", ride.qualifiesForStats)
        assertFalse("out of awards", achievementFacts(ride).isEligible)
        assertEquals(QaFixtureRides.SOURCE_INFO, ride.sourceInfo)
    }
}
