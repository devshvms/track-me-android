package `in`.shvms.trackme.ui.history

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryWeekTest {
    private fun group(ride: String, now: String, zone: ZoneId = ZoneId.of("Asia/Kolkata")): TimeGroup {
        fun instant(value: String) = LocalDateTime.parse(value).atZone(zone).toInstant().toEpochMilli()
        return HistoryViewModel.getTimeGroupForRide(instant(ride), instant(now), zone)
    }

    @Test fun sundayBeforeLocalMondayIsOutsideThisWeek() {
        val now = "2026-12-26T07:00"
        assertEquals(TimeGroup.THIS_MONTH, group("2026-12-20T23:59", now))
        assertEquals(TimeGroup.THIS_WEEK, group("2026-12-21T00:00", now))
        assertEquals(TimeGroup.THIS_WEEK, group("2026-12-21T00:00", "2026-12-27T23:59"))
        assertEquals(TimeGroup.THIS_MONTH, group("2026-12-28T00:00", now))
    }

    @Test fun weekCanSpanTwoYears() {
        val now = "2027-01-03T12:00"
        assertEquals(TimeGroup.THIS_WEEK, group("2026-12-28T00:00", now))
        assertEquals(TimeGroup.EARLIER, group("2026-12-27T23:59", now))
    }

    @Test fun dayLabelsTakePriorityEvenAcrossMondayAndDaylightSaving() {
        val zone = ZoneId.of("America/New_York")
        val now = "2026-03-09T00:05"
        assertEquals(TimeGroup.YESTERDAY, group("2026-03-08T00:01", now, zone))
        assertEquals(TimeGroup.TODAY, group("2026-03-09T00:00", now, zone))
    }
}
