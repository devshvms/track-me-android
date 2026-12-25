package `in`.shvms.trackme.ui.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveRideRole
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveRideStatus
import `in`.shvms.trackme.data.remote.TrustedWatcher
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.theme.TrackMeRed
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import java.util.Locale

private val LIVE_RIDE_DURATION_OPTIONS = listOf(30, 60, 120, 240)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveRideShareSheet(
    liveRideState: LiveRideState,
    activity: LiveRideActivity,
    isAuthenticated: Boolean,
    isRecordingActive: Boolean,
    trustedWatchers: List<TrustedWatcher>,
    onDismiss: () -> Unit,
    onStartLiveRide: (durationMinutes: Int, notifyWatchersOnEnd: Boolean) -> Unit,
    onStartRideWithoutLive: (() -> Unit)? = null,
    onStopOrLeave: () -> Unit,
    onShareLink: () -> Unit,
    onCopyLink: () -> Unit,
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
    onDismiss: () -> Unit,
    onStartLiveRide: (durationMinutes: Int, notifyWatchersOnEnd: Boolean) -> Unit,
    onStartRideWithoutLive: (() -> Unit)? = null,
    onStopOrLeave: () -> Unit,
    onShareLink: () -> Unit,
    onCopyLink: () -> Unit,
    onInviteWatcher: () -> Unit,
    onToggleWatcherAutoNotify: (uid: String, enabled: Boolean) -> Unit,
    onRemoveWatcher: (uid: String) -> Unit,
) {
    val strings = LocalAppStrings.current
    var selectedDurationMinutes by rememberSaveable { mutableIntStateOf(60) }
    var shareLiveEnabled by rememberSaveable { mutableStateOf(true) }
    var notifyWatchersOnEnd by rememberSaveable { mutableStateOf(true) }
    var watcherToRemove by remember { mutableStateOf<TrustedWatcher?>(null) }

    val isActive = liveRideState.isActive
    val isStarting = liveRideState.status == LiveRideStatus.STARTING
    val effectiveActivity = if (isActive) liveRideState.activity else activity
    val countsLabel = LiveRideCopy.formatCounts(
        activity = effectiveActivity,
        riders = liveRideState.ridersCount,
        watchers = liveRideState.watchersCount,
        strings = strings,
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .navigationBarsPadding()
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Sensors,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.liveRideTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = LiveRideCopy.liveNoun(effectiveActivity, strings),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Text(
            text = strings.liveRideSubtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!isAuthenticated) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = countsLabel ?: LiveRideCopy.liveNoun(effectiveActivity, strings),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    liveRideState.shareLink?.let { url ->
                        Text(
                            text = url,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onShareLink,
                            enabled = !liveRideState.shareLink.isNullOrBlank(),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.Share, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.shareLink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onCopyLink,
                            enabled = !liveRideState.shareLink.isNullOrBlank(),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.copyLink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            Button(
                onClick = {
                    onStopOrLeave()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = TrackMeRed,
                    contentColor = Color.White,
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Default.Stop, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (liveRideState.role == LiveRideRole.JOINED_RIDER) {
                        strings.liveRideLeaveSession
                    } else {
                        strings.liveRideStopSharing
                    },
                )
            }
        } else {
            if (!isRecordingActive && onStartRideWithoutLive != null) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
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
                        )
                    }
                }
                Text(
                    text = strings.liveRideDurationLimitNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(
                onClick = {
                    if (!isRecordingActive && !shareLiveEnabled && onStartRideWithoutLive != null) {
                        onStartRideWithoutLive()
                    } else {
                        onStartLiveRide(selectedDurationMinutes, notifyWatchersOnEnd)
                    }
                    onDismiss()
                },
                enabled = isStarting.not() && (isAuthenticated || (!isRecordingActive && !shareLiveEnabled && onStartRideWithoutLive != null)),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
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
                    )
                }
            }
        }

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = strings.trustedWatchersTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onInviteWatcher,
                enabled = isAuthenticated,
            ) {
                Icon(Icons.Default.PersonAdd, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(strings.trustedWatchersAddCta)
            }
        }

        if (trustedWatchers.isEmpty()) {
            Text(
                text = strings.trustedWatchersEmpty,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            trustedWatchers.forEach { watcher ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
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

private fun formatDurationChip(minutes: Int, strings: AppStrings): String =
    if (minutes >= 60 && minutes % 60 == 0) {
        String.format(Locale.getDefault(), strings.liveShareDurationHoursShort, minutes / 60)
    } else {
        String.format(Locale.getDefault(), strings.liveShareIntervalMinutesShort, minutes)
    }
