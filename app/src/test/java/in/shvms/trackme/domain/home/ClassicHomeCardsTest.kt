package `in`.shvms.trackme.domain.home

import `in`.shvms.trackme.domain.gamification.GamificationLedger
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** TASK-470 (SCOPE_1.9.8 §6): Classic Home card order, This week ring, and Moving level summary. */
class ClassicHomeCardsTest {
    private val mondayEpochDay = LocalDate.of(2026, 12, 21).toEpochDay()

    private fun derive(
        minutes: Int = 164,
        trips: Int = 2,
        goal: Int = 3,
        hasLastTrip: Boolean = true,
        recapReady: Boolean = false,
        liveRideOn: Boolean = false,
        imperial: Boolean = false,
        locale: Locale = Locale.US,
    ): ClassicHomeCards {
        val summary = HomeDashboardSummary(
            currentWeek = WeeklyBucket(
                weekStartEpochDay = mondayEpochDay,
                activityCount = trips,
                distanceMeters = 24_640.0,
                activeDurationMillis = (60L + 42L) * 60_000L,
                distanceByPersona = emptyList(),
            ),
            lifetimeActivityCount = if (hasLastTrip) 3 else 0,
            lifetimeDistanceMeters = 24_640.0,
            lifetimeActiveDurationMillis = minutes.toLong() * 60_000L,
            gamificationActivityCount = if (hasLastTrip) 3 else 0,
            gamificationActiveDurationMillis = minutes.toLong() * 60_000L,
            levelAchievements = GamificationLedger.derive(emptyList()),
            displayStreakWeeks = 2,
            latestActivity = if (hasLastTrip) {
                RecentActivity(
                    localId = 7L,
                    persona = RidePersona.CYCLING,
                    startedAtEpochMillis = 1_766_300_000_000L,
                    distanceMeters = 12_400.0,
                    activeDurationMillis = 36 * 60_000L,
                    avgSpeedMps = 5.7,
                    hasRoute = true,
                )
            } else null,
            weeklyBuckets = emptyList(),
            personaCounts = emptyList(),
            insight = null,
        )
        return ClassicHomeCards.derive(
            summary = summary,
            weekGoal = goal,
            hasLastTrip = hasLastTrip,
            recapReady = recapReady,
            liveRideOn = liveRideOn,
            imperial = imperial,
            locale = locale,
        )
    }

    @Test
    fun `cards follow canvas order and flag gates`() {
        assertEquals(
            listOf(
                ClassicHomeCard.THIS_WEEK,
                ClassicHomeCard.LEVEL,
                ClassicHomeCard.LAST_TRIP,
                ClassicHomeCard.LIVE_SHARE_AND_GROUPS,
            ),
            derive().order,
        )
        assertEquals(
            listOf(
                ClassicHomeCard.THIS_WEEK,
                ClassicHomeCard.LEVEL,
                ClassicHomeCard.LAST_TRIP,
                ClassicHomeCard.RECAP,
                ClassicHomeCard.LIVE_RIDE,
            ),
            derive(recapReady = true, liveRideOn = true).order,
        )
        assertEquals(
            listOf(
                ClassicHomeCard.THIS_WEEK,
                ClassicHomeCard.LEVEL,
                ClassicHomeCard.LIVE_SHARE_AND_GROUPS,
            ),
            derive(hasLastTrip = false).order,
        )
    }

    @Test
    fun `live ride off retains legacy Live Share and Groups cards`() {
        val order = derive(liveRideOn = false).order
        assertTrue(ClassicHomeCard.LIVE_SHARE_AND_GROUPS in order)
        assertFalse(ClassicHomeCard.LIVE_RIDE in order)
    }

    @Test
    fun `this week formats ring fraction, distance units, and Monday-Sunday date range`() {
        val en = derive()
        assertEquals("2/3", en.thisWeek.ringText)
        assertEquals(2f / 3f, en.thisWeek.ringFraction, 0.0001f)
        assertEquals(2, en.thisWeek.trips)
        assertTrue(en.thisWeek.distanceFormatted.contains("km"))
        assertTrue("21", en.thisWeek.dateRange.contains("21"))
        assertTrue("27", en.thisWeek.dateRange.contains("27"))
        assertTrue(en.thisWeek.dateRange.contains("Dec"))

        assertEquals(1f, derive(trips = 5).thisWeek.ringFraction, 0.0001f)
        assertTrue(derive(imperial = true).thisWeek.distanceFormatted.contains("mi"))
        assertFalse(derive(locale = Locale.GERMAN).thisWeek.dateRange.contains("Dec"))
    }

    @Test
    fun `level summary exposes current, next, formatted minutes, and clears next at top`() {
        val moving = derive(minutes = 164)
        assertEquals("level_2", moving.level.currentLevelId)
        assertEquals("level_3", moving.level.nextLevelId)
        assertEquals("164 / 600", moving.level.minutesLabel)
        assertEquals((164f - 120f) / (600f - 120f), moving.level.fraction, 0.0001f)

        val top = derive(minutes = 9_450)
        assertEquals("level_6", top.level.currentLevelId)
        assertNull(top.level.nextLevelId)
        assertEquals("9,450", top.level.minutesLabel)
        assertEquals(1f, top.level.fraction, 0.0001f)
    }
}
