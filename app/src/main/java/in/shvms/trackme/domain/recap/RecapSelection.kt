package `in`.shvms.trackme.domain.recap

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.domain.model.RidePersona
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters

/**
 * SCOPE_1.9.8 §13 Recap periods, caps, and UTM campaign tags.
 */
enum class RecapPeriod(
    val key: String,
    val maxTrips: Int,
    val utmCampaign: String,
) {
    WEEK("week", 7, "recap_week"),
    MONTH("month", 10, "recap_month"),
    YEAR("year", 12, "recap_year"),
}

data class RecapWindow(
    val period: RecapPeriod,
    val periodKey: String,
    val startMillis: Long,
    val endMillis: Long,
    val year: Int,
    val monthValue: Int?,
    val isoWeek: Int?,
)

/**
 * Pure window calculation for Week (Mon–Sun), Month (1st–end), and Year ("My 2026" from launch
 * until Jan 31, then every Dec 31), matching SCOPE_1.9.8 §13 and iOS RecapWindows.
 */
object RecapWindowSelector {
    const val MIN_TRIPS = 2
    const val MIN_TOTAL_KM = 5.0
    const val LAUNCH_YEAR = 2026
    const val WEEK_READY_HOUR_LOCAL = 9

    fun isEligible(tripCount: Int, totalKm: Double): Boolean =
        tripCount >= MIN_TRIPS && totalKm >= MIN_TOTAL_KM

    /**
     * Returns the newest recap window of [period] that is ready at [nowMillis], or `null` when
     * the seasonal year recap is out of season (Feb 1 – Dec 30 of non-launch years):
     * - [RecapPeriod.WEEK]: last completed Mon–Sun week once Monday 09:00 local has passed;
     *   before Monday 09:00, the week prior to that. Never the unfinished current week.
     * - [RecapPeriod.MONTH]: last completed calendar month, ready from the 1st. Never unfinished.
     * - [RecapPeriod.YEAR]: previous year throughout January (1–31 Jan); current year on Dec 31
     *   and throughout December of [LAUNCH_YEAR] (2026). `null` otherwise.
     */
    fun latestReady(
        period: RecapPeriod,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): RecapWindow? {
        val localDate = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        return when (period) {
            RecapPeriod.WEEK -> {
                val thisMonday = localDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val readyAtMillis = thisMonday.atTime(WEEK_READY_HOUR_LOCAL, 0)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
                val weeksBack = if (nowMillis >= readyAtMillis) 1L else 2L
                weekWindow(thisMonday.minusWeeks(weeksBack), zoneId)
            }
            RecapPeriod.MONTH -> {
                val thisMonthStart = localDate.withDayOfMonth(1)
                monthWindow(thisMonthStart.minusMonths(1), zoneId)
            }
            RecapPeriod.YEAR -> {
                val targetYear = when {
                    localDate.monthValue == 1 -> localDate.year - 1
                    localDate.monthValue == 12 &&
                        (localDate.dayOfMonth == 31 || localDate.year == LAUNCH_YEAR) -> localDate.year
                    else -> null
                }
                targetYear?.let { yearWindow(it, zoneId) }
            }
        }
    }

