package `in`.shvms.trackme.domain.home

import `in`.shvms.trackme.data.local.dao.ClassicRecapRideRow
import `in`.shvms.trackme.data.local.dao.HistoryRideSummary
import `in`.shvms.trackme.domain.recap.PendingRecapRequest
import `in`.shvms.trackme.domain.recap.RecapPeriod
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

data class HomeRecapStats(
    val period: ClassicRecapPeriod,
    val startMillis: Long,
    val trips: Int,
    val distanceKm: Double,
    val countries: Int? = null,
) {
    // Only reuse the prepared video's aggregate for a matching window and totals.
    fun withPreparedCountries(prepared: HomeRecapStats?): HomeRecapStats {
        if (prepared == null || period != prepared.period || startMillis != prepared.startMillis ||
            trips != prepared.trips || kotlin.math.abs(distanceKm - prepared.distanceKm) > 0.000001
        ) return this
        return copy(countries = prepared.countries?.takeIf { it > 0 })
    }
}

enum class ClassicRecapPeriod(val key: String) {
    WEEK("week"),
    MONTH("month"),
    YEAR("year"),
    ;

    fun toRecapPeriod(): RecapPeriod = when (this) {
        WEEK -> RecapPeriod.WEEK
        MONTH -> RecapPeriod.MONTH
        YEAR -> RecapPeriod.YEAR
    }
}

/**
 * TASK-470 / SCOPE_1.9.8 §6 & §13: determines whether Classic Home's `Recap ready` card should
 * appear for completed periods using the §13 eligibility rule (`>= 2` rides and `>= 5.0` km in the
 * latest ready completed Year, Month, or Week window) while `rx_recap` is enabled.
 */
object ClassicRecapAvailability {
    private const val MIN_TRIPS = 2
    private const val MIN_TOTAL_KM = 5.0
    private const val LAUNCH_YEAR = 2026
    private const val WEEK_READY_HOUR_LOCAL = 9

    fun openSelectedRecap(
        period: ClassicRecapPeriod,
        requestOpenRecapVideo: (RecapPeriod, String) -> Unit,
    ) {
        requestOpenRecapVideo(period.toRecapPeriod(), PendingRecapRequest.SOURCE_HISTORY)
    }

    /** Identifies one recap (its period and window) for Home's card: `"month:<startMillis>"`. */
    fun homeCardKey(stats: HomeRecapStats): String = "${stats.period.key}:${stats.startMillis}"

    /**
     * Product 28 Dec: Home shows its one recap card only while that recap is new. Once it was
     * opened from the card or closed with its X, it stays away for that recap; a later recap
     * (a new window) shows again.
     */
    fun visibleOnHome(stats: HomeRecapStats?, closedKey: String?): HomeRecapStats? =
        stats?.takeIf { closedKey == null || homeCardKey(it) != closedKey }

    /** Only query the DB when either recap surface is enabled, `rx_recap` is on, and Home is visible. */
    fun shouldObserve(
        classicLayoutOn: Boolean,
        rxRecapEnabled: Boolean,
        currentRoute: String?,
        worldHome: Boolean = false,
    ): Boolean = (classicLayoutOn || worldHome) && rxRecapEnabled && currentRoute == "home"

    /**
     * Observes the currently ready recap period without subscribing to Room when [shouldQuery] is
     * false. Re-evaluates automatically on [resumeTicks] and at the next period boundary
     * (Monday 09:00 local, 1st of month, Dec 31) without requiring a DB write.
     */
    fun observeReadyPeriod(
        shouldQuery: Boolean,
        rowsFlowProvider: () -> Flow<List<ClassicRecapRideRow>>,
        clockMillis: () -> Long = System::currentTimeMillis,
        zoneIdProvider: () -> ZoneId = ZoneId::systemDefault,
        resumeTicks: Flow<Unit> = emptyFlow(),
    ): Flow<ClassicRecapPeriod?> =
        observeReadyStats(shouldQuery, rowsFlowProvider, clockMillis, zoneIdProvider, resumeTicks)
            .map { it?.period }.distinctUntilChanged()

    fun observeReadyStats(
        shouldQuery: Boolean,
        rowsFlowProvider: () -> Flow<List<ClassicRecapRideRow>>,
        clockMillis: () -> Long = System::currentTimeMillis,
        zoneIdProvider: () -> ZoneId = ZoneId::systemDefault,
        resumeTicks: Flow<Unit> = emptyFlow(),
    ): Flow<HomeRecapStats?> {
        if (!shouldQuery) return flowOf(null)
        val timeTicks = flow {
            emit(clockMillis())
            while (true) {
                val now = clockMillis()
                val next = nextRefreshBoundaryMillis(now, zoneIdProvider())
                delay((next - now).coerceAtLeast(1L))
                emit(clockMillis())
            }
        }
        val nowTicks = merge(timeTicks, resumeTicks.map { clockMillis() })
        return combine(rowsFlowProvider(), nowTicks) { rows, now ->
            readyStatsFromRows(
                rxRecapEnabled = true,
                rows = rows,
                nowMillis = now,
                zoneId = zoneIdProvider(),
            )
        }.distinctUntilChanged()
    }

