package `in`.shvms.trackme.ui.home.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShareLocation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.data.remote.FeatureFlag
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.data.remote.LiveShareStatus
import `in`.shvms.trackme.theme.CyanBright
import `in`.shvms.trackme.theme.LocalTrackMeElevation
import `in`.shvms.trackme.theme.LocalTrackMeMotion
import `in`.shvms.trackme.theme.SuccessGreen
import `in`.shvms.trackme.theme.TrackMeRed
import `in`.shvms.trackme.ui.components.HapticFeedbackUtils.triggerPhysicalVibrate
import `in`.shvms.trackme.ui.localization.LocalAppStrings

/** Whether `rx_live_controls_v2` is on. Off when the app object isn't TrackMe's (tests, previews). */
@Composable
internal fun rememberLiveControlsV2(): Boolean {
    val app = LocalContext.current.applicationContext as? TrackMeApp ?: return false
    val flags by app.featureFlagsManager.flags.collectAsState()
    return flags[FeatureFlag.RX_LIVE_CONTROLS_V2] ?: FeatureFlag.RX_LIVE_CONTROLS_V2.bakedInDefault
}

/** The size of the Live Share button and of each speed-dial action (TASK-428). */
internal val LiveShareControlSize = 48.dp

/** Fill while sharing. The same sky blue as the shipped control, so the state reads the same. */
private val LiveShareActiveFill = Color(0xFFB3E5FC)

/**
 * TASK-428, behind `rx_live_controls_v2`: the Live Share button as a map control, with its actions
 * as a speed-dial of map-control circles instead of a panel of full-width slabs.
 *
 * - One Material icon in a 48 dp circle. State shows as colour and the viewer badge, never as a
 *   scale pulse.
 * - While not sharing, a tap starts sharing (unchanged since 1.9.3). While sharing, a tap opens the
 *   speed-dial above the button: the viewer status chip, then Stop sharing (farthest from the thumb,
 *   destructive tint, an extra 8 dp gap), Copy link and Share link. Each action has a caption chip on
 *   its left with the existing strings.
 * - Screen readers go status, Share, Copy, Stop: the order of use, not the visual stack.
 * - A tap outside or Back closes it.
 */