    /** Convenience wrapper returning [latestReady] as a 0- or 1-element list. */
    fun candidateWindows(
        period: RecapPeriod,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<RecapWindow> = listOfNotNull(latestReady(period, nowMillis, zoneId))

    /** Returns the completed period window that a scheduled notification announces, or `null`. */
    fun completedNotificationWindow(
        period: RecapPeriod,
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): RecapWindow? = latestReady(period, nowMillis, zoneId)

    internal fun weekWindow(monday: LocalDate, zoneId: ZoneId): RecapWindow {
        val start = monday.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val end = monday.plusWeeks(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
        val isoWeek = monday.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        val isoYear = monday.get(IsoFields.WEEK_BASED_YEAR)
        return RecapWindow(
            period = RecapPeriod.WEEK,
            periodKey = "%04d-W%02d".format(isoYear, isoWeek),
            startMillis = start,
            endMillis = end,
            year = monday.year,
            monthValue = monday.monthValue,
            isoWeek = isoWeek,
        )
    }

    internal fun monthWindow(firstOfMonth: LocalDate, zoneId: ZoneId): RecapWindow {
        val start = firstOfMonth.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val end = firstOfMonth.plusMonths(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
        return RecapWindow(
            period = RecapPeriod.MONTH,
            periodKey = "%04d-%02d".format(firstOfMonth.year, firstOfMonth.monthValue),
            startMillis = start,
            endMillis = end,
            year = firstOfMonth.year,
            monthValue = firstOfMonth.monthValue,
            isoWeek = null,
        )
    }

    internal fun yearWindow(year: Int, zoneId: ZoneId): RecapWindow {
        val first = LocalDate.of(year, 1, 1)
        val start = first.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val end = first.plusYears(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
        return RecapWindow(
            period = RecapPeriod.YEAR,
            periodKey = year.toString(),
            startMillis = start,
            endMillis = end,
            year = year,
            monthValue = null,
            isoWeek = null,
        )
    }
}

data class RecapTripCandidate(
    val rideId: Long,
    val startTimeMillis: Long,
    val distanceKm: Double,
    val persona: RidePersona,
    val points: List<GPSPointEntity>,
)

data class RecapSelectedTrip(
    val candidate: RecapTripCandidate,
    /** 0 = most important for RecapTimeline fallback trimming. */
    val importanceRank: Int,
)

data class RecapSelectionResult(
    val window: RecapWindow,
    val selected: List<RecapSelectedTrip>,
    val totalTripCount: Int,
    val totalKm: Double,
    val omittedCount: Int,
    val personaCounts: Map<RidePersona, Int>,
    val isEligible: Boolean,
)

/**
 * Selects up to [RecapPeriod.maxTrips] trips from [candidates] in [window]:
 * "Choose the longest and the most varied. The rest count in the totals ('+3 more trips')."
 */
object RecapTripSelector {
    fun select(
        window: RecapWindow,
        candidates: List<RecapTripCandidate>,
    ): RecapSelectionResult {
        val inWindow = candidates.filter {
            it.startTimeMillis in window.startMillis..window.endMillis && it.distanceKm > 0.0
        }
        val totalCount = inWindow.size
        val totalKm = inWindow.sumOf { it.distanceKm }
        val eligible = RecapWindowSelector.isEligible(totalCount, totalKm)
        val personaCounts = inWindow.groupingBy { it.persona }.eachCount()

        if (!eligible) {
            return RecapSelectionResult(
                window = window,
                selected = emptyList(),
                totalTripCount = totalCount,
                totalKm = totalKm,
                omittedCount = totalCount,
                personaCounts = personaCounts,
                isEligible = false,
            )
        }

        val cap = window.period.maxTrips
        val byDistanceDesc = inWindow.sortedWith(
            compareByDescending<RecapTripCandidate> { it.distanceKm }.thenBy { it.startTimeMillis }
        )

        // 1. Ensure persona variety: pick the longest trip for each distinct persona present.
        val chosenIds = LinkedHashSet<Long>(cap)
        val diverseLeaders = linkedMapOf<RidePersona, RecapTripCandidate>()
        for (c in byDistanceDesc) {
            if (c.persona !in diverseLeaders) {
                diverseLeaders[c.persona] = c
            }
        }
        for (leader in diverseLeaders.values.sortedByDescending { it.distanceKm }) {
            if (chosenIds.size < cap) chosenIds.add(leader.rideId)
        }

        // 2. Fill remaining cap slots with the longest remaining trips.
        for (c in byDistanceDesc) {
            if (chosenIds.size >= cap) break
            chosenIds.add(c.rideId)
        }

        val chosenChronological = inWindow
            .filter { it.rideId in chosenIds }
            .sortedBy { it.startTimeMillis }

        // Importance rank: persona leaders first (by distance desc), then remaining by distance desc.
        val leaderIds = diverseLeaders.values.map { it.rideId }.toSet()
        val rankedOrder = chosenChronological.sortedWith(
            compareByDescending<RecapTripCandidate> { it.rideId in leaderIds }
                .thenByDescending { it.distanceKm }
                .thenBy { it.startTimeMillis }
        )
        val rankById = rankedOrder.mapIndexed { idx, c -> c.rideId to idx }.toMap()

        return RecapSelectionResult(
            window = window,
            selected = chosenChronological.map { c ->
                RecapSelectedTrip(candidate = c, importanceRank = rankById.getValue(c.rideId))
            },
            totalTripCount = totalCount,
            totalKm = totalKm,
            omittedCount = (totalCount - chosenChronological.size).coerceAtLeast(0),
            personaCounts = personaCounts,
            isEligible = true,
        )
    }
}
