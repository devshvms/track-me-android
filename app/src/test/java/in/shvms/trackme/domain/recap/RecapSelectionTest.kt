package `in`.shvms.trackme.domain.recap

import `in`.shvms.trackme.domain.model.RidePersona
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecapSelectionTest {
    private val utc = ZoneOffset.UTC

    private fun candidate(
        id: Long,
        day: Int,
        km: Double,
        persona: RidePersona = RidePersona.CAR_DRIVE,
        month: Int = 12,
        year: Int = 2026,
    ) = RecapTripCandidate(
        rideId = id,
        startTimeMillis = ZonedDateTime.of(year, month, day, 10, 0, 0, 0, utc).toInstant().toEpochMilli(),
        distanceKm = km,
        persona = persona,
        points = emptyList(),
    )

    @Test
    fun `below 2 trips or below 5 km is ineligible`() {
        val decWindow = RecapWindowSelector.yearWindow(2026, utc)
        assertFalse(RecapTripSelector.select(decWindow, listOf(candidate(1, 5, 12.0))).isEligible)
        assertFalse(RecapTripSelector.select(decWindow, listOf(candidate(1, 5, 2.0), candidate(2, 6, 2.5))).isEligible)
        assertTrue(RecapTripSelector.select(decWindow, listOf(candidate(1, 5, 2.5), candidate(2, 6, 2.5))).isEligible)
    }

    @Test
    fun `caps selection to period limit preferring longest and persona variety in chronological order`() {
        val window = RecapWindowSelector.monthWindow(java.time.LocalDate.of(2026, 12, 1), utc)
        val candidates = (1..12).map { day ->
            val persona = when (day) {
                2 -> RidePersona.WALK // short but unique persona
                else -> RidePersona.CAR_DRIVE
            }
            val km = if (day == 2) 3.2 else (10.0 + day * 5.0)
            candidate(day.toLong(), day, km, persona)
        }
        val result = RecapTripSelector.select(window, candidates)
        assertTrue(result.isEligible)
        assertEquals(10, result.selected.size)
        assertEquals(12, result.totalTripCount)
        assertEquals(2, result.omittedCount)
        assertTrue("Unique WALK trip kept for variety", result.selected.any { it.candidate.rideId == 2L })
        val ids = result.selected.map { it.candidate.rideId }
        assertEquals(ids.sorted(), ids)
    }

    @Test
    fun `week window only offers last completed week and respects Monday 09_00 local`() {
        // Monday Dec 21 08:59 UTC -> still 2026-W50 (Dec 7..13), never W51 or unfinished W52.
        val mon859 = ZonedDateTime.of(2026, 12, 21, 8, 59, 0, 0, utc).toInstant().toEpochMilli()
        val beforeNine = RecapWindowSelector.latestReady(RecapPeriod.WEEK, mon859, utc)!!
        assertEquals("2026-W50", beforeNine.periodKey)

        // Monday Dec 21 09:00 UTC -> 2026-W51 (Dec 14..20).
        val mon900 = ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, utc).toInstant().toEpochMilli()
        val afterNine = RecapWindowSelector.latestReady(RecapPeriod.WEEK, mon900, utc)!!
        assertEquals("2026-W51", afterNine.periodKey)

        // Thursday Dec 24 -> still 2026-W51, never current unfinished W52.
        val thu = ZonedDateTime.of(2026, 12, 24, 19, 30, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals("2026-W51", RecapWindowSelector.latestReady(RecapPeriod.WEEK, thu, utc)?.periodKey)
    }

    @Test
    fun `month window only offers last completed calendar month`() {
        val dec24 = ZonedDateTime.of(2026, 12, 24, 19, 30, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals("2026-11", RecapWindowSelector.latestReady(RecapPeriod.MONTH, dec24, utc)?.periodKey)

        val jan1 = ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals("2026-12", RecapWindowSelector.latestReady(RecapPeriod.MONTH, jan1, utc)?.periodKey)
    }

    @Test
    fun `year window matches launch Dec 2026, Jan, and Dec 31 only`() {
        val dec24Launch = ZonedDateTime.of(2026, 12, 24, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals(2026, RecapWindowSelector.latestReady(RecapPeriod.YEAR, dec24Launch, utc)?.year)

        val jan15 = ZonedDateTime.of(2027, 1, 15, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals(2026, RecapWindowSelector.latestReady(RecapPeriod.YEAR, jan15, utc)?.year)

        val feb1 = ZonedDateTime.of(2027, 2, 1, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertNull(RecapWindowSelector.latestReady(RecapPeriod.YEAR, feb1, utc))

        val dec30NextYear = ZonedDateTime.of(2027, 12, 30, 23, 59, 0, 0, utc).toInstant().toEpochMilli()
        assertNull(RecapWindowSelector.latestReady(RecapPeriod.YEAR, dec30NextYear, utc))

        val dec31NextYear = ZonedDateTime.of(2027, 12, 31, 0, 0, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals(2027, RecapWindowSelector.latestReady(RecapPeriod.YEAR, dec31NextYear, utc)?.year)
    }
}