@Composable
internal fun LiveShareSpeedDialButton(
    liveShareState: LiveShareState,
    isAuthenticated: Boolean,
    onStartShare: () -> Unit,
    onStopShare: () -> Unit,
    onSendShare: () -> Unit,
    onCopyShare: () -> Unit,
    modifier: Modifier = Modifier,
    touchEnabled: Boolean = true,
) {
    var isOpen by remember { mutableStateOf(false) }
    LaunchedEffect(touchEnabled) {
        if (!touchEnabled) isOpen = false
    }
    val strings = LocalAppStrings.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val motion = LocalTrackMeMotion.current
    val density = LocalDensity.current
    val status = liveShareState.status
    val isStarting = status == LiveShareStatus.STARTING
    val isActive = status == LiveShareStatus.ACTIVE

    // As in the shipped control: a share the user just started opens the actions and copies the
    // link once. Haptics mark real changes only, not the first time the button is shown.
    var previousStatus by remember { mutableStateOf(status) }
    LaunchedEffect(status) {
        if (previousStatus != status) {
            if (previousStatus == LiveShareStatus.STARTING && isActive && liveShareState.shareLink != null) {
                isOpen = true
                onCopyShare()
            }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            triggerPhysicalVibrate(
                context,
                when (status) {
                    LiveShareStatus.STARTING -> 45L
                    LiveShareStatus.ACTIVE -> 55L
                    else -> 40L
                }
            )
        }
        if (!isActive) isOpen = false
        previousStatus = status
    }

    val blink by rememberInfiniteTransition(label = "liveShareStarting").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "liveShareStartingAlpha"
    )
    val fill by animateColorAsState(
        targetValue = when {
            isOpen -> MaterialTheme.colorScheme.surfaceContainerHighest
            isActive -> LiveShareActiveFill
            isStarting -> LiveShareActiveFill.copy(alpha = blink)
            else -> MaterialTheme.colorScheme.surface
        },
        // The STARTING target is itself animating, so smoothing toward it would flatten the blink.
        animationSpec = if (isStarting) snap() else motion.effectsDefault.spec(),
        label = "liveShareFill"
    )
    // Open, the button sits on a theme surface, so the X takes that surface's colour. Dark ink is
    // only for the fixed sky-blue fill; on a dark surface it would all but vanish.
    val iconTint = when {
        isOpen -> MaterialTheme.colorScheme.onSurface
        isActive || isStarting -> Color.Black.copy(alpha = 0.85f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val enabled = touchEnabled && isAuthenticated && !isStarting

    Box(contentAlignment = Alignment.Center, modifier = modifier) {
        Box(modifier = Modifier.size(LiveShareControlSize)) {
            Surface(
                onClick = {
                    if (!touchEnabled) return@Surface
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    triggerPhysicalVibrate(context, 35L)
                    if (isActive) isOpen = !isOpen else onStartShare()
                },
                enabled = enabled,
                shape = CircleShape,
                color = fill,
                shadowElevation = LocalTrackMeElevation.current.mapOverlay,
                modifier = Modifier.fillMaxSize()
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Crossfade(targetState = isOpen, label = "liveShareIcon") { open ->
                        Icon(
                            imageVector = if (open) Icons.Default.Close else Icons.Default.ShareLocation,
                            contentDescription = when {
                                !isAuthenticated -> strings.liveShareAuthRequired
                                open -> strings.close
                                else -> strings.sharePin
                            },
                            tint = iconTint.copy(alpha = if (isAuthenticated) iconTint.alpha else 0.38f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            if (isActive && liveShareState.shareLink != null && !isOpen) {
                ViewerBadge(liveShareState.activeViewers, Modifier.align(Alignment.TopEnd))
            }

            if (isOpen && isActive && isAuthenticated) {
                fun act(vibrateMillis: Long, action: () -> Unit) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    triggerPhysicalVibrate(context, vibrateMillis)
                    isOpen = false
                    action()
                }
                Popup(
                    alignment = Alignment.BottomEnd,
                    // Bottom of the stack 12 dp above the button.
                    offset = IntOffset(0, with(density) { -(LiveShareControlSize + 12.dp).roundToPx() }),
                    onDismissRequest = { isOpen = false },
                    properties = PopupProperties(focusable = true)
                ) {
                    LiveShareSpeedDialStack(
                        activeViewers = liveShareState.activeViewers,
                        onShare = { act(40L, onSendShare) },
                        onCopy = { act(40L, onCopyShare) },
                        onStop = { act(65L, onStopShare) },
                    )
                }
            }
        }
    }
}

/**
 * The speed-dial itself, drawn above the button: viewer status, then Stop (farthest from the
 * thumb, with an extra 8 dp gap), Copy, Share. Screen readers go status, Share, Copy, Stop.
 */
@Composable
internal fun LiveShareSpeedDialStack(
    activeViewers: Int,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.semantics { isTraversalGroup = true }
    ) {
        ViewerStatusChip(
            activeViewers = activeViewers,
            modifier = Modifier.semantics { traversalIndex = 0f }
        )
        SpeedDialAction(
            icon = Icons.Default.Stop,
            label = strings.stopSharing,
            destructive = true,
            onClick = onStop,
            modifier = Modifier
                .padding(bottom = 8.dp)
                .semantics { traversalIndex = 3f }
        )
        SpeedDialAction(
            icon = Icons.Default.ContentCopy,
            label = strings.copyLink,
            onClick = onCopy,
            modifier = Modifier.semantics { traversalIndex = 2f }
        )
        SpeedDialAction(
            // Android's own share glyph, not a paper plane (Claude, visual review 23 Dec).
            icon = Icons.Default.Share,
            label = strings.shareLink,
            onClick = onShare,
            modifier = Modifier.semantics { traversalIndex = 1f }
        )
    }
}

/** A caption chip and a map-control circle. The whole row is one button for touch and for screen readers. */
@Composable
private fun SpeedDialAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    // The row takes the tap; the ripple is drawn inside the circle, so neither clips the shadows.
    val interaction = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick
        )
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 2.dp
        ) {
            Text(
                text = label,
                // 14 sp: at 12 sp the captions read smaller than iOS's (Claude, visual review 23 Dec).
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = LocalTrackMeElevation.current.mapOverlay,
            modifier = Modifier.size(LiveShareControlSize)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.indication(interaction, ripple())
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun ViewerStatusChip(activeViewers: Int, modifier: Modifier = Modifier) {
    val strings = LocalAppStrings.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(if (activeViewers > 0) SuccessGreen else CyanBright, CircleShape)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (activeViewers > 0) {
                    String.format(java.util.Locale.getDefault(), strings.liveShareViewersWatching, activeViewers)
                } else {
                    strings.liveShareNoViewersYet
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** The shipped viewer badge, without the pulse: the count, or a red dot while nobody is watching. */
@Composable
private fun ViewerBadge(activeViewers: Int, modifier: Modifier = Modifier) {
    if (activeViewers > 0) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .offset(x = 4.dp, y = (-4).dp)
                .defaultMinSize(minWidth = 20.dp, minHeight = 20.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) {
            Text(
                text = activeViewers.toString(),
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.ExtraBold
            )
        }
    } else {
        Box(
            modifier = modifier
                .size(12.dp)
                .background(TrackMeRed, CircleShape)
        )
    }
}
