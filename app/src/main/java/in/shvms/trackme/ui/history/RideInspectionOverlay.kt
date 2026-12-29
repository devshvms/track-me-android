package `in`.shvms.trackme.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Dot
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapType
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude
import `in`.shvms.trackme.domain.live.LiveShareInterval
import `in`.shvms.trackme.domain.live.LiveShareIntervals
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.processor.RouteRenderPlan
import `in`.shvms.trackme.domain.route.RouteMarkerCluster
import `in`.shvms.trackme.domain.route.RunWalkRouteOverlay
import `in`.shvms.trackme.domain.model.RidePersona
import androidx.compose.material3.AlertDialog
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import `in`.shvms.trackme.domain.stats.RideChartPauseInterval
import `in`.shvms.trackme.domain.stats.RideChartReadModel
import `in`.shvms.trackme.domain.stats.RideChartViewport
import `in`.shvms.trackme.domain.stats.RidePauseKind
import `in`.shvms.trackme.theme.ChartAltitude
import `in`.shvms.trackme.theme.ChartSpeed
import `in`.shvms.trackme.theme.TrackMeBlueDark
import `in`.shvms.trackme.ui.components.TrackMeMapAttribution
import `in`.shvms.trackme.ui.components.isLightExportBasemap
import `in`.shvms.trackme.ui.components.moveSafely
import `in`.shvms.trackme.ui.home.components.MapLayerHorizontalDrawerButton
import `in`.shvms.trackme.ui.localization.AppStrings
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.sample
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private val AutoPauseStripColor = Color(0xFF64748B)
private val ManualPauseColor = Color(0xFFF59E0B)
private val UnknownPauseColor = Color(0xFF94A3B8)

internal fun pauseIntervalLabel(kind: RidePauseKind, strings: AppStrings): String = when (kind) {
    RidePauseKind.AUTO -> strings.autoPauseLabel
    RidePauseKind.MANUAL -> strings.manualPauseLabel
    RidePauseKind.UNKNOWN -> strings.unknownPauseLabel
    RidePauseKind.NONE -> ""
}

