package `in`.shvms.trackme.domain.home

import `in`.shvms.trackme.data.local.dao.ClassicRecapRideRow
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class HomeRecapStatsTest {
    @Test fun factsUseOnlyReadyPeriodAndEligibleRides() {
        val zone = ZoneOffset.UTC
        fun day(d: String) = LocalDate.parse(d).atStartOfDay(zone).toInstant().toEpochMilli()
        val ride = ClassicRecapRideRow(day("2026-10-12"), day("2026-10-13"), false, false, 3000.0)
        val rows = listOf(ride, ride.copy(distance = 2200.0), ride.copy(isSample = true),
            ride.copy(pendingDelete = true), ride.copy(startTime = day("2026-09-01")))
        val now = day("2026-12-22")
        assertNull(ClassicRecapAvailability.readyStatsFromRows(false, rows, now, zone))
        val stats = ClassicRecapAvailability.readyStatsFromRows(true, rows, now, zone)!!
        assertEquals(HomeRecapStats(ClassicRecapPeriod.YEAR, day("2026-01-01"), 3, 8.2), stats)
        val month = ClassicRecapAvailability.readyStatsFromRows(true, rows, day("2026-11-30"), zone)
        assertEquals(HomeRecapStats(ClassicRecapPeriod.MONTH, day("2026-10-01"), 2, 5.2), month)
    }

    @Test fun unknownOrStaleCountryCountsAreOmitted() {
        val stats = HomeRecapStats(ClassicRecapPeriod.MONTH, 1L, 3, 20.0)
        val prepared = stats.copy(countries = 2)
        assertEquals(2, stats.withPreparedCountries(prepared).countries)
        for (other in listOf(null, prepared.copy(startMillis = 2), prepared.copy(trips = 4),
            prepared.copy(distanceKm = 21.0), prepared.copy(countries = 0),
            prepared.copy(period = ClassicRecapPeriod.WEEK))) {
            assertNull(stats.withPreparedCountries(other).countries)
        }
    }
}
