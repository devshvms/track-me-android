package `in`.shvms.trackme.domain.recap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Expected numbers come from running the prototype's own `buildTimeline` maths
 * (`.ai/context/recap-video/prototype/index.html`) on the same km lists, so the app cuts the
 * video the prototype shows.
 */
class RecapTimelineTest {
    private fun trips(vararg km: Double) = km.mapIndexed { i, k -> RecapTimeline.TripInput(km = k, rank = i) }

    @Test
    fun `a ten trip month matches the prototype, with the last overview dropped`() {
        val plan = RecapTimeline.plan(trips(4.6, 141.0, 36.2, 54.0, 3.0, 324.0, 159.0, 246.0, 130.0, 3.7))

        assertEquals(1.0, plan.speedScale, 1e-9)
        assertEquals(listOf(2, 5), plan.overviews.map { it.afterTripIndex })
        assertEquals(43.561428, plan.outroStart, 1e-6)
        assertEquals(48.561428, plan.durationSeconds, 1e-6)
        assertTrue(plan.countedOnly.isEmpty())
    }

    @Test
    fun `a twelve trip year drops every overview and speeds up to land on 50 s`() {
        val plan = RecapTimeline.plan(trips(500.0, 400.0, 350.0, 300.0, 250.0, 200.0, 180.0, 160.0, 150.0, 140.0, 130.0, 120.0))

        assertTrue(plan.overviews.isEmpty())
        assertEquals(0.860953, plan.speedScale, 1e-6)
        assertEquals(50.0, plan.durationSeconds, 1e-6)
    }

    @Test
    fun `a three trip week has no overview after its last trip`() {
        val plan = RecapTimeline.plan(trips(20.0, 5.0, 40.0))

        assertTrue(plan.overviews.isEmpty())
        assertEquals(17.246699, plan.durationSeconds, 1e-6)
    }

    @Test
    fun `the first trip starts drawing with no fly-in, right after the intro`() {
        val plan = RecapTimeline.plan(trips(20.0, 5.0))

        assertEquals(RecapTimeline.INTRO_SECONDS, plan.trips[0].flyStart, 1e-9)
        assertEquals(plan.trips[0].flyStart, plan.trips[0].drawStart, 1e-9)
        // A short trip is a city route card: 0.9 s fly, 1.6 s draw, 0.7 s hold.
        val card = plan.trips[1]
        assertEquals(0.9, card.drawStart - card.flyStart, 1e-9)
        assertEquals(1.6, card.drawEnd - card.drawStart, 1e-9)
        assertEquals(0.7, card.holdEnd - card.drawEnd, 1e-9)
    }

    @Test
    fun `when 55 percent speed is not enough, only the top trips are drawn`() {
        // 20 long trips need ~86.7 s of shots; at 55% that is still over the 42.4 s budget.
        val input = List(20) { i -> RecapTimeline.TripInput(km = 500.0, rank = i) }
        val plan = RecapTimeline.plan(input)

        assertEquals(17, plan.trips.size)
        assertEquals(listOf(17, 18, 19), plan.countedOnly)
        assertTrue(plan.speedScale >= RecapTimeline.MIN_SPEED_SCALE)
        assertEquals(50.0, plan.durationSeconds, 1e-6)
    }

    @Test
    fun `dropped trips are chosen by rank, and the drawn ones keep their order in time`() {
        val input = List(20) { i -> RecapTimeline.TripInput(km = 500.0, rank = 19 - i) }
        val plan = RecapTimeline.plan(input)

        assertEquals(listOf(0, 1, 2), plan.countedOnly)
        assertEquals((3 until 20).toList(), plan.trips.map { it.tripIndex })
    }

    @Test
    fun `no plan is ever longer than 50 s`() {
        for (n in 1..14) {
            val plan = RecapTimeline.plan(List(n) { i -> RecapTimeline.TripInput(km = 1_000.0, rank = i) })
            assertTrue("n=$n gave ${plan.durationSeconds}", plan.durationSeconds <= 50.0 + 1e-9)
        }
    }
}