@Composable
internal fun RideChartControlsBar(
    viewport: RideChartViewport,
    showAutoPauses: Boolean,
    hasAutoPauses: Boolean,
    onToggleAutoPauses: () -> Unit,
    onReset: () -> Unit,
    /** The inline chart offers "Full ride" here once zoomed; the split view has its own. */
    showFullRide: Boolean,
    strings: AppStrings,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (hasAutoPauses) {
            FilterChip(
                selected = showAutoPauses,
                onClick = onToggleAutoPauses,
                label = {
                    Text(
                        text = strings.showAutoPauses,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                    )
                },
            )
        }
        Spacer(Modifier.weight(1f))
        if (showFullRide && viewport.isZoomed) {
            TextButton(onClick = onReset) {
                Text(strings.fullRide, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/**
 * The chart's legend: speed (or pace) and, when the ride has altitude data, elevation. On the
 * inline chart it also carries the expand icon at its right end, replacing the standalone expand
 * row that sat between the map and the chart (SCOPE_1.9.6 §4 "Ride Details polish" 1). The icon
 * draws at 20 dp so the row keeps its caption height; Compose extends its touch target to 48 dp.
 */
@Composable
internal fun RideChartLegendRow(
    usesPace: Boolean,
    showAltitude: Boolean,
    speedColor: Color,
    altColor: Color,
    onExpand: (() -> Unit)?,
    strings: AppStrings,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RideChartLegendChip(if (usesPace) strings.pace else strings.speed, speedColor)
        if (showAltitude) RideChartLegendChip(strings.elevation, altColor)
        Spacer(Modifier.weight(1f))
        if (onExpand != null) {
            Icon(
                imageVector = Icons.Default.Fullscreen,
                contentDescription = strings.expandChart,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(20.dp)
                    .clickable(role = Role.Button, onClickLabel = strings.expandChart, onClick = onExpand),
            )
        }
    }
}

@Composable
private fun RideChartLegendChip(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
internal fun RideInspectorSummaryRow(
    readModel: RideChartReadModel,
    scrubIndex: Int,
    distanceText: String,
    isLiveWindow: Boolean,
    showAutoPauses: Boolean,
    strings: AppStrings,
    modifier: Modifier = Modifier,
    onFocusPause: ((RideChartPauseInterval) -> Unit)? = null,
) {
    val clamped = scrubIndex.coerceIn(0, (readModel.samples.size - 1).coerceAtLeast(0))
    val elapsedMs = readModel.elapsedMillisForRawIndex(clamped)
    val movingMs = readModel.movingMillisForRawIndex(clamped)
    val pause = readModel.pauseIntervalContaining(clamped)?.takeIf {
        it.kind != RidePauseKind.AUTO || showAutoPauses
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "${strings.elapsedTimeLabel}: ${formatInspectionDuration(elapsedMs)}  ·  ${strings.movingTimeAxis}: ${formatInspectionDuration(movingMs)}  ·  $distanceText",
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (pause != null || isLiveWindow) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pause != null) {
                    val chipColor = when (pause.kind) {
                        RidePauseKind.MANUAL -> ManualPauseColor
                        RidePauseKind.AUTO -> AutoPauseStripColor
                        RidePauseKind.UNKNOWN -> UnknownPauseColor
                        RidePauseKind.NONE -> AutoPauseStripColor
                    }
                    val label = if (pause.elapsedDurationMillis > 0L) {
                        "${pauseIntervalLabel(pause.kind, strings)} · ${formatInspectionDuration(pause.elapsedDurationMillis)}"
                    } else {
                        pauseIntervalLabel(pause.kind, strings)
                    }
                    Surface(
                        color = chipColor.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(50),
                        modifier = if (onFocusPause != null) {
                            Modifier.clickable { onFocusPause(pause) }
                        } else {
                            Modifier
                        },
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = chipColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
                if (isLiveWindow) {
                    Surface(
                        color = Color(0xFF06B6D4).copy(alpha = 0.18f),
                        shape = RoundedCornerShape(50),
                    ) {
                        Text(
                            text = strings.liveChartScrubLive,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF0891B2),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Smallest tap target around a pause strip, however thin it is drawn. */
internal val PAUSE_STRIP_MIN_TAP_TARGET = 48.dp

/**
 * The visible pause strip a tap at [targetVisualX] lands on: within half a strip, or within
 * [minHalfWidthVisual] (half the minimum tap target, in visual-axis units) of its centre. When two
 * targets overlap, the nearer centre wins.
 */
internal fun hitPauseStrip(
    pauses: List<RideChartPauseInterval>,
    targetVisualX: Float,
    minHalfWidthVisual: Float,
): RideChartPauseInterval? {
    var best: RideChartPauseInterval? = null
    var bestDistance = Float.MAX_VALUE
    for (p in pauses) {
        val center = (p.startVisualX + p.endVisualX) * 0.5f
        val half = max((p.endVisualX - p.startVisualX) * 0.5f, minHalfWidthVisual)
        val distance = abs(targetVisualX - center)
        if (distance <= half && distance < bestDistance) {
            best = p
            bestDistance = distance
        }
    }
    return best
}

/**
 * Plot-width-bounded chart backed by [RideChartReadModel].
 * Renders at most [RideChartReadModel.MAX_PLOT_BUCKETS] segments regardless of trace duration
 * (keeping 1h / 8h 1 Hz traces smooth), draws strict 3-way pause strips, labels moving time on
 * the horizontal axis, and preserves exact raw sample selection across zoom and expand.
 */
@Composable
internal fun RideBoundedInspectionChart(
    points: List<GPSPointEntity>,
    readModel: RideChartReadModel,
    viewport: RideChartViewport,
    onViewportChange: ((RideChartViewport) -> Unit)? = null,
    showAutoPauses: Boolean,
    usesPace: Boolean,
    minSpeed: Float,
    maxSpeed: Float,
    minAlt: Float,
    maxAlt: Float,
    speedColor: Color,
    altColor: Color,
    scrubIndex: Int,
    onScrub: (Int) -> Unit,
    imperial: Boolean,
    liveShareIntervals: List<LiveShareInterval>,
    strings: AppStrings,
    modifier: Modifier = Modifier,
    onScrubFinished: () -> Unit = {},
    onFullRide: (() -> Unit)? = null,
    /** Inline only: draws the legend row above the chart, with the expand icon at its end. */
    showLegend: Boolean = false,
    onExpand: (() -> Unit)? = null,
) {
    if (!readModel.isPlottable || readModel.samples.isEmpty() || points.isEmpty()) return
    val showAltitude = readModel.hasAltitudeData

    val speedRange = if (maxSpeed == minSpeed) 1f else (maxSpeed - minSpeed)
    val altRange = if (maxAlt == minAlt) 1f else (maxAlt - minAlt)
    val scrubLineColor = MaterialTheme.colorScheme.onSurface
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.Bold,
    )
    val pillLabelStyle = remember(labelStyle) { labelStyle.copy(color = Color.White) }
    val axisStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val liveDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
    val gapDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f) }
    val manualDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 4f), 0f) }
    val speedPillCache = remember(pillLabelStyle, textMeasurer) { PillTextLayoutCache(textMeasurer, pillLabelStyle) }
    val altPillCache = remember(pillLabelStyle, textMeasurer) { PillTextLayoutCache(textMeasurer, pillLabelStyle) }
    // TASK-419 perf: buildChartAccessibilityDescription allocates and scans all points (O(N));
    // memoize it once per (points, imperial) instead of running inside semantics on every scrub frame.
    val baseAccessibilityDescription = remember(points, imperial) {
        buildChartAccessibilityDescription(points, imperial)
    }

    val (domainLo, domainHi) = remember(readModel, viewport) { readModel.domainFor(viewport) }
    val domainSpan = (domainHi - domainLo).coerceAtLeast(1f)
    val visiblePauses = remember(readModel, showAutoPauses) {
        readModel.visiblePauseIntervals(showAutoPauses)
    }

    val startMoving = remember(readModel, domainLo) {
        readModel.movingMillisForRawIndex(readModel.nearestRawIndexForVisualX(domainLo))
    }
    val endMoving = remember(readModel, domainHi) {
        readModel.movingMillisForRawIndex(readModel.nearestRawIndexForVisualX(domainHi))
    }

    val currentViewportState = rememberUpdatedState(viewport)
    val currentDomainLoState = rememberUpdatedState(domainLo)
    val currentDomainHiState = rememberUpdatedState(domainHi)
    val currentVisiblePausesState = rememberUpdatedState(visiblePauses)
    val currentPointsState = rememberUpdatedState(points)
    val currentOnScrubState = rememberUpdatedState(onScrub)
    val currentOnScrubFinished = rememberUpdatedState(onScrubFinished)
    val currentOnViewportChangeState = rememberUpdatedState(onViewportChange)
    val currentScrubIndexState = rememberUpdatedState(scrubIndex)
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapX by remember { mutableStateOf(0f) }

    val modelMaxIndex = (readModel.samples.size - 1).coerceAtLeast(0)
    val safeScrubForSemantics = scrubIndex.coerceIn(0, modelMaxIndex)

    Column(modifier = modifier) {
        if (showLegend) {
            RideChartLegendRow(
                usesPace = usesPace,
                showAltitude = showAltitude,
                speedColor = speedColor,
                altColor = altColor,
                onExpand = onExpand,
                strings = strings,
            )
            Spacer(Modifier.height(4.dp))
        }
        Card(
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .semantics {
                    val activePause = readModel.pauseIntervalContaining(safeScrubForSemantics)
                        ?.takeIf { it.kind != RidePauseKind.AUTO || showAutoPauses }
                    val pauseDesc = activePause?.let {
                        ", ${pauseIntervalLabel(it.kind, strings)} ${formatInspectionDuration(it.elapsedDurationMillis)}"
                    } ?: ""
                    contentDescription = baseAccessibilityDescription + pauseDesc
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = safeScrubForSemantics.toFloat(),
                        range = 0f..modelMaxIndex.toFloat(),
                        steps = (readModel.samples.size - 2).coerceAtLeast(0),
                    )
                    stateDescription = "${strings.elapsedTimeLabel} ${formatInspectionDuration(readModel.elapsedMillisForRawIndex(safeScrubForSemantics))}" + pauseDesc
                    if (onViewportChange != null) {
                        val anchor = readModel.fractionForRawIndex(safeScrubForSemantics)
                        customActions = listOf(
                            CustomAccessibilityAction(strings.zoomInLabel) { onViewportChange(viewport.zoomIn(anchor)); true },
                            CustomAccessibilityAction(strings.zoomOutLabel) { onViewportChange(viewport.zoomOut(anchor)); true },
                            CustomAccessibilityAction(strings.fullRide) {
                                if (onFullRide != null) onFullRide() else onViewportChange(RideChartViewport.FULL)
                                true
                            },
                        )
                    }
                    setProgress { value ->
                        onScrub(value.toInt().coerceIn(0, points.lastIndex))
                        onScrubFinished()
                        true
                    }
                },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val plotWidthPx = constraints.maxWidth.coerceAtLeast(RideChartReadModel.MIN_PLOT_BUCKETS)
                val buckets = remember(readModel, viewport, plotWidthPx) {
                    readModel.buildBuckets(viewport, plotWidthPx)
                }

                // TASK-419 perf: split static chart geometry into a graphicsLayer-cached Canvas that
                // never reads scrubIndex, so dragging the cursor never rebuilds Paths, PathEffects,
                // intervals, or altitude envelopes.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(readModel) {
                            awaitEachGesture {
                                val firstDown = awaitFirstDown(requireUnconsumed = false)
                                var localViewport = currentViewportState.value
                                var multiTouchUsed = false
                                var horizontalDragLocked = false
                                var verticalDragYielded = false
                                val touchSlop = viewConfiguration.touchSlop.coerceAtLeast(6f)
                                do {
                                    val event = awaitPointerEvent()
                                    val pressedCount = event.changes.count { it.pressed }
                                    val vpCallback = currentOnViewportChangeState.value
                                    if (pressedCount >= 2 && vpCallback != null) {
                                        multiTouchUsed = true
                                        val zoom = event.calculateZoom()
                                        val pan = event.calculatePan()
                                        val w = size.width.coerceAtLeast(1).toFloat()
                                        val nextSpan = (localViewport.span / zoom.coerceAtLeast(0.5f))
                                            .coerceIn(RideChartViewport.MIN_SPAN, 1f)
                                        val deltaFrac = -(pan.x / w) * localViewport.span
                                        localViewport = if (zoom != 1f) {
                                            val mid = (localViewport.startFraction + localViewport.endFraction) * 0.5f
                                            val lo = (mid - nextSpan * 0.5f + deltaFrac).coerceIn(0f, 1f - nextSpan)
                                            RideChartViewport(lo, lo + nextSpan)
                                        } else {
                                            localViewport.panBy(deltaFrac)
                                        }
                                        vpCallback(localViewport)
                                        event.changes.forEach { it.consume() }
                                    } else if (!multiTouchUsed && !verticalDragYielded && pressedCount == 1) {
                                        val change = event.changes.first()
                                        val dx = change.position.x - firstDown.position.x
                                        val dy = change.position.y - firstDown.position.y
                                        if (!horizontalDragLocked && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                                            if (abs(dx) > abs(dy)) {
                                                horizontalDragLocked = true
                                            } else {
                                                verticalDragYielded = true
                                            }
                                        }
                                        if (horizontalDragLocked) {
                                            val lo = currentDomainLoState.value
                                            val hi = currentDomainHiState.value
                                            val span = (hi - lo).coerceAtLeast(1f)
                                            val maxPtsIdx = (currentPointsState.value.size - 1).coerceAtLeast(0)
                                            val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                            val targetX = lo + frac * span
                                            currentOnScrubState.value(
                                                readModel.nearestRawIndexForVisualX(targetX).coerceIn(0, maxPtsIdx)
                                            )
                                            change.consume()
                                        }
                                    }
                                } while (event.changes.any { it.pressed })

                                if (!multiTouchUsed && !horizontalDragLocked && !verticalDragYielded) {
                                    val lo = currentDomainLoState.value
                                    val hi = currentDomainHiState.value
                                    val span = (hi - lo).coerceAtLeast(1f)
                                    val maxPtsIdx = (currentPointsState.value.size - 1).coerceAtLeast(0)
                                    val frac = (firstDown.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val targetX = lo + frac * span
                                    // Strips are thin now; keep a 48 dp tap target around each (spec item 5).
                                    val minHalfVisual = PAUSE_STRIP_MIN_TAP_TARGET.toPx() * 0.5f /
                                        size.width.coerceAtLeast(1) * span
                                    val hitPause = hitPauseStrip(currentVisiblePausesState.value, targetX, minHalfVisual)
                                    val nowMs = firstDown.uptimeMillis
                                    val isDoubleTap = (nowMs - lastTapTimeMs) in 1L..320L && abs(firstDown.position.x - lastTapX) < 36f
                                    lastTapTimeMs = nowMs
                                    lastTapX = firstDown.position.x
                                    val vpCallback = currentOnViewportChangeState.value
                                    if (isDoubleTap && vpCallback != null && readModel.maxVisualX > 0f) {
                                        if (hitPause != null) {
                                            val pad = (hitPause.endVisualX - hitPause.startVisualX).coerceAtLeast(readModel.maxVisualX * 0.01f) * 0.5f
                                            vpCallback(
                                                currentViewportState.value.focusInterval(
                                                    start = (hitPause.startVisualX - pad) / readModel.maxVisualX,
                                                    end = (hitPause.endVisualX + pad) / readModel.maxVisualX,
                                                )
                                            )
                                        } else {
                                            val half = (currentViewportState.value.span * 0.25f).coerceAtLeast(RideChartViewport.MIN_SPAN * 0.5f)
                                            val centerFrac = targetX / readModel.maxVisualX
                                            vpCallback(currentViewportState.value.focusInterval(centerFrac - half, centerFrac + half))
                                        }
                                    }
                                    if (hitPause != null) {
                                        currentOnScrubState.value(hitPause.startRawIndex.coerceIn(0, maxPtsIdx))
                                    } else {
                                        currentOnScrubState.value(readModel.nearestRawIndexForVisualX(targetX).coerceIn(0, maxPtsIdx))
                                    }
                                }
                                if (!multiTouchUsed && !verticalDragYielded) {
                                    currentOnScrubFinished.value()
                                }
                            }
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
                        val width = size.width
                        val height = size.height
                        val topPadding = 32f
                        val bottomPadding = 16f
                        val usableHeight = (height - topPadding - bottomPadding).coerceAtLeast(1f)

                        // Live Share intervals
                        if (liveShareIntervals.isNotEmpty() && readModel.samples.size >= 2) {
                            val firstTs = readModel.samples.first().timestampMillis
                            val lastTs = readModel.samples.last().timestampMillis
                            val liveCyan = Color(0xFF06B6D4)
                            liveShareIntervals.forEach { interval ->
                                if (interval.endMillis > firstTs && interval.startMillis < lastTs) {
                                    val vStart = readModel.visualXForTimestamp(interval.startMillis.coerceIn(firstTs, lastTs))
                                    val vEnd = readModel.visualXForTimestamp(interval.endMillis.coerceIn(firstTs, lastTs))
                                    if (vEnd >= domainLo && vStart <= domainHi) {
                                        val xStart = ((vStart - domainLo) / domainSpan * width).coerceIn(0f, width)
                                        val xEnd = ((vEnd - domainLo) / domainSpan * width).coerceIn(0f, width)
                                        val bandW = (xEnd - xStart).coerceAtLeast(3f)
                                        drawRect(liveCyan.copy(alpha = 0.14f), Offset(xStart, 0f), Size(bandW, height))
                                        drawRect(liveCyan.copy(alpha = 0.85f), Offset(xStart, 0f), Size(bandW, 4f))
                                        drawLine(liveCyan.copy(alpha = 0.7f), Offset(xStart, 0f), Offset(xStart, height), strokeWidth = 2f, pathEffect = liveDashEffect)
                                        drawLine(liveCyan.copy(alpha = 0.7f), Offset(xStart + bandW, 0f), Offset(xStart + bandW, height), strokeWidth = 2f, pathEffect = liveDashEffect)
                                    }
                                }
                            }
                        }

                        // GPS signal gaps (> 25s outside explicit pauses)
                        readModel.gapIntervals.forEach { gap ->
                            if (gap.endVisualX >= domainLo && gap.startVisualX <= domainHi) {
                                val x1 = ((gap.startVisualX - domainLo) / domainSpan * width).coerceIn(0f, width)
                                val x2 = ((gap.endVisualX - domainLo) / domainSpan * width).coerceIn(0f, width)
                                drawRect(Color.Red.copy(alpha = 0.10f), Offset(x1, 0f), Size((x2 - x1).coerceAtLeast(2f), height))
                                drawLine(Color.Red.copy(alpha = 0.45f), Offset(x1, 0f), Offset(x1, height), strokeWidth = 1.5f, pathEffect = gapDashEffect)
                            }
                        }

                        // Strict 3-way pause strips (only AUTO is hidden when showAutoPauses == false)
                        visiblePauses.forEach { pause ->
                            if (pause.endVisualX >= domainLo && pause.startVisualX <= domainHi) {
                                val x1 = ((pause.startVisualX - domainLo) / domainSpan * width).coerceIn(0f, width)
                                val x2 = ((pause.endVisualX - domainLo) / domainSpan * width).coerceIn(0f, width)
                                val stripW = (x2 - x1).coerceAtLeast(4f)
                                when (pause.kind) {
                                    RidePauseKind.AUTO -> {
                                        drawRect(AutoPauseStripColor.copy(alpha = 0.24f), Offset(x1, 0f), Size(stripW, height))
                                        drawRect(AutoPauseStripColor.copy(alpha = 0.85f), Offset(x1, height - 6f), Size(stripW, 6f))
                                    }
                                    RidePauseKind.MANUAL -> {
                                        drawRect(ManualPauseColor.copy(alpha = 0.18f), Offset(x1, 0f), Size(stripW, height))
                                        drawLine(ManualPauseColor, Offset(x1, 0f), Offset(x1, height), strokeWidth = 2.5f, pathEffect = manualDashEffect)
                                    }
                                    RidePauseKind.UNKNOWN -> {
                                        drawRect(UnknownPauseColor.copy(alpha = 0.20f), Offset(x1, 0f), Size(stripW, height))
                                        drawLine(UnknownPauseColor, Offset(x1, 0f), Offset(x1, height), 2f)
                                    }
                                    RidePauseKind.NONE -> Unit
                                }
                            }
                        }

                        // Plot-width-bounded metric curves (altitude preserves min/max peak envelope per bucket).
                        // The lines break at each strip instead of running through it (spec item 4);
                        // a hidden auto-pause has no width, so the lines close up across it.
                        if (buckets.size >= 2) {
                            val speedPath = Path()
                            val altPath = Path()
                            var penDown = false
                            for (i in buckets.indices) {
                                val b = buckets[i]
                                if (b.pauseKind != RidePauseKind.NONE) continue
                                val x = ((b.visualX - domainLo) / domainSpan * width).coerceIn(0f, width)
                                val sVal = effortValue(b.speedMps, usesPace, imperial).coerceIn(minSpeed, maxSpeed)
                                val sY = topPadding + usableHeight - (((sVal - minSpeed) / speedRange) * usableHeight)
                                val aY = topPadding + usableHeight - (((b.altitude - minAlt) / altRange) * usableHeight)
                                if (showAltitude && b.maxAltitude > b.minAltitude) {
                                    val aMinY = topPadding + usableHeight - (((b.minAltitude - minAlt) / altRange) * usableHeight)
                                    val aMaxY = topPadding + usableHeight - (((b.maxAltitude - minAlt) / altRange) * usableHeight)
                                    drawLine(altColor.copy(alpha = 0.55f), Offset(x, aMaxY), Offset(x, aMinY), strokeWidth = 2.0f)
                                }
                                if (!penDown || b.startsNewSegment) {
                                    speedPath.moveTo(x, sY)
                                    altPath.moveTo(x, aY)
                                } else {
                                    speedPath.lineTo(x, sY)
                                    altPath.lineTo(x, aY)
                                }
                                penDown = true
                            }
                            drawPath(speedPath, color = speedColor, style = Stroke(width = 3.5f))
                            if (showAltitude) drawPath(altPath, color = altColor, style = Stroke(width = 3.0f))
                        }
                    }

                    // Lightweight scrub cursor overlay — reads scrubIndex only inside draw scope.
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val width = size.width
                        val height = size.height
                        val topPadding = 32f
                        val bottomPadding = 16f
                        val usableHeight = (height - topPadding - bottomPadding).coerceAtLeast(1f)
                        val visualXCount = readModel.visualX.size
                        if (visualXCount > 0 && readModel.samples.size == visualXCount) {
                            val safeModelIdx = currentScrubIndexState.value.coerceIn(0, visualXCount - 1)
                            val scrubVisualX = readModel.visualX[safeModelIdx]
                            val rawIdx = readModel.samples[safeModelIdx].rawIndex
                            val p = points.getOrNull(rawIdx) ?: points.getOrNull(safeModelIdx)
                            if (p != null && scrubVisualX in domainLo..domainHi) {
                                val scrubX = ((scrubVisualX - domainLo) / domainSpan * width).coerceIn(0f, width)
                                drawLine(scrubLineColor, Offset(scrubX, 0f), Offset(scrubX, height), strokeWidth = 3.5f)
                                val sVal = effortValue(p.speed, usesPace, imperial).coerceIn(minSpeed, maxSpeed)
                                val aVal = p.altitude.toFloat()
                                val sY = topPadding + usableHeight - (((sVal - minSpeed) / speedRange) * usableHeight)
                                val aY = topPadding + usableHeight - (((aVal - minAlt) / altRange) * usableHeight)

                                drawCircle(speedColor, 8f, Offset(scrubX, sY))
                                drawCircle(Color.White, 4f, Offset(scrubX, sY))
                                val sText = if (usesPace) {
                                    UnitFormatter.pace(p.speed.toDouble(), imperial)
                                } else {
                                    UnitFormatter.speed(p.speed.toDouble(), imperial)
                                }
                                val sLayout = speedPillCache.layout(sText)
                                val sW = sLayout.size.width + 16f
                                val sH = sLayout.size.height + 8f
                                val sX = if (scrubX + 12f + sW < width) scrubX + 12f else (scrubX - 12f - sW).coerceAtLeast(4f)
                                drawRoundRect(speedColor.copy(alpha = 0.88f), Offset(sX, (sY - sH - 4f).coerceAtLeast(4f)), Size(sW, sH), CornerRadius(4f, 4f))
                                drawText(sLayout, topLeft = Offset(sX + 8f, (sY - sH).coerceAtLeast(8f)))

                                if (showAltitude) {
                                    drawCircle(altColor, 7f, Offset(scrubX, aY))
                                    drawCircle(Color.White, 3.5f, Offset(scrubX, aY))
                                    val aLayout = altPillCache.layout(String.format("%.0f m", aVal))
                                    val aW = aLayout.size.width + 16f
                                    val aH = aLayout.size.height + 8f
                                    val aX = if (scrubX + 12f + aW < width) scrubX + 12f else (scrubX - 12f - aW).coerceAtLeast(4f)
                                    drawRoundRect(altColor.copy(alpha = 0.88f), Offset(aX, (aY + 6f).coerceAtMost(height - aH - 4f)), Size(aW, aH), CornerRadius(4f, 4f))
                                    drawText(aLayout, topLeft = Offset(aX + 8f, (aY + 10f).coerceAtMost(height - aH)))
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(formatInspectionDuration(startMoving), style = axisStyle)
            Text(strings.movingTimeAxis, style = axisStyle)
            Text(formatInspectionDuration(endMoving), style = axisStyle)
        }
    }
}

@OptIn(FlowPreview::class)
@Composable
internal fun SplitRideInspectionDialog(
    points: List<GPSPointEntity>,
    bounds: LatLngBounds,
    initialCameraPosition: CameraPosition,
    renderPlan: RouteRenderPlan,
    mapStyle: MapStyleOptions?,
    initialMapType: MapType,
    initialTrafficEnabled: Boolean,
    pauseCircleIcon: BitmapDescriptor?,
    finishFlagIcon: BitmapDescriptor?,
    scrubIcon: BitmapDescriptor?,
    scrubIndexState: State<Int?>,
    imperial: Boolean,
    strings: AppStrings,
    onDismissWithCamera: (CameraPosition) -> Unit,
    showRunWalkOverlay: Boolean = false,
    ridePersona: RidePersona = RidePersona.AUTO,
    pathMatchingEnabled: Boolean = false,
    authoritativeTotalDistanceMeters: Double? = null,
    rideStartMillis: Long = 0L,
    onSelectScrubIndex: ((Int) -> Unit)? = null,
    onResetChart: () -> Unit,
    chart: @Composable (onScrubFinished: () -> Unit, resetMap: () -> Unit) -> Unit,
) {
    val cameraState = rememberCameraPositionState {
        position = initialCameraPosition
    }
    var mapType by remember { mutableStateOf(initialMapType) }
    var isTrafficEnabled by remember { mutableStateOf(initialTrafficEnabled) }
    var activePassCluster by remember { mutableStateOf<RouteMarkerCluster?>(null) }
    val density = LocalDensity.current.density
    val isZoomedIn by remember(cameraState, showRunWalkOverlay) {
        derivedStateOf { showRunWalkOverlay && cameraState.position.zoom >= 15.0f }
    }
    val runStrokeWidth = remember(ridePersona, isZoomedIn, density, showRunWalkOverlay) {
        RunWalkRouteOverlay.strokeWidthPx(
            if (showRunWalkOverlay) ridePersona else RidePersona.CAR_DRIVE,
            isZoomedIn,
            density,
        )
    }
    val allDistanceMarkers = remember(points, imperial, showRunWalkOverlay, authoritativeTotalDistanceMeters) {
        if (!showRunWalkOverlay) {
            emptyList()
        } else {
            RunWalkRouteOverlay.buildDistanceMarkers(
                RunWalkRouteOverlay.fromEntities(points),
                imperial = imperial,
                authoritativeTotalDistanceMeters = authoritativeTotalDistanceMeters,
            )
        }
    }

    val clusters = remember(allDistanceMarkers, isZoomedIn) {
        RunWalkRouteOverlay.clusterMarkers(allDistanceMarkers, overviewScale = !isZoomedIn)
    }
    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    var mapLoaded by remember { mutableStateOf(false) }
    val visibleClusters = rememberSpacedInspectionMarkers(cameraState, mapSize, clusters, mapLoaded)
    val sampledIndex = remember { mutableStateOf<Int?>(scrubIndexState.value ?: points.lastIndex) }
    LaunchedEffect(scrubIndexState) {
        snapshotFlow { scrubIndexState.value }.sample(50).collect { index ->
            sampledIndex.value = index
        }
    }
    val centerOnSelection: () -> Unit = {
        val selected = scrubIndexState.value
        sampledIndex.value = selected
        points.getOrNull(selected ?: -1)?.let { point ->
            cameraState.moveSafely {
                CameraUpdateFactory.newLatLng(LatLng(point.presentationLatitude, point.presentationLongitude))
            }
        }
    }
    val resetMap: () -> Unit = {
        cameraState.moveSafely { CameraUpdateFactory.newLatLngBounds(bounds, 70) }
    }

    val mapPanel: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier = modifier
                .onSizeChanged { mapSize = it }
                .semantics {
                    contentDescription = strings.exportCategoryMap
                    customActions = listOf(
                        CustomAccessibilityAction(strings.zoomInLabel) {
                            cameraState.moveSafely { CameraUpdateFactory.zoomIn() }
                            true
                        },
                        CustomAccessibilityAction(strings.zoomOutLabel) {
                            cameraState.moveSafely { CameraUpdateFactory.zoomOut() }
                            true
                        },
                        CustomAccessibilityAction(strings.fullRide) {
                            onResetChart()
                            resetMap()
                            true
                        },
                    )
                },
        ) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraState,
                onMapLoaded = { mapLoaded = true },
                properties = MapProperties(
                    mapType = mapType,
                    isTrafficEnabled = isTrafficEnabled,
                    mapStyleOptions = mapStyle,
                    latLngBoundsForCameraTarget = remember(bounds) { routeCameraBounds(bounds) },
                    minZoomPreference = remember(bounds) { minZoomForRoute(bounds) },
                ),
                uiSettings = MapUiSettings(zoomControlsEnabled = false),
            ) {
                renderPlan.solidRuns.forEach { run ->
                    if (run.size >= 2) {
                        val runLatLngs = remember(run, showRunWalkOverlay, ridePersona, pathMatchingEnabled) {
                            val displayRun = if (showRunWalkOverlay) {
                                val dejittered = RunWalkRouteOverlay.dejitterDisplayCoordinates(run)
                                RunWalkRouteOverlay.resolveDisplayPath(dejittered, ridePersona, pathMatchingEnabled)
                            } else {
                                run
                            }
                            displayRun.map { LatLng(it.latitude, it.longitude) }
                        }
                        Polyline(
                            points = runLatLngs,
                            color = TrackMeBlueDark,
                            width = runStrokeWidth,
                        )
                    }
                }
                visibleClusters.forEach { cluster ->
                    val markerPos = remember(cluster.latitude, cluster.longitude) {
                        LatLng(cluster.latitude, cluster.longitude)
                    }
                    val shieldIcon = remember(cluster.label, density) {
                        createDistanceShieldBitmap(cluster.label, highlighted = false, density = density)
                    }
                    Marker(
                        state = remember(markerPos) { MarkerState(position = markerPos) },
                        title = cluster.label,
                        icon = shieldIcon,
                        anchor = Offset(0.5f, 1f),
                        onClick = {
                            if (cluster.isMultiPass) {
                                activePassCluster = cluster
                            } else {
                                onSelectScrubIndex?.invoke(cluster.markers.first().rawIndex.coerceIn(points.indices))
                            }
                            true
                        },
                    )
                }
                renderPlan.dottedJoins.forEach { join ->
                    val joinLatLngs = remember(join) { join.map { LatLng(it.latitude, it.longitude) } }
                    Polyline(
                        points = joinLatLngs,
                        color = TrackMeBlueDark.copy(alpha = 0.55f),
                        width = 8f,
                        pattern = listOf(Dot(), Gap(14f)),
                    )
                }
                renderPlan.pauseMarkers.forEach { loc ->
                    val pos = remember(loc.latitude, loc.longitude) { LatLng(loc.latitude, loc.longitude) }
                    Marker(
                        state = remember(pos) { MarkerState(position = pos) },
                        title = strings.statusPaused,
                        snippet = "${strings.speed}: ${UnitFormatter.speed(0.0, imperial)}",
                        icon = pauseCircleIcon,
                        anchor = Offset(0.5f, 0.5f),
                    )
                }
                if (points.isNotEmpty()) {
                    val lastPt = points.last()
                    val finishPos = remember(lastPt.presentationLatitude, lastPt.presentationLongitude) {
                        LatLng(lastPt.presentationLatitude, lastPt.presentationLongitude)
                    }
                    Marker(
                        state = remember(finishPos) { MarkerState(position = finishPos) },
                        title = strings.mapFinish,
                        snippet = strings.whenRideEnds,
                        icon = finishFlagIcon,
                        anchor = Offset(0.5f, 0.5f),
                    )
                }
                SplitInspectionMarker(points, sampledIndex, scrubIcon, strings.scrub)
            }
            TrackMeMapAttribution(
                modifier = Modifier.align(Alignment.BottomStart),
                onLightMap = isLightExportBasemap(mapType, darkTheme = mapStyle != null),
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                shadowElevation = 4.dp,
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
            ) {
                IconButton(onClick = { onDismissWithCamera(cameraState.position) }) {
                    Icon(Icons.Default.Close, contentDescription = strings.cancel)
                }
            }
            Box(modifier = Modifier.align(Alignment.TopEnd).padding(16.dp)) {
                MapLayerHorizontalDrawerButton(
                    currentMapType = mapType,
                    onMapTypeSelected = { mapType = it },
                    isTrafficEnabled = isTrafficEnabled,
                    onTrafficToggle = { isTrafficEnabled = !isTrafficEnabled },
                )
            }
            if (activePassCluster != null) {
                RoutePassPickerDialog(
                    cluster = activePassCluster!!,
                    rideStartMillis = rideStartMillis,
                    imperial = imperial,
                    strings = strings,
                    onSelectRawIndex = { selectedIdx ->
                        onSelectScrubIndex?.invoke(selectedIdx.coerceIn(points.indices))
                    },
                    onDismiss = { activePassCluster = null },
                )
            }
        }
    }
    Dialog(
        onDismissRequest = { onDismissWithCamera(cameraState.position) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth > maxHeight) {
                    Row(Modifier.fillMaxSize()) {
                        mapPanel(Modifier.weight(0.55f).fillMaxSize())
                        Box(Modifier.weight(0.45f).fillMaxSize()) { chart(centerOnSelection, resetMap) }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        mapPanel(Modifier.weight(0.55f).fillMaxSize())
                        Box(Modifier.weight(0.45f).fillMaxSize()) { chart(centerOnSelection, resetMap) }
                    }
                }
            }
        }
    }
}

