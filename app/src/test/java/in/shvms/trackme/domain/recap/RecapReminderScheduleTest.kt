package `in`.shvms.trackme.domain.recap

import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `notification titles format cleanly across all 7 languages without placeholders or grouped years`() {
        val weekWindow = RecapWindowSelector.weekWindow(LocalDate.of(2026, 12, 14), utc)
        val monthWindow = RecapWindowSelector.monthWindow(LocalDate.of(2026, 12, 1), utc)
        val yearWindow = RecapWindowSelector.yearWindow(2026, utc)

        for (code in SUPPORTED_LANGUAGE_CODES) {
            val strings = getAppStrings(code)
            val locale = RecapPlaceResolver.localeForAppLanguage(code)
            val weekTitle = RecapReminderSchedule.formatNotificationTitle(weekWindow, strings, locale)
            val monthTitle = RecapReminderSchedule.formatNotificationTitle(monthWindow, strings, locale)
            val yearTitle = RecapReminderSchedule.formatNotificationTitle(yearWindow, strings, locale)

            for (title in listOf(weekTitle, monthTitle, yearTitle)) {
                assertTrue("Blank title for $code: $title", title.isNotBlank())
                assertFalse("Unresolved placeholder for $code: $title", title.contains("%1\$s") || title.contains("%s") || title.contains("%d"))
            }
            assertTrue("Year title missing 2026 for $code: $yearTitle", yearTitle.contains("2026"))
            assertFalse("Year title grouped for $code: $yearTitle", yearTitle.contains("2,026") || yearTitle.contains("2.026"))
        }
    }

    @Test
    fun `notification titles match approved copy for each language`() {
        val weekWindow = RecapWindowSelector.weekWindow(LocalDate.of(2026, 12, 14), utc)
        val monthWindow = RecapWindowSelector.monthWindow(LocalDate.of(2026, 12, 1), utc)
        val yearWindow = RecapWindowSelector.yearWindow(2026, utc)

        fun title(code: String, window: RecapWindow): String =
            RecapReminderSchedule.formatNotificationTitle(
                window,
                getAppStrings(code),
                RecapPlaceResolver.localeForAppLanguage(code),
            )

        assertEquals("Your weekly recap is ready", title("en", weekWindow))
        assertEquals("Your December recap is ready", title("en", monthWindow))
        assertEquals("Your 2026 recap is ready", title("en", yearWindow))

        assertEquals("先週のリキャップ動画ができました", title("ja", weekWindow))
        assertEquals("2026年のリキャップ動画ができました", title("ja", yearWindow))

        assertEquals("Dein Wochenrückblick ist fertig", title("de", weekWindow))
        assertEquals("Dein Dezember-Rückblick ist fertig", title("de", monthWindow))
        assertEquals("Dein Rückblick 2026 ist fertig", title("de", yearWindow))

        assertEquals("Votre récap mensuel est prêt : décembre", title("fr", monthWindow))
        assertEquals("Votre récap 2026 est prêt", title("fr", yearWindow))

        assertEquals("Tu resumen semanal está listo", title("es", weekWindow))
        assertEquals("Tu resumen de 2026 está listo", title("es", yearWindow))

        assertEquals("आपका साप्ताहिक रीकैप तैयार है", title("hi", weekWindow))
        assertEquals("आपका 2026 का रीकैप तैयार है", title("hi", yearWindow))

        assertEquals("你的每周回顾已准备好", title("zh", weekWindow))
        assertEquals("你的2026年回顾已准备好", title("zh", yearWindow))
    }
}
