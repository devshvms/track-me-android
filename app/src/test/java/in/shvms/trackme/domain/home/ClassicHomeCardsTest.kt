package `in`.shvms.trackme.domain.home

import android.app.Application
import `in`.shvms.trackme.domain.gamification.GamificationLedger
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

/** TASK-470 (SCOPE_1.9.8 §6): Classic Home card order, This week ring, locale dates, and Moving level summary. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ClassicHomeCardsTest {
    private val mondayEpochDay = LocalDate.of(2026, 12, 21).toEpochDay()
    private val tuesdayIn2026Millis = LocalDate.of(2026, 12, 22).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun derive(
        minutes: Int = 164,
        trips: Int = 2,
        goal: Int = 3,
        hasLastTrip: Boolean = true,
        recapReady: Boolean = false,
        liveRideOn: Boolean = false,
        imperial: Boolean = false,
        locale: Locale = Locale.US,
        weekStartEpochDay: Long = mondayEpochDay,
        lastTripMillis: Long = tuesdayIn2026Millis,
        referenceYear: Int = 2026,
    ): ClassicHomeCards {
        val summary = HomeDashboardSummary(
            currentWeek = WeeklyBucket(
                weekStartEpochDay = weekStartEpochDay,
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
                    startedAtEpochMillis = lastTripMillis,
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
            zoneId = ZoneOffset.UTC,
            referenceYear = referenceYear,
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
    fun `this week and last trip share phone locale skeleton and omit current year`() {
        val enUs = derive(locale = Locale.US)
        assertEquals("2/3", enUs.thisWeek.ringText)
        assertEquals(2f / 3f, enUs.thisWeek.ringFraction, 0.0001f)
        assertEquals(2, enUs.thisWeek.trips)
        assertTrue(enUs.thisWeek.distanceFormatted.contains("km"))
        assertTrue("21 in ${enUs.thisWeek.dateRange}", enUs.thisWeek.dateRange.contains("21"))
        assertTrue("27 in ${enUs.thisWeek.dateRange}", enUs.thisWeek.dateRange.contains("27"))
        assertFalse("current year omitted in ${enUs.thisWeek.dateRange}", enUs.thisWeek.dateRange.contains("2026"))

        val tripDate = enUs.lastTripDate!!
        assertTrue("22 in $tripDate", tripDate.contains("22"))
        assertTrue("Dec in $tripDate", tripDate.contains("Dec"))
        assertFalse("current year omitted in $tripDate", tripDate.contains("2026"))

        assertEquals(1f, derive(trips = 5).thisWeek.ringFraction, 0.0001f)
        assertTrue(derive(imperial = true).thisWeek.distanceFormatted.contains("mi"))

        val allLocales = listOf(
            Locale.ENGLISH,
            Locale.forLanguageTag("es"),
            Locale.FRENCH,
            Locale.GERMAN,
            Locale.forLanguageTag("hi"),
            Locale.JAPANESE,
            Locale.SIMPLIFIED_CHINESE,
        )
        for (loc in allLocales) {
            val model = derive(locale = loc)
            assertFalse("${loc.language} week blank", model.thisWeek.dateRange.isBlank())
            assertNotNull(model.lastTripDate)
            assertFalse("${loc.language} trip blank", model.lastTripDate!!.isBlank())
            assertFalse("${loc.language} omits current year", model.thisWeek.dateRange.contains("2026"))
            assertFalse("${loc.language} trip omits current year", model.lastTripDate!!.contains("2026"))
        }
        assertFalse(derive(locale = Locale.GERMAN).thisWeek.dateRange.contains("Dec"))
        assertFalse(derive(locale = Locale.GERMAN).lastTripDate!!.contains("Dec"))
    }

    @Test
    fun `year appears only when week or last trip falls outside current year`() {
        val prevYearTripMillis = LocalDate.of(2025, 12, 22).atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val crossYearMonday = LocalDate.of(2026, 12, 28).toEpochDay()

        val pastTrip = derive(lastTripMillis = prevYearTripMillis, referenceYear = 2026)
        assertTrue("2025 included in ${pastTrip.lastTripDate}", pastTrip.lastTripDate!!.contains("2025"))
        assertFalse("2026 week stays yearless: ${pastTrip.thisWeek.dateRange}", pastTrip.thisWeek.dateRange.contains("2026"))

        val crossYear = derive(weekStartEpochDay = crossYearMonday, referenceYear = 2026)
        assertTrue("cross-year includes 2027 in ${crossYear.thisWeek.dateRange}", crossYear.thisWeek.dateRange.contains("2027"))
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
