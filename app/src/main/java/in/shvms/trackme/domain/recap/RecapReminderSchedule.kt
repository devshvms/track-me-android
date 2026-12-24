package `in`.shvms.trackme.domain.recap

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * Pure schedule rules for local Recap ready notifications (SCOPE_1.9.8 §13):
 * - Week (Mon–Sun): Monday 09:00 local
 * - Month: The 1st, 09:00 local
 * - Year ("My 2026"): From launch until 31 Jan, then every 31 Dec, 09:00 local
 */
object RecapReminderSchedule {
    const val READY_HOUR_LOCAL = 9

    fun duePeriod(
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        remindersEnabled: Boolean,
        lastNotifiedKey: (RecapPeriod) -> String?,
        isPeriodEligible: (RecapWindow) -> Boolean,
    ): RecapWindow? {
        if (!remindersEnabled) return null
        val zoned = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        if (zoned.hour < READY_HOUR_LOCAL) return null

        // Highest milestone first: Year > Month > Week.
        val order = listOf(RecapPeriod.YEAR, RecapPeriod.MONTH, RecapPeriod.WEEK)
        for (period in order) {
            val isScheduleDay = when (period) {
                RecapPeriod.WEEK -> zoned.dayOfWeek == DayOfWeek.MONDAY
                RecapPeriod.MONTH -> zoned.dayOfMonth == 1
                RecapPeriod.YEAR -> zoned.monthValue == 1 || (zoned.monthValue == 12 && zoned.dayOfMonth == 31)
            }
            if (!isScheduleDay) continue
            val window = RecapWindowSelector.completedNotificationWindow(period, nowMillis, zoneId) ?: continue
            if (lastNotifiedKey(period) == window.periodKey) continue
            if (isPeriodEligible(window)) return window
        }
        return null
    }
}
