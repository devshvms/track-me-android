package `in`.shvms.trackme.domain.home

import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.gamification.GamificationEngine
import `in`.shvms.trackme.domain.gamification.toGamificationFacts
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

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

        fun formatWeekDateRange(weekStartEpochDay: Long, locale: Locale = Locale.getDefault()): String {
            val start = LocalDate.ofEpochDay(weekStartEpochDay)
            val end = start.plusDays(6)
            val startFmt = DateTimeFormatter.ofPattern(
                if (start.month == end.month) "EEE d" else "EEE d MMM",
                locale,
            )
            val endFmt = DateTimeFormatter.ofPattern("EEE d MMM", locale)
            return "${start.format(startFmt)} – ${end.format(endFmt)}"
        }

        fun derive(
            summary: HomeDashboardSummary,
            weekGoal: Int,
            hasLastTrip: Boolean,
            recapReady: Boolean,
            liveRideOn: Boolean,
            imperial: Boolean,
            locale: Locale = Locale.getDefault(),
        ): ClassicHomeCards {
            val safeGoal = weekGoal.coerceIn(1, 7)
            val trips = summary.currentWeek.activityCount.coerceAtLeast(0)
            val numbers = NumberFormat.getIntegerInstance(locale)

            val thisWeek = ClassicThisWeek(
                dateRange = formatWeekDateRange(summary.currentWeek.weekStartEpochDay, locale),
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

            return ClassicHomeCards(
                order = order(
                    hasLastTrip = hasLastTrip,
                    recapReady = recapReady,
                    liveRideOn = liveRideOn,
                ),
                thisWeek = thisWeek,
                level = level,
            )
        }
    }
}
