package `in`.shvms.trackme.domain.recap

import `in`.shvms.trackme.domain.model.RidePersona
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `year window targets previous year during January`() {
        val jan15 = ZonedDateTime.of(2027, 1, 15, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val janWindows = RecapWindowSelector.candidateWindows(RecapPeriod.YEAR, jan15, utc)
        assertEquals(2026, janWindows.first().year)

        val dec24 = ZonedDateTime.of(2026, 12, 24, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val decWindows = RecapWindowSelector.candidateWindows(RecapPeriod.YEAR, dec24, utc)
        assertEquals(2026, decWindows.first().year)
    }
}
