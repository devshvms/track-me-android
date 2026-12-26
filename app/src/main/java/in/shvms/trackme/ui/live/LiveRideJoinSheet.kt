package `in`.shvms.trackme.ui.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveSessionFetchResult
import `in`.shvms.trackme.data.remote.LiveSessionSnapshot
import `in`.shvms.trackme.data.remote.LiveSessionViewerRepository
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import java.util.Locale

private val JoinBrandBlue = Color(0xFF0077B6)
private val JoinLiveGreen = Color(0xFF22C55E)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveRideJoinSheet(
    invite: LiveRideDeepLink,
    repository: LiveSessionViewerRepository,
    isAuthenticated: Boolean,
    isJoining: Boolean,
    imperial: Boolean = false,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onWatch: (sessionId: String) -> Unit,
    onJoin: (activity: LiveRideActivity, watchersCount: Int?) -> Unit,
    onSignIn: () -> Unit,
) {
    var snapshot by remember(invite.sessionId) {
        mutableStateOf<LiveSessionSnapshot?>(invite.sessionId?.let { repository.getCachedSnapshot(it) })
    }
    var isFetchingPreview by remember(invite.sessionId) { mutableStateOf(invite.sessionId != null && snapshot == null) }
    var sessionEndedOrMissing by remember(invite.sessionId) { mutableStateOf(false) }

    LaunchedEffect(invite.sessionId) {
        val sid = invite.sessionId ?: return@LaunchedEffect
        when (val result = repository.fetchSnapshot(sid)) {
            is LiveSessionFetchResult.Success -> {
                snapshot = result.snapshot
                sessionEndedOrMissing = !result.snapshot.isActive
            }
            LiveSessionFetchResult.NotFoundOrExpired -> {
                sessionEndedOrMissing = true
            }
            is LiveSessionFetchResult.Error -> Unit
        }
        isFetchingPreview = false
    }

    val activity = snapshot?.liveRide?.activity ?: LiveRideActivity.CYCLE
    val ridersCount = snapshot?.liveRide?.counts?.riders
    val watchersCount = snapshot?.liveRide?.counts?.watchers
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        LiveRideJoinSheetContent(
            invite = invite,
            activity = activity,
            snapshot = snapshot,
            ridersCount = ridersCount,
            watchersCount = watchersCount,
            imperial = imperial,
            isFetchingPreview = isFetchingPreview,
            sessionEndedOrMissing = sessionEndedOrMissing,
            isAuthenticated = isAuthenticated,
            isJoining = isJoining,
            errorMessage = errorMessage,
            onDismiss = onDismiss,
            onWatch = onWatch,
            onJoin = onJoin,
            onSignIn = onSignIn,
        )
    }
}

