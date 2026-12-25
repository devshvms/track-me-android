package `in`.shvms.trackme.ui.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveSessionFetchResult
import `in`.shvms.trackme.data.remote.LiveSessionSnapshot
import `in`.shvms.trackme.data.remote.LiveSessionViewerRepository
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveRideJoinSheet(
    invite: LiveRideDeepLink,
    repository: LiveSessionViewerRepository,
    isAuthenticated: Boolean,
    isJoining: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onWatch: (sessionId: String) -> Unit,
    onJoin: (activity: LiveRideActivity, watchersCount: Int?) -> Unit,
    onSignIn: () -> Unit,
) {
    val strings = LocalAppStrings.current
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
    val countsLabel = LiveRideCopy.formatCounts(
        activity = activity,
        riders = ridersCount,
        watchers = watchersCount,
        strings = strings,
    )
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        LiveRideJoinSheetContent(
            invite = invite,
            activity = activity,
            snapshot = snapshot,
            countsLabel = countsLabel,
            watchersCount = watchersCount,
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
    countsLabel: String?,
    watchersCount: Int?,
    isFetchingPreview: Boolean,
    sessionEndedOrMissing: Boolean,
    isAuthenticated: Boolean,
    isJoining: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onWatch: (sessionId: String) -> Unit,
    onJoin: (activity: LiveRideActivity, watchersCount: Int?) -> Unit,
    onSignIn: () -> Unit,
) {
    val strings = LocalAppStrings.current
    Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = activityIcon(activity),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    val hostTitle = snapshot?.username?.takeIf { it.isNotBlank() }?.let { host ->
                        String.format(
                            Locale.getDefault(),
                            strings.liveRideHostLiveHeader,
                            host,
                            LiveRideCopy.liveNoun(activity, strings),
                        )
                    } ?: LiveRideCopy.liveNoun(activity, strings)
                    Text(
                        text = hostTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (countsLabel != null) {
                        Text(
                            text = countsLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else if (!invite.canJoin) {
                        Text(
                            text = strings.liveRideWatchOnlyBadge,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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

            if (sessionEndedOrMissing) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = strings.liveViewerExpiredNotice,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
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

            if (invite.canJoin) {
                Text(
                    text = strings.liveRideJoinConsent,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (invite.canJoin && !sessionEndedOrMissing) {
                    Button(
                        onClick = {
                            if (isAuthenticated) {
                                onJoin(activity, watchersCount)
                            } else {
                                onSignIn()
                            }
                        },
                        enabled = !isJoining,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        if (isJoining) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text(
                                text = if (isAuthenticated) {
                                    LiveRideCopy.joinAction(activity, strings)
                                } else {
                                    strings.liveRideSignInToJoin
                                },
                            )
                        }
                    }
                }

                invite.sessionId?.takeIf { it.isNotBlank() && !sessionEndedOrMissing }?.let { sessionId ->
                    val watchAction = { onWatch(sessionId) }
                    if (invite.canJoin) {
                        OutlinedButton(
                            onClick = watchAction,
                            enabled = !isJoining,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.Visibility, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.liveRideWatchAction)
                        }
                    } else {
                        Button(
                            onClick = watchAction,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.Visibility, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(strings.liveRideWatchAction)
                        }
                    }
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(strings.cancel)
                }
            }
        }
}

private fun activityIcon(activity: LiveRideActivity): ImageVector = when (activity) {
    LiveRideActivity.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
    LiveRideActivity.RUN -> Icons.AutoMirrored.Filled.DirectionsRun
    LiveRideActivity.CYCLE, LiveRideActivity.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike
    LiveRideActivity.CAR -> Icons.Default.DirectionsCar
}
