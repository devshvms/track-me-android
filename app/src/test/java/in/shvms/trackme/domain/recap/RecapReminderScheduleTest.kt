package `in`.shvms.trackme.domain.recap

import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RecapReminderScheduleTest {
    private val utc = ZoneOffset.UTC

    @Test
    fun `weekly reminder fires Monday after 09_00 local when enabled and eligible`() {
        val mon8am = ZonedDateTime.of(2026, 12, 21, 8, 55, 0, 0, utc).toInstant().toEpochMilli()
        assertNull(
            RecapReminderSchedule.duePeriod(mon8am, utc, remindersEnabled = true, { null }, { true })
        )

        val mon9am = ZonedDateTime.of(2026, 12, 21, 9, 5, 0, 0, utc).toInstant().toEpochMilli()
        val due = RecapReminderSchedule.duePeriod(mon9am, utc, remindersEnabled = true, { null }, { true })
        assertNotNull(due)
        assertEquals(RecapPeriod.WEEK, due!!.period)
        assertEquals("2026-W51", due.periodKey)

        // Deduplicated once recorded
        assertNull(
            RecapReminderSchedule.duePeriod(mon9am, utc, remindersEnabled = true, { "2026-W51" }, { true })
        )
        // Disabled switch suppresses reminder
        assertNull(
            RecapReminderSchedule.duePeriod(mon9am, utc, remindersEnabled = false, { null }, { true })
        )
    }

    @Test
    fun `month and year reminders fire on the 1st and Jan or Dec 31`() {
        val jan1 = ZonedDateTime.of(2027, 1, 1, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val dueYear = RecapReminderSchedule.duePeriod(jan1, utc, true, { null }, { true })
        assertEquals(RecapPeriod.YEAR, dueYear?.period)
        assertEquals("2026", dueYear?.periodKey)

        val dueMonth = RecapReminderSchedule.duePeriod(
            jan1,
            utc,
            true,
            lastNotifiedKey = { if (it == RecapPeriod.YEAR) "2026" else null },
            isPeriodEligible = { true },
        )
        assertEquals(RecapPeriod.MONTH, dueMonth?.period)
        assertEquals("2026-12", dueMonth?.periodKey)
    }
}