@Composable
internal fun LiveRideJoinSheetContent(
    invite: LiveRideDeepLink,
    activity: LiveRideActivity,
    snapshot: LiveSessionSnapshot?,
    ridersCount: Int?,
    watchersCount: Int?,
    imperial: Boolean = false,
    isFetchingPreview: Boolean,
    sessionEndedOrMissing: Boolean,
    isAuthenticated: Boolean,
    isJoining: Boolean,
    errorMessage: String?,
    nowEpochMillis: Long = System.currentTimeMillis(),
    onDismiss: () -> Unit,
    onWatch: (sessionId: String) -> Unit,
    onJoin: (activity: LiveRideActivity, watchersCount: Int?) -> Unit,
    onSignIn: () -> Unit,
) {
    val strings = LocalAppStrings.current
    val isLight = MaterialTheme.colorScheme.background.red > 0.5f
    val hostFirstName = snapshot?.username
        ?.trim()
        ?.substringBefore(' ')
        ?.takeIf { it.isNotBlank() }
    val title = formatJoinTitle(activity, hostFirstName, strings)
    val subtitle = formatJoinSubtitle(activity, snapshot, imperial, nowEpochMillis, strings)
    val tileBg = if (isLight) Color(0xFFF1F5F9) else Color(0xFF1A222D)
    val tileBorder = if (isLight) Color(0xFFE2E8F0) else Color.White.copy(alpha = 0.08f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
    ) {
        // Top route preview header (#artboard-LiveJoin): < back · • Live pill · route/host marker
        LiveJoinPreviewHeader(
            activity = activity,
            snapshot = snapshot,
            hostFirstName = hostFirstName,
            showLivePill = !sessionEndedOrMissing,
            isLight = isLight,
            strings = strings,
            onDismiss = onDismiss,
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 18.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("live_join_subtitle"),
                    )
                }
            }

            if (isFetchingPreview) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = strings.liveViewerLoading,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!invite.canJoin && !sessionEndedOrMissing) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = tileBg,
                    border = BorderStroke(1.dp, tileBorder),
                ) {
                    Text(
                        text = strings.liveJoinWatchOnly,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("live_join_watch_only_badge"),
                    )
                }
            }

            // Icon count tiles (persona + riders, eye + watchers), plural strings in a11y only
            if (ridersCount != null || watchersCount != null) {
                val locale = Locale.getDefault()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ridersCount?.coerceAtLeast(0)?.let { riders ->
                        val a11y = String.format(locale, LiveRideCopy.activeSegmentTemplate(activity, strings), riders)
                        JoinStatTile(
                            icon = liveRideActivityIcon(activity),
                            count = riders,
                            a11yLabel = a11y,
                            background = tileBg,
                            border = tileBorder,
                            modifier = Modifier.weight(1f).testTag("live_join_riders_tile"),
                        )
                    }
                    watchersCount?.coerceAtLeast(0)?.let { watchers ->
                        val a11y = String.format(locale, strings.liveRideWatchingSegment, watchers)
                        JoinStatTile(
                            icon = Icons.Outlined.Visibility,
                            count = watchers,
                            a11yLabel = a11y,
                            background = tileBg,
                            border = tileBorder,
                            modifier = Modifier.weight(1f).testTag("live_join_watchers_tile"),
                        )
                    }
                }
            }

            if (sessionEndedOrMissing) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = tileBg,
                    border = BorderStroke(1.dp, tileBorder),
                ) {
                    Text(
                        text = strings.liveJoinEnded,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp)
                            .testTag("live_join_ended_notice"),
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }

            if (!sessionEndedOrMissing) {
                val sessionId = invite.sessionId?.takeIf { it.isNotBlank() }
                if (invite.canJoin) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (sessionId != null) {
                            OutlinedButton(
                                onClick = { onWatch(sessionId) },
                                enabled = !isJoining,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.5.dp, JoinBrandBlue),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp)
                                    .testTag("live_join_watch_button"),
                            ) {
                                Text(
                                    text = strings.liveRideWatchAction,
                                    color = if (isLight) JoinBrandBlue else Color(0xFF29B6F6),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Button(
                            onClick = {
                                if (isAuthenticated) {
                                    onJoin(activity, watchersCount)
                                } else {
                                    onSignIn()
                                }
                            },
                            enabled = !isJoining,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = JoinBrandBlue,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier
                                .weight(1.2f)
                                .heightIn(min = 50.dp)
                                .testTag("live_join_primary_button"),
                        ) {
                            if (isJoining) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                            } else {
                                Text(
                                    text = if (isAuthenticated) {
                                        LiveRideCopy.joinAction(activity, strings)
                                    } else {
                                        strings.liveRideSignInToJoin
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                } else if (sessionId != null) {
                    Button(
                        onClick = { onWatch(sessionId) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = JoinBrandBlue,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("live_join_watch_button"),
                    ) {
                        Text(
                            text = strings.liveRideWatchAction,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (invite.canJoin && !sessionEndedOrMissing) {
                Text(
                    text = strings.liveJoinNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LiveJoinPreviewHeader(
    activity: LiveRideActivity,
    snapshot: LiveSessionSnapshot?,
    hostFirstName: String?,
    showLivePill: Boolean,
    isLight: Boolean,
    strings: AppStrings,
    onDismiss: () -> Unit,
) {
    val bgColor = if (isLight) Color(0xFFEEF3F8) else Color(0xFF111827)
    val gridColor = if (isLight) Color(0xFFFFFFFF).copy(alpha = 0.85f) else Color.White.copy(alpha = 0.06f)
    val points = snapshot?.path.orEmpty()

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(176.dp)
            .background(bgColor),
    ) {
        val boxW = maxWidth
        val boxH = maxHeight
        val minLat = if (points.size >= 2) points.minOf { it.lat } else 0.0
        val maxLat = if (points.size >= 2) points.maxOf { it.lat } else 0.0
        val minLng = if (points.size >= 2) points.minOf { it.lng } else 0.0
        val maxLng = if (points.size >= 2) points.maxOf { it.lng } else 0.0
        val latSpan = (maxLat - minLat).takeIf { it > 0.00001 } ?: 0.002
        val lngSpan = (maxLng - minLng).takeIf { it > 0.00001 } ?: 0.002
        val lastFracX = if (points.size >= 2) 0.22f + ((points.last().lng - minLng) / lngSpan).toFloat() * 0.56f else 0.5f
        val lastFracY = if (points.size >= 2) 0.25f + (1f - ((points.last().lat - minLat) / latSpan).toFloat()) * 0.50f else 0.5f

        Canvas(modifier = Modifier.fillMaxSize()) {
            // Subtle map grid lines
            val cols = 5
            val rows = 3
            for (i in 1 until cols) {
                val x = size.width * i / cols
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
            }
            for (j in 1 until rows) {
                val y = size.height * j / rows
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
            }

            if (points.size >= 2) {
                val padX = size.width * 0.22f
                val padY = size.height * 0.25f
                val drawW = size.width - padX * 2f
                val drawH = size.height - padY * 2f
                val coords = points.map { pt ->
                    Offset(
                        x = padX + ((pt.lng - minLng) / lngSpan).toFloat() * drawW,
                        y = padY + (1f - ((pt.lat - minLat) / latSpan).toFloat()) * drawH,
                    )
                }
                val path = Path().apply {
                    coords.forEachIndexed { idx, pt ->
                        if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
                    }
                }
                drawPath(path, JoinBrandBlue, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
            }
        }

        if (points.size < 2) {
            Icon(
                imageVector = liveRideActivityIcon(activity),
                contentDescription = null,
                tint = JoinBrandBlue.copy(alpha = 0.42f),
                modifier = Modifier
                    .size(44.dp)
                    .align(Alignment.Center),
            )
        } else {
            val initial = (hostFirstName?.firstOrNull() ?: '•').uppercaseChar().toString()
            val badgeOffsetX = (boxW * lastFracX - 24.dp).coerceIn(12.dp, (boxW - 60.dp).coerceAtLeast(12.dp))
            val badgeOffsetY = (boxH * lastFracY - 17.dp).coerceIn(12.dp, (boxH - 58.dp).coerceAtLeast(12.dp))
            Column(
                modifier = Modifier.offset(x = badgeOffsetX, y = badgeOffsetY),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.White,
                    border = BorderStroke(2.5.dp, JoinBrandBlue),
                    modifier = Modifier.size(34.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = initial,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = JoinBrandBlue,
                        )
                    }
                }
                if (!hostFirstName.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF0F172A),
                    ) {
                        Text(
                            text = hostFirstName,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        // Top-left back button + Live pill
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = if (isLight) Color.White else Color(0xFF1F2937),
                shadowElevation = 2.dp,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = strings.cancel,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            if (showLivePill) {
                Surface(
                    shape = RoundedCornerShape(19.dp),
                    color = if (isLight) Color.White else Color(0xFF1F2937),
                    shadowElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(JoinLiveGreen),
                        )
                        Text(
                            text = strings.liveJoinLive,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JoinStatTile(
    icon: ImageVector,
    count: Int,
    a11yLabel: String,
    background: Color,
    border: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = background,
        border = BorderStroke(1.dp, border),
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = a11yLabel },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

internal fun formatJoinTitle(
    activity: LiveRideActivity,
    hostFirstName: String?,
    strings: AppStrings,
): String {
    if (!hostFirstName.isNullOrBlank()) {
        val template = when (activity.wordingFamily) {
            LiveRideActivity.WordingFamily.WALK -> strings.liveJoinTitleWalk
            LiveRideActivity.WordingFamily.RUN -> strings.liveJoinTitleRun
            LiveRideActivity.WordingFamily.RIDE -> strings.liveJoinTitleRide
            LiveRideActivity.WordingFamily.DRIVE -> strings.liveJoinTitleDrive
        }
        return String.format(Locale.getDefault(), template, hostFirstName)
    }
    return when (activity.wordingFamily) {
        LiveRideActivity.WordingFamily.WALK -> strings.liveJoinTitleNoNameWalk
        LiveRideActivity.WordingFamily.RUN -> strings.liveJoinTitleNoNameRun
        LiveRideActivity.WordingFamily.RIDE -> strings.liveJoinTitleNoNameRide
        LiveRideActivity.WordingFamily.DRIVE -> strings.liveJoinTitleNoNameDrive
    }
}

internal fun formatJoinSubtitle(
    activity: LiveRideActivity,
    snapshot: LiveSessionSnapshot?,
    imperial: Boolean,
    nowEpochMillis: Long,
    strings: AppStrings,
): String = buildList {
    add(strings.personaLabel(activity.toRidePersona()))
    snapshot?.let { snap ->
        formatJoinElapsedMinutes(snap, nowEpochMillis)?.let { add(it) }
        if (snap.path.size >= 2 || snap.totalDistanceMeters > 0.0) {
            add(snap.formatDistance(useMiles = imperial))
        }
    }
}.joinToString(" · ")

internal fun formatJoinElapsedMinutes(
    snapshot: LiveSessionSnapshot,
    nowEpochMillis: Long,
): String? {
    val startMs = LiveSessionViewerRepository.parseTimestampMs(snapshot.startedAt) ?: return null
    val endMs = LiveSessionViewerRepository.parseTimestampMs(snapshot.endedAt) ?: nowEpochMillis
    val totalMinutes = kotlin.math.max(0L, endMs - startMs) / 60_000L
    if (totalMinutes < 1L) return "< 1 min"
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours == 0L -> "$minutes min"
        minutes == 0L -> "$hours h"
        else -> "$hours h $minutes min"
    }
}
