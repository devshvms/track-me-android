package `in`.shvms.trackme.domain.home

import android.icu.text.DateIntervalFormat
import android.icu.util.DateInterval
import android.icu.util.TimeZone as IcuTimeZone
import android.icu.util.ULocale
import android.text.format.DateFormat as AndroidDateFormat
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.gamification.GamificationEngine
import `in`.shvms.trackme.domain.gamification.toGamificationFacts
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class ClassicHomeCard {
    THIS_WEEK,
    LEVEL,
    LAST_TRIP,
    RECAP,
    LIVE_RIDE,
    LIVE_SHARE_AND_GROUPS,
}

data class ClassicThisWeek(
    val dateRange: String,
    val ringText: String,
    val ringFraction: Float,
    val trips: Int,
    val goal: Int,
    val activeDurationMillis: Long,
    val distanceFormatted: String,
)

data class ClassicLevelSummary(
    val currentLevelId: String,
    val nextLevelId: String?,
    val currentMinutes: Long,
    val nextThresholdMinutes: Long?,
    val minutesLabel: String,
    val fraction: Float,
)

data class ClassicHomeCards(
    val order: List<ClassicHomeCard>,
    val thisWeek: ClassicThisWeek,
    val level: ClassicLevelSummary,
    val lastTripDate: String? = null,
) {
    companion object {
        fun order(
            hasLastTrip: Boolean,
            recapReady: Boolean,
            liveRideOn: Boolean,
        ): List<ClassicHomeCard> = buildList {
            add(ClassicHomeCard.THIS_WEEK)
            add(ClassicHomeCard.LEVEL)
            if (hasLastTrip) add(ClassicHomeCard.LAST_TRIP)
            if (recapReady) add(ClassicHomeCard.RECAP)
            add(if (liveRideOn) ClassicHomeCard.LIVE_RIDE else ClassicHomeCard.LIVE_SHARE_AND_GROUPS)
        }

        fun formatWeekDateRange(
            weekStartEpochDay: Long,
            locale: Locale = Locale.getDefault(),
            zoneId: ZoneId = ZoneId.systemDefault(),
            referenceYear: Int = LocalDate.now(zoneId).year,
        ): String {
            val start = LocalDate.ofEpochDay(weekStartEpochDay)
            val end = start.plusDays(6)
            val includeYear = start.year != referenceYear || end.year != referenceYear
            val skeleton = if (includeYear) "yEEEMMMd" else "EEEMMMd"
            val startMs = start.atTime(12, 0).atZone(zoneId).toInstant().toEpochMilli()
            val endMs = end.atTime(12, 0).atZone(zoneId).toInstant().toEpochMilli()
            return runCatching {
                DateIntervalFormat.getInstance(skeleton, ULocale.forLocale(locale)).apply {
                    timeZone = IcuTimeZone.getTimeZone(zoneId.id)
                }.format(DateInterval(startMs, endMs))
            }.getOrElse {
                val pattern = if (includeYear) "EEE d MMM y" else "EEE d MMM"
                val fmt = DateTimeFormatter.ofPattern(pattern, locale)
                "${start.format(fmt)} – ${end.format(fmt)}"
            }
        }

        fun formatTripDate(
            epochMillis: Long,
            locale: Locale = Locale.getDefault(),
            zoneId: ZoneId = ZoneId.systemDefault(),
            referenceYear: Int = LocalDate.now(zoneId).year,
        ): String {
            val tripDate = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()
            val includeYear = tripDate.year != referenceYear
            val skeleton = if (includeYear) "yEEEMMMd" else "EEEMMMd"
            val bestPattern = runCatching {
                AndroidDateFormat.getBestDateTimePattern(locale, skeleton)
            }.getOrElse {
                if (includeYear) "EEE, MMM d, y" else "EEE, MMM d"
            }
            return SimpleDateFormat(bestPattern, locale).apply {
                timeZone = TimeZone.getTimeZone(zoneId.id)
            }.format(Date(epochMillis))
        }

        fun derive(
            summary: HomeDashboardSummary,
            weekGoal: Int,
            hasLastTrip: Boolean,
            recapReady: Boolean,
            liveRideOn: Boolean,
            imperial: Boolean,
            locale: Locale = Locale.getDefault(),
            zoneId: ZoneId = ZoneId.systemDefault(),
            referenceYear: Int = LocalDate.now(zoneId).year,
        ): ClassicHomeCards {
            val safeGoal = weekGoal.coerceIn(1, 7)
            val trips = summary.currentWeek.activityCount.coerceAtLeast(0)
            val numbers = NumberFormat.getIntegerInstance(locale)

            val thisWeek = ClassicThisWeek(
                dateRange = formatWeekDateRange(
                    weekStartEpochDay = summary.currentWeek.weekStartEpochDay,
                    locale = locale,
                    zoneId = zoneId,
                    referenceYear = referenceYear,
                ),
                ringText = "${numbers.format(trips)}/${numbers.format(safeGoal)}",
                ringFraction = (trips.toFloat() / safeGoal.toFloat()).coerceIn(0f, 1f),
                trips = trips,
                goal = safeGoal,
                activeDurationMillis = summary.currentWeek.activeDurationMillis.coerceAtLeast(0L),
                distanceFormatted = UnitFormatter.rideDistance(summary.currentWeek.distanceMeters, imperial),
            )

            val snapshot = GamificationEngine.deriveSnapshot(summary.toGamificationFacts())
            val nextLevelId = snapshot.nextThresholdMinutes?.let { nextThreshold ->
                GamificationEngine.levels.firstOrNull { it.thresholdMinutes == nextThreshold }?.id
            }
            val minutesLabel = snapshot.nextThresholdMinutes?.let { nextThreshold ->
                "${numbers.format(snapshot.currentMinutes)} / ${numbers.format(nextThreshold)}"
            } ?: numbers.format(snapshot.currentMinutes)
            val fraction = if (snapshot.progressDenominatorMinutes > 0L) {
                (snapshot.progressNumeratorMinutes.toFloat() / snapshot.progressDenominatorMinutes.toFloat())
                    .coerceIn(0f, 1f)
            } else {
                1f
            }

            val level = ClassicLevelSummary(
                currentLevelId = snapshot.currentLevelId,
                nextLevelId = nextLevelId,
                currentMinutes = snapshot.currentMinutes,
                nextThresholdMinutes = snapshot.nextThresholdMinutes,
                minutesLabel = minutesLabel,
                fraction = fraction,
            )

            val lastTripDate = summary.latestActivity?.let { recent ->
                formatTripDate(
                    epochMillis = recent.startedAtEpochMillis,
                    locale = locale,
                    zoneId = zoneId,
                    referenceYear = referenceYear,
                )
            }

            return ClassicHomeCards(
                order = order(
                    hasLastTrip = hasLastTrip,
                    recapReady = recapReady,
                    liveRideOn = liveRideOn,
                ),
                thisWeek = thisWeek,
                level = level,
                lastTripDate = lastTripDate,
            )
        }
    }
}
