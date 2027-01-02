package `in`.shvms.trackme.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PeopleOutline
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.local.dao.HomeDashboardRoutePoint
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.gamification.GamificationEngine
import `in`.shvms.trackme.domain.gamification.toGamificationFacts
import `in`.shvms.trackme.domain.gamification.GamificationSnapshot
import `in`.shvms.trackme.ui.gamification.levelName
import `in`.shvms.trackme.ui.gamification.formatMilestone
import `in`.shvms.trackme.domain.home.ClassicHomeCard
import `in`.shvms.trackme.domain.home.ClassicHomeCards
import `in`.shvms.trackme.domain.home.ClassicHomeLayout
import `in`.shvms.trackme.domain.home.ClassicLevelSummary
import `in`.shvms.trackme.domain.home.ClassicThisWeek
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.domain.home.HomeInsight
import `in`.shvms.trackme.domain.home.InsightDirection
import `in`.shvms.trackme.domain.home.InsightMetric
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.model.usesPace
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.ui.graphics.Color
import `in`.shvms.trackme.domain.home.HomeRecapStats
import `in`.shvms.trackme.domain.recap.RecapReminderSchedule
import `in`.shvms.trackme.domain.recap.RecapWindowSelector
import `in`.shvms.trackme.ui.components.icon
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import java.text.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.max
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.widthIn

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeDashboardScreen(
    summary: HomeDashboardSummary,
    routePoints: List<HomeDashboardRoutePoint>,
    isSummaryResolved: Boolean,
    isReconciling: Boolean,
    groupActive: Boolean,
    groupMemberCount: Int,
    syncNeedsAction: Boolean,
    isOffline: Boolean,
    locationPermissionRevoked: Boolean,
    imperial: Boolean,
    onOpenRecent: (Long, RidePersona) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenCommunity: () -> Unit,
    onOpenProgress: () -> Unit,
    onOpenGroupMap: () -> Unit,
    /** TASK-254: hands Community the sheet to open, then switches to it. The sheets are not duplicated. */
    onCreateGroup: () -> Unit,
    onJoinGroup: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissPermissionNotice: () -> Unit,
    scrollToTopRequest: Int = 0,
    onOpenLiveSharing: () -> Unit = {},
    liveSharingActive: Boolean = false,
    watcherInboxInvite: `in`.shvms.trackme.data.remote.WatcherInboxInvite? = null,
    onWatchLiveInvite: (`in`.shvms.trackme.data.remote.WatcherInboxInvite) -> Unit = {},
    trustedWatcherCount: Int = 0,
    onManageWatchers: () -> Unit = {},
    isStandbyActive: Boolean = false,
    onStopStandby: () -> Unit = {},
    showHandsFreeTip: Boolean = false,
    onEnableHandsFree: () -> Unit = {},
    onDismissHandsFreeTip: () -> Unit = {},
    onShareEarlyRoute: (Long) -> Unit = {},
    rxLiveRide: Boolean = false,
    liveRideState: `in`.shvms.trackme.data.remote.LiveRideState = `in`.shvms.trackme.data.remote.LiveRideState(),
    classicLayoutOn: Boolean = false,
    classicWeekGoal: Int = ClassicHomeLayout.DEFAULT_WEEKLY_GOAL,
    classicRecapReady: Boolean = false,
    recapStats: HomeRecapStats? = null,
    onOpenRecap: (() -> Unit)? = null,
    onCloseRecap: (() -> Unit)? = null,
    onSelectWeekGoal: ((Int) -> Unit)? = null,
    applyStatusBarsPadding: Boolean = true,
    /** What floats over the end of the list (Start, its chip, the tab bar); null keeps the old space. */
    floatingBottomSpace: androidx.compose.ui.unit.Dp? = null,
) {
    val strings = LocalAppStrings.current
    // A first Room emission can still be an empty projection while legacy metadata is being
    // reconciled. Treat that as unknown, not empty, so a rider with a large history never sees
    // first-run copy flash as though their data vanished.
    val deckResolved = isSummaryResolved && (!isReconciling || summary.lifetimeActivityCount > 0)

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var showGoalDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(scrollToTopRequest) {
        if (scrollToTopRequest > 0) listState.animateScrollToItem(0)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
            .testTag("home_dashboard_lazy_list"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp,
            top = if (classicLayoutOn) 12.dp else 16.dp,
            end = 16.dp,
            // Classic Start dock overlays the bottom of the deck (68dp button + 8dp vertical +
            // 12dp bottom + optional 24dp hint line), so 112dp lets the last card scroll clear.
            // Legacy radial launcher + mode strip overlay the list bottom directly.
            bottom = floatingBottomSpace ?: if (classicLayoutOn) 112.dp else 252.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(if (classicLayoutOn) 12.dp else 14.dp),
    ) {
        if (deckResolved) {
            if (isStandbyActive) {
                item(key = "standby_mode_banner") {
                    StandbyModeBannerCard(
                        strings = strings,
                        onStop = onStopStandby,
                    )
                }
            } else if (showHandsFreeTip) {
                item(key = "hands_free_opt_in") {
                    LaunchedEffect(Unit) {
                        `in`.shvms.trackme.analytics.AnalyticsManager.trackHandsFreeOfferShown("home_top_slot")
                    }
                    HandsFreeOptInBannerCard(
                        strings = strings,
                        onEnable = onEnableHandsFree,
                        onDismiss = onDismissHandsFreeTip,
                    )
                }
            }

            if (watcherInboxInvite != null) {
                item(key = "watcher_inbox_banner") {
                    if (rxLiveRide) {
                        `in`.shvms.trackme.ui.live.LiveRideInviteCard(
                            invite = watcherInboxInvite,
                            strings = strings,
                            onWatch = { onWatchLiveInvite(watcherInboxInvite) },
                        )
                    } else {
                        WatcherInboxBannerCard(
                            invite = watcherInboxInvite,
                            strings = strings,
                            onWatch = { onWatchLiveInvite(watcherInboxInvite) },
                        )
                    }
                }
            }

            if (locationPermissionRevoked) {
                item(key = "permission_revoked_card") {
                    PermissionRevokedCard(
                        strings = strings,
                        onOpenSettings = onOpenSettings,
                        onDismiss = onDismissPermissionNotice,
                    )
                }
            }

            item {
                ContextCard(
                    groupActive = if (rxLiveRide) false else groupActive,
                    groupMemberCount = groupMemberCount,
                    syncNeedsAction = syncNeedsAction,
                    isOffline = isOffline,
                    strings = strings,
                    onOpenCommunity = onOpenCommunity,
                    onOpenGroupMap = onOpenGroupMap,
                    onOpenHistory = onOpenHistory,
                )
            }

            if (classicLayoutOn) {
                val facts = summary.toGamificationFacts()
                val snapshot = GamificationEngine.deriveSnapshot(facts)
                val classicCards = ClassicHomeCards.derive(
                    summary = summary,
                    weekGoal = classicWeekGoal,
                    hasLastTrip = summary.latestActivity != null,
                    recapReady = classicRecapReady && onOpenRecap != null,
                    liveRideOn = rxLiveRide,
                    imperial = imperial,
                )
                classicCards.order.forEach { card ->
                    when (card) {
                        ClassicHomeCard.THIS_WEEK -> item(key = "classic_this_week") {
                            ClassicThisWeekCard(
                                summary = summary,
                                thisWeek = classicCards.thisWeek,
                                imperial = imperial,
                                strings = strings,
                                onTapGoalRing = if (onSelectWeekGoal != null) {
                                    { showGoalDialog = true }
                                } else null,
                            )
                        }
                        ClassicHomeCard.LEVEL -> item(key = "classic_level") {
                            ProgressCard(
                                snapshot = snapshot,
                                strings = strings,
                                onOpenProgress = onOpenProgress,
                                classicLevel = classicCards.level,
                                modifier = Modifier.testTag("home_classic_level_card"),
                            )
                        }
                        ClassicHomeCard.LAST_TRIP -> summary.latestActivity?.let { recent ->
                            item(key = "classic_last_trip") {
                                ClassicLastTripCard(
                                    recent = recent,
                                    dateText = classicCards.lastTripDate,
                                    routePoints = routePoints,
                                    imperial = imperial,
                                    strings = strings,
                                    onOpen = { onOpenRecent(recent.localId, recent.persona) },
                                    modifier = Modifier.testTag("home_classic_last_trip_card"),
                                )
                            }
                        }
                        ClassicHomeCard.RECAP -> if (classicRecapReady && onOpenRecap != null) {
                            item(key = "classic_recap") {
                                ClassicRecapCard(
                                    strings = strings,
                                    recapStats = recapStats,
                                    imperial = imperial,
                                    onClick = onOpenRecap,
                                    onClose = onCloseRecap,
                                )
                            }
                        }
                        ClassicHomeCard.LIVE_RIDE -> item(key = "classic_live_ride") {
                            LiveRideHomeCard(
                                liveRideState = liveRideState,
                                strings = strings,
                                onOpenLiveRide = onOpenLiveSharing,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        ClassicHomeCard.LIVE_SHARE_AND_GROUPS -> item(key = "classic_live_share_and_groups") {
                            ClassicLiveShareAndGroupsSection(
                                groupActive = groupActive,
                                groupMemberCount = groupMemberCount,
                                liveSharingActive = liveSharingActive,
                                trustedWatcherCount = trustedWatcherCount,
                                strings = strings,
                                onOpenCommunity = onOpenCommunity,
                                onOpenGroupMap = onOpenGroupMap,
                                onOpenLiveSharing = onOpenLiveSharing,
                                onManageWatchers = onManageWatchers,
                            )
                        }
                    }
                }
                if (isReconciling && summary.lifetimeActivityCount > 0) {
                    item {
                        Text(
                            strings.dashboardLoadingHistory,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                item {
                    if (rxLiveRide) {
                        LiveRideHomeCard(
                            liveRideState = liveRideState,
                            strings = strings,
                            onOpenLiveRide = onOpenLiveSharing,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        ClassicLiveShareAndGroupsSection(
                            groupActive = groupActive,
                            groupMemberCount = groupMemberCount,
                            liveSharingActive = liveSharingActive,
                            trustedWatcherCount = trustedWatcherCount,
                            strings = strings,
                            onOpenCommunity = onOpenCommunity,
                            onOpenGroupMap = onOpenGroupMap,
                            onOpenLiveSharing = onOpenLiveSharing,
                            onManageWatchers = onManageWatchers,
                        )
                    }
                }

                if (summary.lifetimeActivityCount > 0) {
                    item { WeeklySummaryCard(summary, imperial, strings) }
                } else {
                    item { EmptyDashboardCard(strings, hasSampleRide = summary.hasSampleRide) }
                }

                if (isReconciling && summary.lifetimeActivityCount > 0) {
                    item {
                        Text(
                            strings.dashboardLoadingHistory,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                summary.insight?.let { insight ->
                    item { InsightCard(insight, imperial, strings, onShareEarlyRoute = onShareEarlyRoute) }
                }

                item {
                    val facts = summary.toGamificationFacts()
                    val snapshot = GamificationEngine.deriveSnapshot(facts)
                    ProgressCard(snapshot = snapshot, strings = strings, onOpenProgress = onOpenProgress)
                }

                summary.latestActivity?.let { recent ->
                    item {
                        RecentActivityCard(
                            summary = summary,
                            routePoints = routePoints,
                            imperial = imperial,
                            strings = strings,
                            onOpen = { onOpenRecent(recent.localId, recent.persona) },
                            onOpenHistory = onOpenHistory,
                        )
                    }
                }
            }
        }
    }

    if (showGoalDialog && onSelectWeekGoal != null) {
        val isLight = MaterialTheme.colorScheme.background.red > 0.5f
        WeekSummarySheet(
            tripsDone = summary.currentWeek.activityCount,
            goal = classicWeekGoal,
            distanceMeters = summary.currentWeek.distanceMeters,
            activeDurationMillis = summary.currentWeek.activeDurationMillis,
            imperial = imperial,
            strings = strings,
            darkSurface = !isLight,
            onSelectGoal = onSelectWeekGoal,
            onDismiss = { showGoalDialog = false },
        )
    }
}

@Composable
private fun ClassicLiveShareAndGroupsSection(
    groupActive: Boolean,
    groupMemberCount: Int,
    liveSharingActive: Boolean,
    trustedWatcherCount: Int,
    strings: AppStrings,
    onOpenCommunity: () -> Unit,
    onOpenGroupMap: () -> Unit,
    onOpenLiveSharing: () -> Unit,
    onManageWatchers: () -> Unit,
) {
    BoxWithConstraints {
        val stacked = LocalDensity.current.fontScale > 1.3f || maxWidth < 300.dp
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (stacked) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GroupRideCard(
                        groupActive = groupActive,
                        groupMemberCount = groupMemberCount,
                        strings = strings,
                        onOpenCommunity = onOpenCommunity,
                        onOpenGroupMap = onOpenGroupMap,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LiveSharingCard(
                        liveSharingActive = liveSharingActive,
                        strings = strings,
                        onOpenLiveSharing = onOpenLiveSharing,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GroupRideCard(
                        groupActive = groupActive,
                        groupMemberCount = groupMemberCount,
                        strings = strings,
                        onOpenCommunity = onOpenCommunity,
                        onOpenGroupMap = onOpenGroupMap,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    LiveSharingCard(
                        liveSharingActive = liveSharingActive,
                        strings = strings,
                        onOpenLiveSharing = onOpenLiveSharing,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }

            TrustedWatchersShortcutRow(
                trustedWatcherCount = trustedWatcherCount,
                strings = strings,
                onManageWatchers = onManageWatchers,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClassicThisWeekCard(
    summary: HomeDashboardSummary,
    thisWeek: ClassicThisWeek,
    imperial: Boolean,
    strings: AppStrings,
    onTapGoalRing: (() -> Unit)?,
) {
    val ringColor = Color(0xFF0077B6)
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val goalA11y = String.format(Locale.getDefault(), strings.classicWeeklyGoalRatioA11y, thisWeek.trips, thisWeek.goal)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_classic_this_week_card"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header row: "This week" left, date range right (`#artboard-Main`).
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    strings.dashboardThisWeek,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    thisWeek.dateRange,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Ring on the left + 3 inline stats (trips, duration, distance) — no 4-week bar chart.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .clip(RoundedCornerShape(33.dp))
                        .then(if (onTapGoalRing != null) Modifier.clickable(onClick = onTapGoalRing) else Modifier)
                        .semantics { contentDescription = goalA11y },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                        val strokeWidth = 6.5.dp.toPx()
                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                        )
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = 360f * thisWeek.ringFraction,
                            useCenter = false,
                            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                        )
                    }
                    Text(
                        text = thisWeek.ringText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                val distanceParts = thisWeek.distanceFormatted.split(" ", limit = 2)
                val distValue = distanceParts.getOrNull(0) ?: thisWeek.distanceFormatted
                val distUnit = distanceParts.getOrNull(1) ?: strings.distance
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ClassicWeekMetric(
                        value = thisWeek.trips.toString(),
                        label = strings.recapOutroTripsCount
                            .replace("%1\$d", "")
                            .trim()
                            .ifEmpty { strings.dashboardThisWeek },
                        modifier = Modifier.weight(1f),
                    )
                    ClassicWeekMetric(
                        value = formatDashboardDuration(thisWeek.activeDurationMillis, strings),
                        label = strings.movingTimeAxis,
                        modifier = Modifier.weight(1.25f),
                    )
                    ClassicWeekMetric(
                        value = distValue,
                        label = distUnit,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            classicWeekFooterText(summary, thisWeek, strings)?.let { footer ->
                Text(
                    text = footer,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun classicWeekFooterText(
    summary: HomeDashboardSummary,
    thisWeek: ClassicThisWeek,
    strings: AppStrings,
): String? {
    if (summary.lifetimeActivityCount == 0) {
        return if (summary.hasSampleRide) strings.dashboardSampleRideOnly else strings.dashboardLocationAfterStart
    }
    val remaining = (thisWeek.goal - thisWeek.trips).coerceAtLeast(0)
    val locale = Locale.getDefault()
    val nudge = when (remaining) {
        0 -> strings.homeWeekGoalDone
        1 -> strings.homeWeekNudgeOne
        else -> String.format(locale, strings.homeWeekNudgeOther, remaining)
    }
    return if (summary.displayStreakWeeks > 1) {
        val streak = String.format(locale, strings.dashboardWeeklyStreak, summary.displayStreakWeeks)
        "$streak · $nudge"
    } else {
        nudge
    }
}

@Composable
private fun ClassicWeekMetric(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ClassicLastTripCard(
    recent: `in`.shvms.trackme.domain.home.RecentActivity,
    dateText: String?,
    routePoints: List<HomeDashboardRoutePoint>,
    imperial: Boolean,
    strings: AppStrings,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ClassicRouteThumbnail(routePoints, Modifier.size(54.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val resolvedDate = dateText ?: ClassicHomeCards.formatTripDate(recent.startedAtEpochMillis)
                Text(
                    text = "${strings.classicLastTripTitle} · $resolvedDate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${strings.personaLabel(recent.persona)} · ${UnitFormatter.rideDistance(recent.distanceMeters, imperial)} · ${formatDashboardDuration(recent.activeDurationMillis, strings)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun ClassicRouteThumbnail(points: List<HomeDashboardRoutePoint>, modifier: Modifier = Modifier) {
    val routeColor = Color(0xFF0077B6)
    val bgColor = if (MaterialTheme.colorScheme.background.red > 0.5f) {
        Color(0xFFEAF4FB)
    } else {
        Color(0xFF1A2A38)
    }
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        if (points.size < 2) {
            Icon(Icons.Default.Route, contentDescription = null, tint = routeColor)
            return@Box
        }
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val minLat = points.minOf { it.latitude }
            val maxLat = points.maxOf { it.latitude }
            val minLng = points.minOf { it.longitude }
            val maxLng = points.maxOf { it.longitude }
            val latSpan = (maxLat - minLat).takeIf { it > 0.00001 } ?: 0.001
            val lngSpan = (maxLng - minLng).takeIf { it > 0.00001 } ?: 0.001
            val coords = points.map { point ->
                Offset(
                    x = ((point.longitude - minLng) / lngSpan).toFloat() * size.width,
                    y = (1.0 - (point.latitude - minLat) / latSpan).toFloat() * size.height,
                )
            }
            val path = Path()
            coords.forEachIndexed { index, pt ->
                if (index == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
            }
            drawPath(path, routeColor, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(routeColor, radius = 3.5.dp.toPx(), center = coords.first())
            drawCircle(Color(0xFF0F172A), radius = 3.5.dp.toPx(), center = coords.last())
        }
    }
}

@Composable
private fun ClassicRecapCard(
    strings: AppStrings,
    recapStats: HomeRecapStats? = null,
    imperial: Boolean = false,
    onClick: () -> Unit,
    onClose: (() -> Unit)? = null,
) {
    val locale = Locale.getDefault()
    val title = recapStats?.period?.let {
        RecapWindowSelector.latestReady(it.toRecapPeriod(), System.currentTimeMillis())
    }?.let {
        RecapReminderSchedule.formatNotificationTitle(it, strings, locale)
    } ?: strings.classicRecapReadyTitle
    val subtitle = recapStats?.let { stats ->
        buildList {
            add(UnitFormatter.distance(stats.distanceKm * 1000, imperial, 0, locale))
            add(String.format(locale, strings.recapOutroTripsCount, stats.trips))
            stats.countries?.takeIf { it > 0 }?.let {
                add(if (it == 1) strings.recapOneCountry
                    else String.format(locale, strings.recapOutroCountriesCount, it))
            }
        }.joinToString(" · ")
    } ?: strings.classicRecapReadySubtitle

    val isLight = MaterialTheme.colorScheme.background.red > 0.5f
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_classic_recap_card"),
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFF0F172A),
        contentColor = Color.White,
        border = if (isLight) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = Color.Transparent,
                    border = BorderStroke(2.dp, Color(0xFF29B6F6)),
                    modifier = Modifier.size(26.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFF29B6F6),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // Codex 28 Dec: with the X the facts line no longer fits one line on narrow phones
                // ("2 count…"); let it wrap once instead of cutting the country count.
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFF29B6F6),
            ) {
                Text(
                    text = strings.liveRideWatchAction,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF0A1924),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            // Product 28 Dec: the card can be closed for this recap.
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(36.dp).testTag("home_classic_recap_close"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = strings.close,
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WeeklySummaryCard(summary: HomeDashboardSummary, imperial: Boolean, strings: AppStrings) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                strings.dashboardThisWeek,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Metric(strings.dashboardActivityCount.format(summary.currentWeek.activityCount), strings.dashboardThisWeek)
                Metric(formatDashboardDuration(summary.currentWeek.activeDurationMillis, strings), strings.duration)
                
                if (summary.currentWeek.distanceByPersona.isNotEmpty()) {
                    summary.currentWeek.distanceByPersona.forEach { personaDistance ->
                        Metric(
                            `in`.shvms.trackme.domain.UnitFormatter.rideDistance(personaDistance.distanceMeters, imperial),
                            strings.personaLabel(personaDistance.persona),
                        )
                    }
                } else {
                    Metric(`in`.shvms.trackme.domain.UnitFormatter.rideDistance(0.0, imperial), strings.distance)
                }
            }
            if (summary.displayStreakWeeks > 1) {
                Text(
                    String.format(Locale.getDefault(), strings.dashboardWeeklyStreak, summary.displayStreakWeeks),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            WeeklyDurationChart(summary, strings)
        }
    }
}

@Composable
private fun Metric(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WeeklyDurationChart(summary: HomeDashboardSummary, strings: AppStrings) {
    val buckets = summary.weeklyBuckets.takeLast(4)
    val maxDuration = max(1L, buckets.maxOfOrNull { it.activeDurationMillis } ?: 1L)
    val barColor = MaterialTheme.colorScheme.primary
    val accessibleValues = buckets.map { formatDashboardDuration(it.activeDurationMillis, strings) }
    val accessibleLabel = String.format(
        Locale.getDefault(),
        strings.dashboardWeeklyChartValues,
        accessibleValues.getOrElse(0) { formatDashboardDuration(0L, strings) },
        accessibleValues.getOrElse(1) { formatDashboardDuration(0L, strings) },
        accessibleValues.getOrElse(2) { formatDashboardDuration(0L, strings) },
        accessibleValues.getOrElse(3) { formatDashboardDuration(0L, strings) },
    )
    Canvas(
        Modifier.fillMaxWidth().height(64.dp).semantics {
            contentDescription = accessibleLabel
        }
    ) {
        val gap = 12.dp.toPx()
        val width = (size.width - gap * 3) / 4
        buckets.forEachIndexed { index, bucket ->
            val ratio = (bucket.activeDurationMillis.toDouble() / maxDuration.toDouble()).toFloat().coerceIn(0f, 1f)
            val height = (size.height * ratio).coerceAtLeast(3.dp.toPx())
            drawRoundRect(
                color = barColor.copy(alpha = if (index == buckets.lastIndex) 1f else 0.45f),
                topLeft = Offset(index * (width + gap), size.height - height),
                size = androidx.compose.ui.geometry.Size(width, height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun EmptyDashboardCard(strings: AppStrings, hasSampleRide: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(strings.dashboardPrivateOffline, fontWeight = FontWeight.SemiBold)
            }
            // TASK-225: two different empty states used to read as one. A rider whose only ride is
            // the seeded sample sees a ride in History and nothing here, which looks like data
            // loss; the card made it worse by describing what the dashboard is for rather than why
            // it is empty. This says why. The true first-run state -- no rides at all -- is
            // unchanged and must stay unchanged.
            if (hasSampleRide) {
                Text(
                    strings.dashboardSampleRideOnly,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            listOf(
                Icons.Default.BarChart to strings.dashboardPreviewWeekly,
                Icons.Default.Insights to strings.dashboardPreviewComparison,
                Icons.Default.Route to strings.dashboardPreviewRoutes,
            ).forEach { (icon, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(label)
                }
            }
            Text(
                strings.dashboardLocationAfterStart,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PermissionRevokedCard(
    strings: AppStrings,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(strings.locationPermissionRevokedTitle, fontWeight = FontWeight.Bold)
                    Text(strings.locationPermissionRevokedBody, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(
                modifier = Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onDismiss) { Text(strings.close) }
                FilledTonalButton(onClick = onOpenSettings) { Text(strings.openSettings) }
            }
        }
    }
}

@Composable
private fun ContextCard(
    groupActive: Boolean,
    groupMemberCount: Int,
    syncNeedsAction: Boolean,
    isOffline: Boolean,
    strings: AppStrings,
    onOpenCommunity: () -> Unit,
    onOpenGroupMap: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    when {
        syncNeedsAction -> Card(
            modifier = Modifier.clickable(onClick = onOpenHistory),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        ) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CloudOff, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text(strings.dashboardSyncAction)
            }
        }
        isOffline -> Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
        ) {
            Text(strings.dashboardOfflineReady, Modifier.fillMaxWidth().padding(14.dp))
        }
    }
}

/**
 * TASK-254, shvm: group rides are entered from Home, not only from a tab most riders never open.
 *
 * The entry point was the whole problem. Creating or joining lived behind the Community tab, which
 * a rider has no reason to visit until they already know the feature exists — so the feature was
 * gated on discovering the feature. The card is the fix: it sits where riders already are.
 *
 * **The tab stays.** shvm's call, and the right one: TASK-232 gave Community real content — the
 * rider's own group rides — and removing it would orphan that. The card is the entry point, the tab
 * is the destination. Whether the tab still earns its place is a question for usage data later, not
 * a guess now.
 *
 * The Create and Join *sheets* are not duplicated here. They stay where they were built, on
 * Community; this records which one the rider asked for and switches tabs. Two implementations of a
 * consent-bearing sheet is exactly how the two drift apart.
 *
 * The privacy sentence is not decoration. `COMMUNITY_REDESIGN_SPEC.md` §2.3 keeps it at full
 * prominence on the empty state because it is the reason people trust this feature — so the entry
 * point carries it too, rather than making the promise only where the rider has already committed.
 */
/**
 * The `(i)` on a dashboard tile, and the explanation it opens.
 *
 * The explanation is an anchored [Popup], **not** a line inserted into the card. The two tiles
 * share a row, so a card that grows by a paragraph moves its neighbour and unbalances the pair —
 * on the iOS twin, whose row equalises heights, it stretched the other card into a mostly-empty
 * box. A popup costs the layout nothing at all.
 *
 * One composable rather than one per card, because "the same control implemented twice" is how
 * these two tiles came to disagree in the first place.
 *
 * @param label names the control, for TalkBack. Deliberately not the same string as [body]:
 *   announcing two sentences of explanation as a control's name is not a label.
 */
@Composable
private fun CardInfoButton(label: String, body: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    Box {
        IconButton(onClick = { expanded = !expanded }) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (expanded) {
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, with(LocalDensity.current) { 44.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                ) {
                    Text(
                        body,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(max = 260.dp).padding(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupRideCard(
    groupActive: Boolean,
    groupMemberCount: Int,
    strings: AppStrings,
    onOpenCommunity: () -> Unit,
    onOpenGroupMap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.testTag("home_group_ride_card"),
        colors = CardDefaults.cardColors(
            containerColor = if (groupActive) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .heightIn(min = 180.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Groups, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                if (!groupActive) {
                    CardInfoButton(
                        label = strings.dashboardGroupHowItWorksLabel,
                        body = strings.dashboardGroupHowItWorks,
                    )
                }
            }

            Text(
                text = if (groupActive) "${strings.dashboardGroupActive} • " +
                    String.format(Locale.getDefault(), strings.dashboardGroupMembers, groupMemberCount)
                    else strings.dashboardGroupHeading,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(Modifier.weight(1f))

            FilledTonalButton(
                onClick = if (groupActive) onOpenGroupMap else onOpenCommunity,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("home_group_ride_cta"),
            ) {
                Text(
                    text = if (groupActive) strings.dashboardViewLiveMap else strings.homeOpenGroups,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun LiveRideHomeCard(
    liveRideState: `in`.shvms.trackme.data.remote.LiveRideState,
    strings: AppStrings,
    onOpenLiveRide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = liveRideState.isActive
    val isLight = MaterialTheme.colorScheme.background.red > 0.5f
    val countsLabel = if (active) {
        `in`.shvms.trackme.domain.live.LiveRideCopy.formatCounts(
            activity = liveRideState.activity,
            riders = liveRideState.ridersCount,
            watchers = liveRideState.watchersCount,
            strings = strings,
        )
    } else {
        null
    }
    Surface(
        modifier = modifier.testTag("home_live_ride_card"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.liveRideTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = countsLabel ?: strings.homeLiveRideBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) Color(0xFF0077B6) else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = onOpenLiveRide,
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .testTag("home_live_ride_cta"),
                shape = RoundedCornerShape(22.dp),
                color = when {
                    active -> Color(0xFF10283A)
                    isLight -> Color(0xFFDCFCE7)
                    else -> Color(0xFF0D281D)
                },
                border = BorderStroke(
                    1.dp,
                    if (active) Color(0xFF29B6F6) else Color(0xFF16A34A),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (active) Icons.Default.Sensors else Icons.Outlined.RecordVoiceOver,
                        contentDescription = null,
                        tint = if (active) Color(0xFF29B6F6) else Color(0xFF16A34A),
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (active) strings.liveRideManageCta else strings.share,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) Color(0xFF29B6F6) else if (isLight) Color(0xFF15803D) else Color(0xFF4ADE80),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveSharingCard(
    liveSharingActive: Boolean,
    strings: AppStrings,
    onOpenLiveSharing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.testTag("home_live_sharing_card"),
        colors = CardDefaults.cardColors(
            containerColor = if (liveSharingActive) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .heightIn(min = 180.dp)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // A location mark, not a route: this tile shares *where you are*,
                // and the route glyph belongs to the ride tiles below. iOS uses
                // `location.circle` here, and MyLocation is its Material twin.
                Icon(Icons.Default.MyLocation, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                // Mirrors the group tile: hidden while sharing is active, so the
                // pair stays symmetrical in the state a rider sees most often.
                if (!liveSharingActive) {
                    CardInfoButton(
                        label = strings.dashboardLiveSharingHowItWorksLabel,
                        body = strings.dashboardLiveSharingHowItWorks,
                    )
                }
            }

            Text(
                text = strings.homeLiveSharing,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(Modifier.weight(1f))

            FilledTonalButton(
                onClick = onOpenLiveSharing,
                // The visible text is a bare verb; the control still needs a name
                // that means something read on its own, without the tile's title.
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("home_live_sharing_cta")
                    .semantics {
                        contentDescription = if (liveSharingActive) {
                            strings.homeManageSharingLabel
                        } else {
                            strings.homeShareLiveLocation
                        }
                    },
            ) {
                Text(
                    text = if (liveSharingActive) strings.homeManageSharing else strings.homeShareLiveLocation,
                    // A label that still outgrows the tile in some language should
                    // shorten, not reflow the button into two lines.
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TrustedWatchersShortcutRow(
    trustedWatcherCount: Int,
    strings: AppStrings,
    onManageWatchers: () -> Unit,
) {
    val labelText = String.format(
        Locale.getDefault(),
        strings.trustedWatchersButton,
        trustedWatcherCount,
    )
    Surface(
        onClick = onManageWatchers,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("home_trusted_watchers_shortcut")
            .semantics {
                contentDescription = labelText
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.PeopleOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = labelText,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * TASK-378: Tapping the primary CTA on the Home Live Sharing card must route through
 * [in.shvms.trackme.ui.home.components.LiveShareSetupSheet] so the rider sees the collapsed
 * "Sharing time limit · 30 min" row (and can tap Change) before starting a session.
 */
internal enum class HomeLiveSharingTapAction {
    OPEN_SETUP_SHEET,
    SHOW_GROUP_ACTIVE_BLOCKED,
}

internal fun resolveHomeLiveSharingTapAction(
    liveSharingActive: Boolean,
    groupActive: Boolean,
    @Suppress("UNUSED_PARAMETER") isAuthenticated: Boolean,
): HomeLiveSharingTapAction {
    return if (!liveSharingActive && groupActive) {
        HomeLiveSharingTapAction.SHOW_GROUP_ACTIVE_BLOCKED
    } else {
        HomeLiveSharingTapAction.OPEN_SETUP_SHEET
    }
}

@Composable
private fun InsightCard(
    insight: HomeInsight,
    imperial: Boolean,
    strings: AppStrings,
    onShareEarlyRoute: (Long) -> Unit = {},
) {
    val text = when (insight) {
        is HomeInsight.Return -> String.format(
            Locale.getDefault(), strings.dashboardInsightReturn,
            strings.personaLabel(insight.persona), insight.inactiveDays,
        )
        is HomeInsight.PeriodComparison -> {
            val currentFormatted = if (insight.metric == InsightMetric.DISTANCE) {
                `in`.shvms.trackme.domain.UnitFormatter.rideDistance(insight.currentValue, imperial)
            } else {
                formatDashboardDuration(insight.currentValue.toLong(), strings)
            }
            val comparisonFormatted = if (insight.metric == InsightMetric.DISTANCE) {
                `in`.shvms.trackme.domain.UnitFormatter.rideDistance(insight.comparisonValue, imperial)
            } else {
                formatDashboardDuration(insight.comparisonValue.toLong(), strings)
            }
            val metricStr = if (insight.metric == InsightMetric.DISTANCE) strings.distance else strings.duration
            "$metricStr: $currentFormatted / $comparisonFormatted"
        }
        is HomeInsight.DominantPersona -> String.format(
            Locale.getDefault(), strings.dashboardInsightDominant, strings.personaLabel(insight.persona)
        )
        is HomeInsight.EarlyJourney -> {
            val distance = `in`.shvms.trackme.domain.UnitFormatter.rideDistance(insight.totalDistanceMeters, imperial)
            if (insight.rideCount <= 1) {
                String.format(
                    Locale.getDefault(),
                    strings.dashboardInsightEarlyOne,
                    strings.personaLabel(insight.latestPersona),
                    distance,
                )
            } else {
                String.format(
                    Locale.getDefault(),
                    strings.dashboardInsightEarlyTwo,
                    distance,
                )
            }
        }
    }
    val basis = when (insight) {
        is HomeInsight.PeriodComparison -> "${strings.dashboardInsightBasisWeeks}: " +
            "${formatInsightPeriod(insight.currentPeriod.startEpochDay, insight.currentPeriod.endEpochDay)} · " +
            formatInsightPeriod(insight.comparisonPeriod.startEpochDay, insight.comparisonPeriod.endEpochDay)
        is HomeInsight.EarlyJourney -> String.format(
            Locale.getDefault(),
            strings.dashboardInsightBasisEarly,
            insight.rideCount.coerceIn(1, 2),
        )
        else -> strings.dashboardInsightBasisHistory
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(strings.dashboardInsights, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(text, style = MaterialTheme.typography.bodyLarge)
            Text(basis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (insight is HomeInsight.EarlyJourney && insight.rideCount == 1 && insight.latestHasRoute) {
                FilledTonalButton(
                    onClick = { onShareEarlyRoute(insight.latestLocalId) },
                    modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.dashboardShareRouteCard)
                }
            }
        }
    }
}

private fun formatInsightPeriod(startEpochDay: Long, endEpochDay: Long): String {
    val formatter = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
    val zone = ZoneId.systemDefault()
    fun date(epochDay: Long): Date = Date.from(LocalDate.ofEpochDay(epochDay).atStartOfDay(zone).toInstant())
    return "${formatter.format(date(startEpochDay))}–${formatter.format(date(endEpochDay))}"
}

@Composable
private fun RecentActivityCard(
    summary: HomeDashboardSummary,
    routePoints: List<HomeDashboardRoutePoint>,
    imperial: Boolean,
    strings: AppStrings,
    onOpen: () -> Unit,
    onOpenHistory: () -> Unit,
    title: String = strings.dashboardRecentActivity,
    dateText: String? = null,
    modifier: Modifier = Modifier,
) {
    val recent = summary.latestActivity ?: return
    Card(
        modifier = modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashboardRouteThumbnail(routePoints, Modifier.size(88.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(recent.persona.icon(), contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(strings.personaLabel(recent.persona), fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        dateText ?: ClassicHomeCards.formatTripDate(recent.startedAtEpochMillis),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${UnitFormatter.rideDistance(recent.distanceMeters, imperial)} • ${formatDashboardDuration(recent.activeDurationMillis, strings)}",
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (recent.persona.usesPace) UnitFormatter.pace(recent.avgSpeedMps, imperial)
                        else UnitFormatter.speed(recent.avgSpeedMps, imperial),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            TextButton(onClick = onOpenHistory, modifier = Modifier.align(Alignment.End)) {
                Text(strings.dashboardViewAllHistory)
            }
        }
    }
}

@Composable
internal fun DashboardRouteThumbnail(points: List<HomeDashboardRoutePoint>, modifier: Modifier = Modifier) {
    val routeColor = MaterialTheme.colorScheme.primary
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (points.size < 2) {
            Icon(Icons.Default.Route, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Box
        }
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val minLat = points.minOf { it.latitude }
            val maxLat = points.maxOf { it.latitude }
            val minLng = points.minOf { it.longitude }
            val maxLng = points.maxOf { it.longitude }
            val latSpan = (maxLat - minLat).takeIf { it > 0.00001 } ?: 0.001
            val lngSpan = (maxLng - minLng).takeIf { it > 0.00001 } ?: 0.001
            val path = Path()
            points.forEachIndexed { index, point ->
                val x = ((point.longitude - minLng) / lngSpan).toFloat() * size.width
                val y = (1.0 - (point.latitude - minLat) / latSpan).toFloat() * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, routeColor, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

internal fun formatDashboardDuration(millis: Long, strings: AppStrings): String {
    val totalMinutes = millis.coerceAtLeast(0L) / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (hours > 0) {
        String.format(Locale.getDefault(), strings.dashboardDurationHours, hours, minutes)
    } else {
        String.format(Locale.getDefault(), strings.dashboardDurationMinutes, minutes)
    }
}

internal fun formatClassicLevelMinutes(
    level: ClassicLevelSummary,
    strings: AppStrings,
    locale: Locale = Locale.getDefault(),
): String {
    val next = level.nextThresholdMinutes
    return if (next != null) {
        String.format(locale, strings.classicLevelMinutesProgress, level.currentMinutes, next)
    } else {
        String.format(locale, strings.classicLevelMinutesOnly, level.currentMinutes)
    }
}

@Composable
private fun ProgressCard(
    snapshot: GamificationSnapshot,
    strings: AppStrings,
    onOpenProgress: () -> Unit,
    classicLevel: ClassicLevelSummary? = null,
    modifier: Modifier = Modifier,
) {
    if (classicLevel != null) {
        val currentName = strings.levelName(classicLevel.currentLevelId)
        val title = classicLevel.nextLevelId?.let { "$currentName → ${strings.levelName(it)}" } ?: currentName
        Surface(
            onClick = onOpenProgress,
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = modifier
                .fillMaxWidth()
                .semantics { onClick(label = strings.gamificationViewProgress, action = null) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatClassicLevelMinutes(classicLevel, strings),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                LinearProgressIndicator(
                    progress = { classicLevel.fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = Color(0xFF0077B6),
                    trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
        return
    }
    // The whole card is the target, not a button inside it. Every part of this card is about one
    // destination, so a button that repeated that in a corner was asking the rider to aim at a
    // quarter of what they were already looking at. The chevron carries the affordance the button
    // used to, and `onClickLabel` is what a screen reader announces in the button's place.
    Card(
        onClick = onOpenProgress,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = modifier.semantics { onClick(label = strings.gamificationViewProgress, action = null) },
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Star, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(strings.gamificationMyProgress, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(strings.levelName(snapshot.currentLevelId), style = MaterialTheme.typography.titleLarge)
                classicLevel?.nextLevelId?.let { nextId ->
                    Text(
                        String.format(Locale.getDefault(), strings.classicLevelNext, strings.levelName(nextId)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val progressRatio = classicLevel?.fraction ?: if (snapshot.progressDenominatorMinutes > 0L) {
                (snapshot.progressNumeratorMinutes.toFloat() / snapshot.progressDenominatorMinutes.toFloat())
                    .coerceIn(0f, 1f)
            } else 1f
            val progressStr = snapshot.nextThresholdMinutes?.let { nextMinutes ->
                String.format(
                    Locale.getDefault(),
                    strings.gamificationProgress,
                    snapshot.currentMinutes.toString(),
                    nextMinutes.toString(),
                )
            } ?: String.format(
                Locale.getDefault(),
                strings.gamificationMaxProgress,
                snapshot.currentMinutes.toString(),
            )
            Column(modifier = Modifier.semantics(mergeDescendants = true) {
                contentDescription = progressStr
            }) {
                LinearProgressIndicator(progress = { progressRatio }, modifier = Modifier.fillMaxWidth().height(8.dp), color = MaterialTheme.colorScheme.primary)
                Text(
                    classicLevel?.minutesLabel ?: progressStr,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            snapshot.latestUnlockedMilestoneId?.let { milestone ->
                Column {
                    Text(
                        strings.gamificationLatestMilestone,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(strings.formatMilestone(milestone), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun WatcherInboxBannerCard(
    invite: `in`.shvms.trackme.data.remote.WatcherInboxInvite,
    strings: AppStrings,
    onWatch: () -> Unit,
) {
    Card(
        onClick = onWatch,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Default.MyLocation,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = String.format(Locale.getDefault(), strings.watcherInboxBannerTitle, invite.riderName),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton(onClick = onWatch) {
                Text(strings.watcherInboxBannerAction, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StandbyModeBannerCard(
    strings: AppStrings,
    onStop: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Default.MyLocation,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = strings.standbyBannerTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = strings.standbyBannerSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton(
                onClick = onStop,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(strings.stopStandby, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun HandsFreeOptInBannerCard(
    strings: AppStrings,
    onEnable: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.MyLocation,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = strings.handsFreeTipTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = strings.handsFreeTipSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalButton(
                onClick = onEnable,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(strings.handsFreeTipEnable, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Default.Close,
                    contentDescription = strings.dismissHandsFreeTip,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
