package `in`.shvms.trackme.ui.home.components

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.tween
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.data.remote.LiveShareStatus
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.model.usesPace
import `in`.shvms.trackme.domain.processor.TrackingV2Snapshot
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.theme.CyanBright
import `in`.shvms.trackme.theme.LocalTrackMeElevation
import `in`.shvms.trackme.theme.LocalTrackMeMotion
import `in`.shvms.trackme.theme.SuccessGreen
import `in`.shvms.trackme.theme.TrackMeOrange
import `in`.shvms.trackme.theme.TrackMeRed
import `in`.shvms.trackme.ui.components.HapticFeedbackUtils.triggerPhysicalVibrate
import `in`.shvms.trackme.ui.components.icon
import `in`.shvms.trackme.ui.home.LiveRideMetricFormatter
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TASK-228: one pill, for every pill on the ride HUD.
 *
 * Icons are `Icon` composables here, and the label is always a string key.
 */
@Composable
private fun HudPill(
    text: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    shadowElevation: Dp = 2.dp,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    val content: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .defaultMinSize(minHeight = 24.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    // onClick on the Surface so the press indication is clipped to the pill's corners rather than
    // flashing as a rectangle behind it.
    if (onClick == null) {
        Surface(
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            shadowElevation = shadowElevation,
            modifier = modifier,
            content = content,
        )
    } else {
        Surface(
            onClick = onClick,
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            shadowElevation = shadowElevation,
            modifier = modifier,
            content = content,
        )
    }
}

internal object RideControlAccessibility {
    fun pauseToggleContentDescription(
        isPaused: Boolean,
        strings: `in`.shvms.trackme.ui.localization.AppStrings
    ): String = if (isPaused) strings.resumeTracking else strings.pauseTracking

    fun pauseToggleStateDescription(
        isPaused: Boolean,
        strings: `in`.shvms.trackme.ui.localization.AppStrings
    ): String = if (isPaused) strings.statusPaused else strings.statusRecording

    fun stopContentDescription(strings: `in`.shvms.trackme.ui.localization.AppStrings): String =
        strings.stopTracking

    fun stopStateDescription(
        isStopping: Boolean,
        strings: `in`.shvms.trackme.ui.localization.AppStrings
    ): String = if (isStopping) strings.rideStopped else strings.rideInProgress
}

/**
 * TASK-469 (SCOPE_1.9.8 §15): Top-left status pills over the active ride map.
 *
 * Shows GPS with accuracy (or GPS/storage warnings), Auto-pause, Hands-free, plus PiP/Offline when
 * relevant. During a live ride, the Live chip with counts sits directly beneath them and opens the
 * share sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActiveRideMapStatusColumn(
    trackingState: TrackingState,
    gpsAccuracyMeters: Float?,
    imperialUnits: Boolean,
    timeSinceLastGps: Long,
    isAutoPaused: Boolean,
    autoPauseEnabled: Boolean,
    autoTripChainingEnabled: Boolean,
    isCurrentRideAutoStarted: Boolean,
    isOffline: Boolean,
    groupPresencePillShown: Boolean,
    pipEligible: Boolean,
    onEnterPiP: (() -> Unit)?,
    liveRideEnabled: Boolean,
    liveRideState: LiveRideState,
    liveShareState: LiveShareState,
    showBackToBroadcastPill: Boolean,
    onOpenLiveRideSheet: (() -> Unit)?,
    onSendShare: () -> Unit,
    onBackToBroadcastHud: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val elevation = LocalTrackMeElevation.current
    val context = LocalContext.current
    val isOsPowerSave = remember(context) {
        (context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isPowerSaveMode == true
    }
    val batteryManager = remember(context) {
        context.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
    }
    val batteryLevel = remember(batteryManager) {
        batteryManager?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
    }
    val isPowerSaveActive = remember(isOsPowerSave, batteryLevel) {
        `in`.shvms.trackme.data.remote.LiveShareManager.isEffectivePowerSave(isOsPowerSave, batteryLevel)
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (trackingState == TrackingState.GPS_LOST ||
                trackingState == TrackingState.GPS_DISABLED ||
                trackingState == TrackingState.STORAGE_LOW
            ) {
                val lostSeconds = (timeSinceLastGps / 1000L).coerceAtLeast(1L)
                HudPill(
                    text = when (trackingState) {
                        TrackingState.STORAGE_LOW -> strings.hudStorageLowPill
                        TrackingState.GPS_DISABLED -> String.format(
                            Locale.getDefault(),
                            strings.hudLocationDisabledPill,
                            lostSeconds.toString()
                        )
                        else -> String.format(
                            Locale.getDefault(),
                            strings.hudGpsLostPill,
                            lostSeconds.toString()
                        )
                    },
                    icon = Icons.Default.WarningAmber,
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                    shadowElevation = elevation.mapOverlay,
                    onClick = {
                        val settingsAction = if (trackingState == TrackingState.STORAGE_LOW) {
                            android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                        } else {
                            android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        }
                        context.startActivity(android.content.Intent(settingsAction))
                    },
                )
            } else {
                HudPill(
                    text = LiveRideMetricFormatter.gpsAccuracyLabel(gpsAccuracyMeters, imperialUnits),
                    icon = Icons.Default.GpsFixed,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowElevation = elevation.mapOverlay,
                )
            }

            if (isAutoPaused) {
                HudPill(
                    text = strings.hudAutoPausedPill,
                    icon = Icons.Default.Pause,
                    containerColor = TrackMeOrange,
                    contentColor = Color.Black,
                    shadowElevation = elevation.mapOverlay,
                )
            } else if (trackingState == TrackingState.PAUSED) {
                HudPill(
                    text = strings.statusPaused,
                    icon = Icons.Default.Pause,
                    containerColor = TrackMeOrange,
                    contentColor = Color.Black,
                    shadowElevation = elevation.mapOverlay,
                )
            } else if (autoPauseEnabled) {
                HudPill(
                    text = strings.autoPauseLabel,
                    icon = Icons.Default.PauseCircleOutline,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowElevation = elevation.mapOverlay,
                )
            }

            if (autoTripChainingEnabled) {
                HudPill(
                    text = strings.hudHandsFreePill,
                    icon = Icons.Default.AutoAwesome,
                    containerColor = if (isCurrentRideAutoStarted) {
                        CyanBright
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (isCurrentRideAutoStarted) {
                        Color.Black
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    shadowElevation = elevation.mapOverlay,
                )
            }

            if (pipEligible && onEnterPiP != null) {
                HudPill(
                    text = "PiP",
                    icon = Icons.Default.PictureInPictureAlt,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shadowElevation = elevation.mapOverlay,
                    modifier = Modifier.semantics {
                        contentDescription = strings.pipDashboardTitle
                    },
                    onClick = onEnterPiP,
                )
            }

            if (isOffline && !groupPresencePillShown) {
                HudPill(
                    text = strings.hudOfflineShieldPill,
                    icon = Icons.Default.Shield,
                    containerColor = SuccessGreen,
                    contentColor = Color.Black,
                    shadowElevation = elevation.mapOverlay,
                )
            }
        }

        // Live chip with counts sits under the status pills and opens the share sheet (§15).
        if (liveRideEnabled && liveRideState.isActive) {
            val countsLabel = LiveRideCopy.formatCounts(
                activity = liveRideState.activity,
                riders = liveRideState.ridersCount,
                watchers = liveRideState.watchersCount,
                strings = strings,
            ) ?: LiveRideCopy.liveNoun(liveRideState.activity, strings)
            HudPill(
                text = countsLabel,
                icon = Icons.Default.Sensors,
                containerColor = CyanBright,
                contentColor = Color.Black,
                shadowElevation = elevation.mapOverlay,
                onClick = onOpenLiveRideSheet ?: onSendShare,
            )
            if (isPowerSaveActive) {
                HudPill(
                    text = strings.hudPowerSavingPill,
                    icon = Icons.Default.BatteryAlert,
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color.Black,
                    shadowElevation = elevation.mapOverlay,
                )
            }
        } else if (liveShareState.status == LiveShareStatus.ACTIVE) {
            val baseText = if (showBackToBroadcastPill) {
                strings.liveShareBackToBroadcastHud
            } else {
                strings.hudLiveSharingPill
            }
            val pillText = if (liveShareState.activeViewers > 0) {
                "$baseText · ${liveShareState.activeViewers}"
            } else {
                baseText
            }
            HudPill(
                text = pillText,
                icon = Icons.Default.Sensors,
                containerColor = CyanBright,
                contentColor = Color.Black,
                shadowElevation = elevation.mapOverlay,
                onClick = if (showBackToBroadcastPill) onBackToBroadcastHud else onSendShare,
            )
            if (isPowerSaveActive) {
                HudPill(
                    text = strings.hudPowerSavingPill,
                    icon = Icons.Default.BatteryAlert,
                    containerColor = Color(0xFFF59E0B),
                    contentColor = Color.Black,
                    shadowElevation = elevation.mapOverlay,
                )
            }
        }
    }
}

@Composable
fun ActiveRideHudPanel(
    trackingState: TrackingState,
    distanceText: String,
    durationText: String,
    /** Total wall-clock time since the ride started, including paused segments. */
    elapsedDurationText: String,
    elapsedDurationMillis: Long = 0L,
    speedText: String,
    avgSpeedText: String = "0.0 km/h",
    /** Shown instead of [speedText] for personas where [usesPace] holds — walk and run. */
    paceText: String,
    avgPaceText: String = "--:-- /km",
    rideStartTimeMillis: Long? = null,
    v1DistanceMeters: Float = 0f,
    v1SpeedMetersPerSecond: Float = 0f,
    debugV2Snapshot: TrackingV2Snapshot? = null,
    selectedPersona: RidePersona,
    isAutoPaused: Boolean,
    timeSinceLastGps: Long,
    liveShareState: LiveShareState,
    isAuthenticated: Boolean,
    liveShareAuthRequired: String,
    isOffline: Boolean = false,
    pipEligible: Boolean = false,
    onEnterPiP: (() -> Unit)? = null,
    groupPresencePillShown: Boolean = false,
    onPauseToggle: () -> Unit,
    onStopRide: () -> Unit,
    onStartShare: () -> Unit,
    onStopShare: () -> Unit,
    onSendShare: () -> Unit,
    onCopyShare: () -> Unit,
    modifier: Modifier = Modifier,
    showBackToBroadcastPill: Boolean = false,
    onBackToBroadcastHud: () -> Unit = {},
    liveRideEnabled: Boolean = false,
    liveRideState: LiveRideState = LiveRideState(),
    onOpenLiveRideSheet: (() -> Unit)? = null,
) {
    val strings = LocalAppStrings.current
    val elevation = LocalTrackMeElevation.current
    val context = LocalContext.current
    var isTouchLocked by rememberSaveable { mutableStateOf(false) }

    val startTimeText = remember(rideStartTimeMillis, strings.hudStartedAt) {
        rideStartTimeMillis?.let { millis ->
            val formattedTime = DateFormat.getTimeFormat(context).format(Date(millis))
            String.format(Locale.getDefault(), strings.hudStartedAt, formattedTime)
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
        tonalElevation = elevation.level3,
        shadowElevation = elevation.level3,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Row 1: Activity + start time on the left; Share + Lock icon buttons on the right (§15).
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = selectedPersona.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.personaLabel(selectedPersona),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (startTimeText != null) {
                            Text(
                                text = startTimeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (liveRideEnabled && onOpenLiveRideSheet != null) {
                    val liveButtonActive = liveRideState.isActive
                    Surface(
                        onClick = {
                            if (!isTouchLocked) onOpenLiveRideSheet()
                        },
                        enabled = !isTouchLocked,
                        shape = CircleShape,
                        color = if (liveButtonActive) CyanBright else MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (liveButtonActive) Color.Black else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .size(48.dp)
                            .alpha(if (isTouchLocked) 0.4f else 1f)
                            .semantics {
                                contentDescription = strings.liveRideTitle
                                role = Role.Button
                                if (isTouchLocked) disabled()
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    InteractiveShareLocationButton(
                        liveShareState = liveShareState,
                        isAuthenticated = isAuthenticated,
                        onStartShare = {
                            if (!isTouchLocked) onStartShare()
                        },
                        onStopShare = {
                            if (!isTouchLocked) onStopShare()
                        },
                        onSendShare = {
                            if (!isTouchLocked) onSendShare()
                        },
                        onCopyShare = {
                            if (!isTouchLocked) onCopyShare()
                        },
                        enabled = !isTouchLocked,
                        modifier = Modifier
                            .size(48.dp)
                            .alpha(if (isTouchLocked) 0.4f else 1f),
                    )
                }

                Surface(
                    onClick = {
                        if (!isTouchLocked) isTouchLocked = true
                    },
                    enabled = !isTouchLocked,
                    shape = CircleShape,
                    color = if (isTouchLocked) TrackMeOrange else MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = if (isTouchLocked) Color.Black else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics {
                            contentDescription = if (isTouchLocked) {
                                strings.hudTouchLockedPill
                            } else {
                                strings.hudTouchLockPill
                            }
                            role = Role.Button
                            if (isTouchLocked) disabled()
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isTouchLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Row 2: Duration and Distance, large (§15).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                LargeStatItem(
                    label = strings.duration,
                    value = durationText,
                    subValue = "${strings.total} $elapsedDurationText",
                    modifier = Modifier.weight(1f),
                )
                LargeStatItem(
                    label = strings.distance,
                    value = distanceText,
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))

            // Row 3: Pace (Walk/Run) OR Speed (Cycle/Bike/Car/Auto), each with its average. Never both (§15).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectedPersona.usesPace) {
                    SecondaryMetricItem(
                        label = strings.pace,
                        value = paceText,
                        alignment = Alignment.Start,
                    )
                    SecondaryMetricItem(
                        label = strings.avgPace,
                        value = avgPaceText,
                        alignment = Alignment.End,
                    )
                } else {
                    SecondaryMetricItem(
                        label = strings.speed,
                        value = speedText,
                        alignment = Alignment.Start,
                    )
                    SecondaryMetricItem(
                        label = strings.avgSpeed,
                        value = avgSpeedText,
                        alignment = Alignment.End,
                    )
                }
            }

            if (trackingState == TrackingState.TRACKING && v1DistanceMeters < 5f && elapsedDurationMillis >= 12_000L) {
                Text(
                    text = strings.hudStationaryHint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }

            if (!isAuthenticated) {
                Text(
                    text = liveShareAuthRequired,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }

            // Row 4: Pause and "Slide to finish" side by side, in today's slider style (§15).
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val isPaused = trackingState == TrackingState.PAUSED ||
                    trackingState == TrackingState.GPS_LOST ||
                    trackingState == TrackingState.GPS_DISABLED ||
                    trackingState == TrackingState.STORAGE_LOW
                UnifiedPauseStopPill(
                    isPaused = isPaused,
                    strings = strings,
                    enabled = !isTouchLocked,
                    onPauseToggle = {
                        if (!isTouchLocked) onPauseToggle()
                    },
                    onStopRide = {
                        if (!isTouchLocked) onStopRide()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .alpha(if (isTouchLocked) 0.35f else 1f),
                )

                if (isTouchLocked) {
                    TouchLockGuard(
                        strings = strings,
                        onUnlock = {
                            isTouchLocked = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LargeStatItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subValue: String? = null,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subValue != null) {
            Text(
                text = subValue,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SecondaryMetricItem(
    label: String,
    value: String,
    alignment: Alignment.Horizontal,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = alignment,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun UnifiedPauseStopPill(
    isPaused: Boolean,
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
    onPauseToggle: () -> Unit,
    onStopRide: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val dragOffset = remember { Animatable(0f, visibilityThreshold = 1f) }
    val pauseIconScale = remember { Animatable(1f) }
    val haptic = LocalHapticFeedback.current
    val motion = LocalTrackMeMotion.current
    val context = LocalContext.current
    var isStoppingAcknowledged by remember { mutableStateOf(false) }
    val controlsEnabled = enabled && !isStoppingAcknowledged

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: Pause / Resume button
        Surface(
            enabled = controlsEnabled,
            onClick = {
                if (controlsEnabled && dragOffset.value >= -10f) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    triggerPhysicalVibrate(context, 45L)
                    coroutineScope.launch {
                        pauseIconScale.animateTo(0.75f, motion.spatialFast.spec())
                        pauseIconScale.animateTo(1f, motion.spatialFast.spec())
                    }
                    onPauseToggle()
                }
            },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .weight(0.36f)
                .fillMaxHeight()
                .semantics(mergeDescendants = true) {
                    contentDescription = RideControlAccessibility.pauseToggleContentDescription(isPaused, strings)
                    stateDescription = RideControlAccessibility.pauseToggleStateDescription(isPaused, strings)
                    role = Role.Button
                    if (!controlsEnabled) {
                        disabled()
                    }
                },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .size(20.dp)
                        .scale(pauseIconScale.value),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isPaused) strings.hudResumeLabel else strings.unknownPauseLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Right: "Slide to finish" track in today's slider style (<< + white circle Stop thumb)
        BoxWithConstraints(
            modifier = Modifier
                .weight(0.64f)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(TrackMeRed),
        ) {
            val thumbGroupWidthDp = 72.dp
            val maxSlidePx = with(density) { (maxWidth - thumbGroupWidthDp).coerceAtLeast(1.dp).toPx() }

            fun requestStop() {
                if (!enabled || isStoppingAcknowledged) return
                isStoppingAcknowledged = true
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                triggerPhysicalVibrate(context, 80L)
                coroutineScope.launch {
                    // Timed choreography so stopping takes a predictable interval regardless of width.
                    dragOffset.animateTo(-maxSlidePx, animationSpec = tween(150))
                    delay(350)
                    onStopRide()
                }
            }

            // Track prompt
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 14.dp, end = thumbGroupWidthDp),
            ) {
                Text(
                    text = strings.hudSlideToFinish,
                    color = Color.White.copy(alpha = 0.92f),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 12.5.sp,
                        lineHeight = 14.sp,
                    ),
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Right-side sliding Stop handle
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .offset { IntOffset(dragOffset.value.roundToInt(), 0) }
                    .width(thumbGroupWidthDp)
                    .fillMaxHeight()
                    .padding(end = 4.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = RideControlAccessibility.stopContentDescription(strings)
                        stateDescription = RideControlAccessibility.stopStateDescription(isStoppingAcknowledged, strings)
                        role = Role.Button
                        if (!controlsEnabled) {
                            disabled()
                        } else {
                            onClick(label = strings.stopRideAction) {
                                requestStop()
                                true
                            }
                        }
                    }
                    .clickable(enabled = controlsEnabled) {
                        if (controlsEnabled) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            triggerPhysicalVibrate(context, 35L)
                            coroutineScope.launch {
                                dragOffset.animateTo(-maxSlidePx * 0.45f, animationSpec = motion.spatialBounded.spec())
                                dragOffset.animateTo(0f, animationSpec = motion.spatialBounded.spec())
                            }
                        }
                    }
                    .draggable(
                        enabled = controlsEnabled,
                        orientation = Orientation.Horizontal,
                        state = rememberDraggableState { delta ->
                            coroutineScope.launch {
                                if (controlsEnabled) {
                                    val newOffset = (dragOffset.value + delta).coerceIn(-maxSlidePx, 0f)
                                    dragOffset.snapTo(newOffset)
                                    if (-dragOffset.value >= maxSlidePx * 0.75f) {
                                        requestStop()
                                    }
                                }
                            }
                        },
                        onDragStopped = {
                            coroutineScope.launch {
                                if (controlsEnabled) {
                                    dragOffset.animateTo(0f, animationSpec = motion.spatialBounded.spec())
                                }
                            }
                        }
                    ),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    Text(
                        text = "<<",
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = null,
                            tint = TrackMeRed,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            if (isStoppingAcknowledged) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(TrackMeRed)
                        .semantics(mergeDescendants = true) {
                            liveRegion = LiveRegionMode.Assertive
                            contentDescription = strings.rideStopped
                        },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = strings.rideStopped,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

/**
 * TASK-350 (LOCK-01): TouchLockGuard.
 * Translucent shield covering the HUD action buttons to prevent accidental pocket or mount taps.
 * Requires a continuous 1.2-second hold with real-time fill progress to unlock.
 */
@Composable
private fun TouchLockGuard(
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = remember { Animatable(0f) }
    var isPressing by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
            .border(
                width = 1.5.dp,
                color = CyanBright.copy(alpha = 0.7f),
                shape = RoundedCornerShape(26.dp)
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = if (isPressing) strings.hudTouchUnlocking else strings.hudTouchUnlockHint
                onLongClick(label = strings.hudTouchUnlockHint) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onUnlock()
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressing = true
                        var unlocked = false

                        val job = coroutineScope.launch {
                            progress.snapTo(0f)
                            val result = progress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = 1200, easing = LinearEasing),
                            )
                            if (result.endReason == AnimationEndReason.Finished) {
                                unlocked = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onUnlock()
                            }
                        }

                        tryAwaitRelease()
                        job.cancel()
                        isPressing = false
                        if (!unlocked) {
                            coroutineScope.launch { progress.snapTo(0f) }
                        }
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.value)
                .background(CyanBright.copy(alpha = 0.3f))
        )

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = CyanBright,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (isPressing) strings.hudTouchUnlocking else strings.hudTouchUnlockHint,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