    /** Earliest future local boundary where recap readiness can change without a DB write. */
    internal fun nextRefreshBoundaryMillis(
        nowMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val localDate = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val thisMonday = localDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val thisMondayReady = thisMonday.atTime(WEEK_READY_HOUR_LOCAL, 0)
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
        val nextWeekReady = if (thisMondayReady > nowMillis) {
            thisMondayReady
        } else {
            thisMonday.plusWeeks(1).atTime(WEEK_READY_HOUR_LOCAL, 0)
                .atZone(zoneId)
                .toInstant()
                .toEpochMilli()
        }
        val nextMonthStart = localDate.withDayOfMonth(1).plusMonths(1)
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()
        val dec31ThisYear = LocalDate.of(localDate.year, 12, 31)
            .atStartOfDay(zoneId)
            .toInstant()
            .toEpochMilli()
        val nextYearBoundary = if (dec31ThisYear > nowMillis) {
            dec31ThisYear
        } else {
            LocalDate.of(localDate.year + 1, 12, 31)
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli()
        }
        return minOf(nextWeekReady, nextMonthStart, nextYearBoundary)
    }

    fun readyPeriodFromRows(
        rxRecapEnabled: Boolean,
        rows: List<ClassicRecapRideRow>,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ClassicRecapPeriod? = readyStatsFromRows(rxRecapEnabled, rows, nowMillis, zoneId)?.period

    internal fun readyStatsFromRows(
        rxRecapEnabled: Boolean,
        rows: List<ClassicRecapRideRow>,
        nowMillis: Long,
        zoneId: ZoneId,
    ): HomeRecapStats? {
        if (!rxRecapEnabled) return null
        val eligibleRows = rows.filter {
            !it.isSample && !it.pendingDelete && (it.endTime ?: 0L) > 0L && (it.distance ?: 0.0) > 0.0
        }
        if (eligibleRows.size < MIN_TRIPS) return null

        val priority = listOf(
            ClassicRecapPeriod.YEAR,
            ClassicRecapPeriod.MONTH,
            ClassicRecapPeriod.WEEK,
        )
        for (period in priority) {
            val range = latestReadyBounds(period, nowMillis, zoneId) ?: continue
            val matching = eligibleRows.filter { it.startTime in range }
            val totalKm = matching.sumOf { (it.distance ?: 0.0) / 1000.0 }
            if (matching.size >= MIN_TRIPS && totalKm >= MIN_TOTAL_KM) {
                return HomeRecapStats(period, range.first, matching.size, totalKm)
            }
        }
        return null
    }

    fun readyPeriod(
        rxRecapEnabled: Boolean,
        summaries: List<HistoryRideSummary>,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ClassicRecapPeriod? = readyPeriodFromRows(
        rxRecapEnabled = rxRecapEnabled,
        rows = summaries.map {
            ClassicRecapRideRow(
                startTime = it.startTime,
                endTime = it.endTime,
                isSample = it.isSample,
                pendingDelete = it.pendingDelete,
                distance = it.distance,
            )
        },
        nowMillis = nowMillis,
        zoneId = zoneId,
    )

    internal fun resolveOpenAction(
        rxRecapEnabled: Boolean,
        summaries: List<HistoryRideSummary>,
        onNavigateToRecap: (ClassicRecapPeriod) -> Unit,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Pair<Boolean, (() -> Unit)?> {
        val period = readyPeriod(
            rxRecapEnabled = rxRecapEnabled,
            summaries = summaries,
            nowMillis = nowMillis,
            zoneId = zoneId,
        ) ?: return false to null
        return true to { onNavigateToRecap(period) }
    }

    internal fun latestReadyBounds(
        period: ClassicRecapPeriod,
        nowMillis: Long,
        zoneId: ZoneId,
    ): LongRange? {
        val localDate = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        return when (period) {
            ClassicRecapPeriod.WEEK -> {
                val thisMonday = localDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val readyAtMillis = thisMonday.atTime(WEEK_READY_HOUR_LOCAL, 0)
                    .atZone(zoneId)
                    .toInstant()
                    .toEpochMilli()
                val weeksBack = if (nowMillis >= readyAtMillis) 1L else 2L
                val startDay = thisMonday.minusWeeks(weeksBack)
                val start = startDay.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = startDay.plusWeeks(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
                start..end
            }
            ClassicRecapPeriod.MONTH -> {
                val firstOfLastMonth = localDate.withDayOfMonth(1).minusMonths(1)
                val start = firstOfLastMonth.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = firstOfLastMonth.plusMonths(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
                start..end
            }
            ClassicRecapPeriod.YEAR -> {
                val targetYear = when {
                    localDate.monthValue == 1 -> localDate.year - 1
                    localDate.monthValue == 12 &&
                        (localDate.dayOfMonth == 31 || localDate.year == LAUNCH_YEAR) -> localDate.year
                    else -> return null
                }
                val startDay = LocalDate.of(targetYear, 1, 1)
                val start = startDay.atStartOfDay(zoneId).toInstant().toEpochMilli()
                val end = startDay.plusYears(1).atStartOfDay(zoneId).toInstant().toEpochMilli() - 1L
                start..end
            }
        }
    }
}