@Composable
@com.google.maps.android.compose.GoogleMapComposable
private fun SplitInspectionMarker(
    points: List<GPSPointEntity>,
    index: State<Int?>,
    icon: BitmapDescriptor?,
    label: String,
) {
    val point = points.getOrNull(index.value ?: -1) ?: return
    val position = LatLng(point.presentationLatitude, point.presentationLongitude)
    val marker = remember { MarkerState(position) }
    if (marker.position != position) marker.position = position
    Marker(state = marker, title = label, icon = icon, anchor = Offset(0.5f, 0.5f))
}

internal fun formatInspectionDuration(durationMillis: Long): String {
    val totalSeconds = (durationMillis / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

/** TASK-420 (R2): crisp upright white numeral on contrasting route shield sized in dp. */
internal fun createDistanceShieldBitmap(
    label: String,
    highlighted: Boolean = false,
    density: Float = 2f,
): BitmapDescriptor? = try {
    val d = density.coerceAtLeast(1f)
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 12f * d
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val textW = textPaint.measureText(label)
    val padH = 7f * d
    val height = (24f * d).toInt().coerceAtLeast(24)
    val width = (textW + padH * 2f).toInt().coerceAtLeast(height)
    val strokeW = 1.5f * d
    val inset = strokeW * 0.75f
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val rect = RectF(inset, inset, width - inset, height - inset)
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (highlighted) android.graphics.Color.parseColor("#0891B2") else android.graphics.Color.parseColor("#0F172A")
        style = Paint.Style.FILL
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = strokeW
    }
    canvas.drawRoundRect(rect, height / 2f, height / 2f, fillPaint)
    canvas.drawRoundRect(rect, height / 2f, height / 2f, borderPaint)
    val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(label, width / 2f, baseline, textPaint)
    BitmapDescriptorFactory.fromBitmap(bitmap)
} catch (_: Exception) {
    null
}

/** TASK-420 (R2): directional chevron rotated to the selected pass's `bearingDegrees`. */
internal fun createDirectionArrowBitmap(density: Float = 2f): BitmapDescriptor? = try {
    val d = density.coerceAtLeast(1f)
    val size = (18f * d).toInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val path = android.graphics.Path().apply {
        moveTo(size / 2f, size * 0.1f)
        lineTo(size * 0.85f, size * 0.85f)
        lineTo(size / 2f, size * 0.65f)
        lineTo(size * 0.15f, size * 0.85f)
        close()
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.parseColor("#0891B2")
        style = Paint.Style.FILL
    }
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * d
    }
    canvas.drawPath(path, fill)
    canvas.drawPath(path, stroke)
    BitmapDescriptorFactory.fromBitmap(bitmap)
} catch (_: Exception) {
    null
}

