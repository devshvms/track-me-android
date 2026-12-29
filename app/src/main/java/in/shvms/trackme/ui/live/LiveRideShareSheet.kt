package `in`.shvms.trackme.ui.live

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveRideRole
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveRideStatus
import `in`.shvms.trackme.data.remote.TrustedWatcher
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.domain.live.LiveRideLink
import `in`.shvms.trackme.domain.live.LiveShareDurations
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import java.util.Locale

private val LIVE_RIDE_DURATION_OPTIONS = LiveShareDurations.LIVE_RIDE_OPTIONS
private val BrandBlue = Color(0xFF0077B6)
private val BrandCyan = Color(0xFF29B6F6)
private val LiveGreen = Color(0xFF22C55E)
private val StopCoral = Color(0xFFEF4444)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveRideShareSheet(
    liveRideState: LiveRideState,
    activity: LiveRideActivity,
    isAuthenticated: Boolean,
    isRecordingActive: Boolean,
    trustedWatchers: List<TrustedWatcher>,
    notifyWatchersOnEnd: Boolean = true,
    notifiedWatchersCount: Int = liveRideState.notifiedWatchersCount,
    allowJoin: Boolean = liveRideState.allowsJoining,
    onToggleAllowJoin: (Boolean) -> Unit = {},
    onToggleNotifyWatchersOnEnd: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
    onStartLiveRide: (durationMinutes: Int, notifyWatchersOnEnd: Boolean) -> Unit,
    onStartRideWithoutLive: (() -> Unit)? = null,
    onStopOrLeave: () -> Unit,
    onShareLink: (url: String?) -> Unit,
    onCopyLink: (url: String?) -> Unit,
    onInviteWatcher: () -> Unit,
    onToggleWatcherAutoNotify: (uid: String, enabled: Boolean) -> Unit,
    onRemoveWatcher: (uid: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        LiveRideShareSheetContent(
            liveRideState = liveRideState,
            activity = activity,
            isAuthenticated = isAuthenticated,
            isRecordingActive = isRecordingActive,
            trustedWatchers = trustedWatchers,
            notifyWatchersOnEnd = notifyWatchersOnEnd,
            notifiedWatchersCount = notifiedWatchersCount,
            allowJoin = allowJoin,
            onToggleAllowJoin = onToggleAllowJoin,
            onToggleNotifyWatchersOnEnd = onToggleNotifyWatchersOnEnd,
            onDismiss = onDismiss,
            onStartLiveRide = onStartLiveRide,
            onStartRideWithoutLive = onStartRideWithoutLive,
            onStopOrLeave = onStopOrLeave,
            onShareLink = onShareLink,
            onCopyLink = onCopyLink,
            onInviteWatcher = onInviteWatcher,
            onToggleWatcherAutoNotify = onToggleWatcherAutoNotify,
            onRemoveWatcher = onRemoveWatcher,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveRideShareSheetContent(
    liveRideState: LiveRideState,
    activity: LiveRideActivity,
    isAuthenticated: Boolean,
    isRecordingActive: Boolean,
    trustedWatchers: List<TrustedWatcher>,
    notifyWatchersOnEnd: Boolean = true,
    notifiedWatchersCount: Int = liveRideState.notifiedWatchersCount,
    allowJoin: Boolean = liveRideState.allowsJoining,
    onToggleAllowJoin: (Boolean) -> Unit = {},
    onToggleNotifyWatchersOnEnd: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
    onStartLiveRide: (durationMinutes: Int, notifyWatchersOnEnd: Boolean) -> Unit,
    onStartRideWithoutLive: (() -> Unit)? = null,
    onStopOrLeave: () -> Unit,
    onShareLink: (url: String?) -> Unit,
    onCopyLink: (url: String?) -> Unit,
    onInviteWatcher: () -> Unit,
    onToggleWatcherAutoNotify: (uid: String, enabled: Boolean) -> Unit,
    onRemoveWatcher: (uid: String) -> Unit,
) {
    val strings = LocalAppStrings.current
    val isLight = MaterialTheme.colorScheme.background.red > 0.5f
    var selectedDurationMinutes by rememberSaveable { mutableIntStateOf(LiveShareDurations.LIVE_RIDE_DEFAULT_MINUTES) }
    var shareLiveEnabled by rememberSaveable { mutableStateOf(true) }
    var localNotifyWatchers by rememberSaveable { mutableStateOf(notifyWatchersOnEnd) }
    var linkCopied by rememberSaveable { mutableStateOf(false) }
    var watchersExpanded by rememberSaveable { mutableStateOf(false) }
    var watcherToRemove by remember { mutableStateOf<TrustedWatcher?>(null) }

    val isActive = liveRideState.isActive
    val isStarting = liveRideState.status == LiveRideStatus.STARTING
    val isJoinedRider = isActive && liveRideState.role == LiveRideRole.JOINED_RIDER
    val showsLetJoin = !isJoinedRider &&
        (!isActive || `in`.shvms.trackme.domain.live.LiveRideLink.carriesJoinToken(liveRideState.shareLink))
    val effectiveActivity = if (isActive) liveRideState.activity else activity
    val effectiveNotify = if (isActive) notifyWatchersOnEnd else localNotifyWatchers
    val notifyRecipientsCount = if (isActive) {
        notifiedWatchersCount.coerceAtLeast(0)
    } else {
        trustedWatchers.count { it.autoNotify }.coerceAtMost(5)
    }
    val effectiveShareUrl = remember(isActive, allowJoin, liveRideState.shareLink, liveRideState.sessionId) {
        effectiveShareUrl(
            shareLink = liveRideState.shareLink,
            sessionId = liveRideState.sessionId,
            allowJoin = allowJoin,
        )
    }
    val displayShareUrl = remember(effectiveShareUrl) {
        effectiveShareUrl
            ?.substringAfter("://", effectiveShareUrl)
            ?.substringBefore('#')
            .orEmpty()
    }

    val isWatchOnlyCopy = if (isActive) {
        !LiveRideLink.carriesJoinToken(effectiveShareUrl)
    } else {
        !allowJoin
    }
    val cardBg = if (isLight) Color(0xFFF1F5F9) else Color(0xFF1A222D)
    val linkBoxBg = if (isLight) Color(0xFFF1F5F9) else Color(0xFF161D26)
    val dividerColor = if (isLight) Color(0xFFE2E8F0) else Color.White.copy(alpha = 0.08f)
    val accentBlue = if (isLight) BrandBlue else BrandCyan

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Header: "Share this ride" + round × close button (#artboard-LiveShare)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = strings.liveShareTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = if (isLight) Color(0xFFE2E8F0) else Color(0xFF283240),
                modifier = Modifier.size(36.dp).testTag("live_share_close"),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = strings.cancel,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Activity-specific body copy (watch-only when E1 fallback or "Let friends join" is off)
        Text(
            text = liveShareBodyCopy(effectiveActivity, strings, watchOnly = isWatchOnlyCopy),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!isAuthenticated) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = cardBg,
            ) {
                Text(
                    text = strings.liveShareAuthRequired,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }
        }

        if (isActive) {
            // Link box (never flashes #fragment token) + Copy button
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = linkBoxBg,
                border = BorderStroke(1.dp, dividerColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = displayShareUrl,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).testTag("live_share_url_display"),
                    )
                    Surface(
                        onClick = {
                            if (!effectiveShareUrl.isNullOrBlank()) {
                                linkCopied = true
                                onCopyLink(effectiveShareUrl)
                            }
                        },
                        enabled = !effectiveShareUrl.isNullOrBlank(),
                        shape = RoundedCornerShape(10.dp),
                        color = if (isLight) Color(0xFFE2E8F0) else Color(0xFF283444),
                        modifier = Modifier.heightIn(min = 38.dp).testTag("live_share_copy_button"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = if (linkCopied) strings.liveShareCopied else strings.liveShareCopy,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            // Full-width Share link button (person + waves icon)
            Button(
                onClick = { onShareLink(effectiveShareUrl) },
                enabled = !effectiveShareUrl.isNullOrBlank(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isLight) BrandBlue else BrandCyan,
                    contentColor = if (isLight) Color.White else Color(0xFF0A1924),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("live_share_link_button"),
            ) {
                Icon(Icons.Outlined.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = strings.liveShareLink,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        } else {
            if (!isRecordingActive && onStartRideWithoutLive != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cardBg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = strings.liveRideShareLiveSwitch,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = shareLiveEnabled,
                            onCheckedChange = { shareLiveEnabled = it },
                            colors = liveSwitchColors(accentBlue),
                        )
                    }
                }
            }

            if (isRecordingActive || shareLiveEnabled) {
                Text(
                    text = strings.liveShareDurationLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LIVE_RIDE_DURATION_OPTIONS.forEach { minutes ->
                        FilterChip(
                            selected = selectedDurationMinutes == minutes,
                            onClick = { selectedDurationMinutes = minutes },
                            label = { Text(formatDurationChip(minutes, strings)) },
                            modifier = Modifier.testTag("live_ride_duration_$minutes"),
                        )
                    }
                }
                Text(
                    text = if (LiveShareDurations.isLiveRideUntilRideStops(selectedDurationMinutes)) {
                        strings.liveRideUntilRideStopsNote
                    } else {
                        strings.liveRideDurationLimitNote
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("live_ride_duration_note"),
                )
            }
        }

        // Grouped controls card (host/setup only): Let friends join (when joinable) · Notify trusted watchers · Manage row.
        // Joined riders see only the link, counts, and Leave (Product 27 Dec 07:05 item 4).
        if (!isJoinedRider && (isActive || isRecordingActive || shareLiveEnabled)) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cardBg,
                border = BorderStroke(1.dp, dividerColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (showsLetJoin) {
                        SwitchSettingRow(
                            title = strings.liveShareLetJoin,
                            subtitle = strings.liveShareLetJoinSub,
                            checked = allowJoin,
                            accentColor = accentBlue,
                            tag = "live_share_allow_join_switch",
                            onCheckedChange = { enabled ->
                                onToggleAllowJoin(enabled)
                                linkCopied = false
                            },
                        )
                    }

                    if (notifyRecipientsCount > 0) {
                        if (showsLetJoin) {
                            HorizontalDivider(color = dividerColor)
                        }
                        val notifySubtitle = formatNotifyWatchersSub(notifyRecipientsCount, strings)
                        SwitchSettingRow(
                            title = strings.liveShareNotify,
                            subtitle = notifySubtitle,
                            checked = effectiveNotify,
                            accentColor = accentBlue,
                            tag = "live_share_notify_switch",
                            onCheckedChange = { enabled ->
                                if (isActive) {
                                    onToggleNotifyWatchersOnEnd(enabled)
                                } else {
                                    localNotifyWatchers = enabled
                                }
                            },
                        )
                    }

                    if (showsLetJoin || notifyRecipientsCount > 0) {
                        HorizontalDivider(color = dividerColor)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { watchersExpanded = !watchersExpanded }
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("live_share_manage_watchers"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = strings.liveShareManageWatchers,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = accentBlue,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = if (watchersExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    AnimatedVisibility(visible = watchersExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 12.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HorizontalDivider(color = dividerColor)
                            if (trustedWatchers.isEmpty()) {
                                Text(
                                    text = strings.trustedWatchersEmpty,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                trustedWatchers.forEach { watcher ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = watcher.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Switch(
                                            checked = watcher.autoNotify,
                                            onCheckedChange = { enabled -> onToggleWatcherAutoNotify(watcher.uid, enabled) },
                                            colors = liveSwitchColors(accentBlue),
                                        )
                                        IconButton(onClick = { watcherToRemove = watcher }) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = strings.trustedWatchersRemove,
                                            )
                                        }
                                    }
                                }
                            }
                            TextButton(
                                onClick = onInviteWatcher,
                                enabled = isAuthenticated,
                                modifier = Modifier.align(Alignment.Start),
                            ) {
                                Icon(Icons.Default.PersonAdd, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.trustedWatchersAddCta)
                            }
                        }
                    }
                }
            }
        }

        if (isActive) {
            // Footer: green dot + icon counts (left) · red Stop sharing (right)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                LiveRideIconCounts(
                    activity = effectiveActivity,
                    ridersCount = liveRideState.ridersCount,
                    watchersCount = liveRideState.watchersCount,
                    showLiveDot = true,
                    strings = strings,
                )
                TextButton(
                    onClick = {
                        onStopOrLeave()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("live_share_stop_button"),
                ) {
                    Text(
                        text = if (liveRideState.role == LiveRideRole.JOINED_RIDER) {
                            strings.liveRideLeaveSession
                        } else {
                            strings.liveShareStop
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = StopCoral,
                    )
                }
            }
        } else {
            Button(
                onClick = {
                    if (!isRecordingActive && !shareLiveEnabled && onStartRideWithoutLive != null) {
                        onStartRideWithoutLive()
                    } else {
                        onStartLiveRide(selectedDurationMinutes, effectiveNotify)
                    }
                    onDismiss()
                },
                enabled = isStarting.not() && (isAuthenticated || (!isRecordingActive && !shareLiveEnabled && onStartRideWithoutLive != null)),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isLight) BrandBlue else BrandCyan,
                    contentColor = if (isLight) Color.White else Color(0xFF0A1924),
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
            ) {
                if (isStarting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = if (!isRecordingActive && !shareLiveEnabled && onStartRideWithoutLive != null) {
                            strings.startRideAction
                        } else if (!isRecordingActive) {
                            strings.liveRideStartAndShare
                        } else {
                            strings.liveRideCardCta
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    watcherToRemove?.let { watcher ->
        AlertDialog(
            onDismissRequest = { watcherToRemove = null },
            title = { Text(strings.trustedWatchersRemoveConfirmTitle) },
            text = {
                Text(
                    String.format(
                        Locale.getDefault(),
                        strings.trustedWatchersRemoveConfirmMessage,
                        watcher.displayName.ifBlank { strings.unknown },
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveWatcher(watcher.uid)
                        watcherToRemove = null
                    },
                ) {
                    Text(strings.trustedWatchersRemove)
                }
            },
            dismissButton = {
                TextButton(onClick = { watcherToRemove = null }) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

@Composable
private fun SwitchSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accentColor: Color,
    tag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = liveSwitchColors(accentColor),
            modifier = Modifier.testTag(tag),
        )
    }
}

@Composable
private fun liveSwitchColors(accentColor: Color) = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = accentColor,
    checkedBorderColor = accentColor,
)

@Composable
internal fun LiveRideIconCounts(
    activity: LiveRideActivity,
    ridersCount: Int?,
    watchersCount: Int?,
    showLiveDot: Boolean,
    strings: AppStrings,
    modifier: Modifier = Modifier,
) {
    val locale = Locale.getDefault()
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showLiveDot) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(LiveGreen),
            )
        }
        ridersCount?.coerceAtLeast(0)?.let { riders ->
            val a11y = String.format(locale, LiveRideCopy.activeSegmentTemplate(activity, strings), riders)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .semantics(mergeDescendants = true) { contentDescription = a11y }
                    .testTag("live_count_riders"),
            ) {
                Icon(
                    imageVector = liveRideActivityIcon(activity),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = riders.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        watchersCount?.coerceAtLeast(0)?.let { watchers ->
            val a11y = String.format(locale, strings.liveRideWatchingSegment, watchers)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .semantics(mergeDescendants = true) { contentDescription = a11y }
                    .testTag("live_count_watchers"),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Visibility,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = watchers.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

internal fun effectiveShareUrl(
    shareLink: String?,
    sessionId: String?,
    allowJoin: Boolean,
): String? {
    if (allowJoin) return shareLink
    if (!sessionId.isNullOrBlank()) {
        return LiveRideLink.buildShareUrl(sessionId = sessionId, inviteToken = null)
    }
    return shareLink?.substringBefore('#')?.takeIf { it.isNotBlank() }
}

internal fun formatLiveRideShareMessage(
    activity: LiveRideActivity,
    shareLink: String,
    strings: AppStrings,
): String = if (LiveRideLink.carriesJoinToken(shareLink)) {
    val noun = `in`.shvms.trackme.domain.live.LiveRideCopy.liveNoun(activity, strings)
    String.format(Locale.getDefault(), strings.liveRideShareMessage, noun, shareLink)
} else {
    String.format(Locale.getDefault(), strings.liveShareMessageWatchOnly, shareLink)
}

internal fun liveShareBodyCopy(
    activity: LiveRideActivity,
    strings: AppStrings,
    watchOnly: Boolean = false,
): String =
    if (watchOnly) {
        strings.liveShareBodyWatchOnly
    } else {
        when (activity.wordingFamily) {
            LiveRideActivity.WordingFamily.WALK -> strings.liveShareBodyWalk
            LiveRideActivity.WordingFamily.RUN -> strings.liveShareBodyRun
            LiveRideActivity.WordingFamily.RIDE -> strings.liveShareBodyRide
            LiveRideActivity.WordingFamily.DRIVE -> strings.liveShareBodyDrive
        }
    }

internal fun formatNotifyWatchersSub(count: Int, strings: AppStrings): String {
    val safe = count.coerceAtLeast(1)
    val template = if (safe == 1) strings.liveShareNotifySubOne else strings.liveShareNotifySubOther
    return String.format(Locale.getDefault(), template, safe)
}

internal fun liveRideActivityIcon(activity: LiveRideActivity): ImageVector = when (activity) {
    LiveRideActivity.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
    LiveRideActivity.RUN -> Icons.AutoMirrored.Filled.DirectionsRun
    LiveRideActivity.CYCLE, LiveRideActivity.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike
    LiveRideActivity.CAR -> Icons.Default.DirectionsCar
}

private fun formatDurationChip(minutes: Int, strings: AppStrings): String =
    if (LiveShareDurations.isLiveRideUntilRideStops(minutes)) {
        strings.liveShareUntilRideStops
    } else if (minutes >= 60 && minutes % 60 == 0) {
        String.format(Locale.getDefault(), strings.liveShareDurationHoursShort, minutes / 60)
    } else {
        String.format(Locale.getDefault(), strings.liveShareIntervalMinutesShort, minutes)
    }