internal fun formatBearingDegrees(bearingDegrees: Double): String {
    val normalized = (((bearingDegrees % 360.0) + 360.0) % 360.0).toInt()
    return "$normalized°"
}

/** TASK-420 (R2): time-ordered Pass Picker opened when tapping a colliding cluster like `"2 · 5"`. */
@Composable
internal fun RoutePassPickerDialog(
    cluster: RouteMarkerCluster,
    rideStartMillis: Long,
    imperial: Boolean,
    strings: AppStrings,
    onSelectRawIndex: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val unitLabel = UnitFormatter.distanceUnitLabel(imperial)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.routePassesTitle) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                cluster.markers.forEach { marker ->
                    val elapsed = (marker.timestampMillis - rideStartMillis).coerceAtLeast(0L)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectRawIndex(marker.rawIndex)
                                onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${marker.unitNumber} $unitLabel · ${formatBearingDegrees(marker.bearingDegrees)}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${strings.elapsedTimeLabel} ${formatInspectionDuration(elapsed)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel)
            }
        },
    )
}

/**
 * TASK-419 perf: bounded in-memory cache of shaped scrub-pill text layouts so dragging across
 * unchanged formatted speed/altitude strings skips HarfBuzz/Skia shaping on the UI thread.
 */
private class PillTextLayoutCache(
    private val measurer: androidx.compose.ui.text.TextMeasurer,
    private val style: androidx.compose.ui.text.TextStyle,
    private val maxEntries: Int = 64,
) {
    private val entries = object : java.util.LinkedHashMap<String, androidx.compose.ui.text.TextLayoutResult>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, androidx.compose.ui.text.TextLayoutResult>?): Boolean =
            size > maxEntries
    }

    fun layout(text: String): androidx.compose.ui.text.TextLayoutResult =
        entries[text] ?: measurer.measure(text, style = style).also { entries[text] = it }
}
