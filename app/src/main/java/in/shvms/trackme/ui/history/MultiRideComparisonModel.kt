package `in`.shvms.trackme.ui.history

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.domain.export.ComparisonOverlayPanel
import `in`.shvms.trackme.domain.export.ComparisonOverlayPlan
import `in`.shvms.trackme.domain.export.template.AggregateSelection
import `in`.shvms.trackme.domain.export.trimGpsPointsForExport
import `in`.shvms.trackme.domain.group.DestinationProgress
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.roundToInt

/** The comparison surface deliberately has a small, deterministic upper bound. */
internal const val MAX_COMPARISON_RIDES = 8
internal const val COMPARISON_PRIVACY_TRIM_METERS = 200.0

internal data class ComparisonRoute(
    val ride: RideWithPoints,
    val label: String,
    val points: List<GPSPointEntity>
)

internal data class ComparisonConnector(
    val from: GPSPointEntity,
    val to: GPSPointEntity,
    val fromLabel: String,
    val toLabel: String
)

/**
 * Orders rides oldest-first (A is always the first ride), caps the set, and applies the same
 * endpoint privacy trim used by share artifacts. Empty rides remain selectable, but are omitted
 * from map geometry by the screen.
 */
internal fun prepareComparisonRoutes(
    rides: List<RideWithPoints>,
    maxRides: Int = MAX_COMPARISON_RIDES
): List<ComparisonRoute> {
    require(maxRides > 0) { "maxRides must be positive" }
    return rides
        .sortedWith(compareBy<RideWithPoints> { it.ride.startTime }.thenBy { it.ride.id })
        .take(maxRides.coerceAtMost(MAX_COMPARISON_RIDES))
        .mapIndexed { index, ride ->
            ComparisonRoute(
                ride = ride,
                label = comparisonLabel(index),
                points = trimComparisonEndpoints(ride.points)
            )
        }
}

internal fun comparisonLabel(index: Int): String {
    require(index >= 0) { "index must be non-negative" }
    return if (index < 26) ('A'.code + index).toChar().toString() else "R${index + 1}"
}

/**
 * Connectors between legs that actually continue one another.
 *
 * This used to join *every* consecutive pair, which is right for a tour and wrong for everything
 * else: on a month of commutes it drew a line between two rides that have nothing to do with each
 * other beyond being adjacent in a sorted list. A connector asserts "this is where you carried on
 * from", so it is now drawn only where that is true, at the same tolerance
 * [AggregateSelection.CHAIN_JOIN_METERS] uses to decide a selection is a journey at all.
 */
internal fun comparisonConnectors(routes: List<ComparisonRoute>): List<ComparisonConnector> =
    routes.zipWithNext().mapNotNull { (previous, next) ->
        val from = previous.points.lastOrNull() ?: return@mapNotNull null
        val to = next.points.firstOrNull() ?: return@mapNotNull null
        val gap = DestinationProgress.haversineMeters(
            from.presentationLatitude, from.presentationLongitude,
            to.presentationLatitude, to.presentationLongitude,
        )
        if (gap > AggregateSelection.CHAIN_JOIN_METERS) return@mapNotNull null
        ComparisonConnector(from, to, previous.label, next.label)
    }

/** Builds the export legend without exposing ride titles to analytics or deep-link metadata. */
internal fun aggregatePreviewLegend(
    routes: List<ComparisonRoute>,
    fallbackTitle: String,
    showLegend: Boolean
): List<Pair<String, String>> = if (showLegend) {
    routes.take(MAX_COMPARISON_RIDES).map { route ->
        route.label to (route.ride.ride.title?.ifBlank { fallbackTitle } ?: fallbackTitle)
    }
} else {
    emptyList()
}

/**
 * What is laid over the multi-ride map in a frame of this size. The preview and the export both use
 * it, so a setting means the same thing in each (TASK-430).
 *
 * [showLegend] adds a title for each ride to the panel. It cannot bring a panel back: with
 * [StatsOverlayStyle.None] there is none, and that is the only thing that decides it.
 *
 * Every size is a fraction of the frame, so the same settings give the same picture at any size.
 */
internal fun comparisonOverlayPlan(
    placement: StatsOverlayStyle,
    showLegend: Boolean,
    routes: List<ComparisonRoute>,
    fallbackTitle: String,
    frameWidth: Int,
    frameHeight: Int,
): ComparisonOverlayPlan {
    val shortEdge = minOf(frameWidth, frameHeight)
    val rect = placement.rect()?.takeIf { routes.isNotEmpty() }
    val panel = rect?.let {
        val lines = listOf(routes.joinToString(" • ") { route -> route.label }) +
            aggregatePreviewLegend(routes, fallbackTitle, showLegend).map { (label, title) ->
                "$label  ${title.trim().replace(WHITESPACE, " ")}"
            }
        val lineHeight = shortEdge * OverlayMetrics.FIGURE_LINE_RATIO
        val verticalPadding = shortEdge * OverlayMetrics.VERTICAL_PADDING_RATIO
        // Height follows the number of rides rather than the shared rectangle, which is sized for
        // the single-ride figures and would clip the last rows.
        val height = lines.size * lineHeight + verticalPadding * 2f
        val top = if (placement.isCard) it.topPx(frameHeight) else frameHeight - height
        ComparisonOverlayPanel(
            lines = lines,
            left = it.leftPx(frameWidth),
            top = top,
            right = it.rightPx(frameWidth),
            bottom = top + height,
            cornerRadius = it.cornerRadiusPx(frameWidth, frameHeight),
            textSize = shortEdge * COMPARISON_TEXT_RATIO,
            lineHeight = lineHeight,
            horizontalPadding = it.widthFraction * frameWidth * OverlayMetrics.HORIZONTAL_PADDING_FRACTION,
            verticalPadding = verticalPadding,
        )
    }
    return ComparisonOverlayPlan(
        frameWidth = frameWidth,
        frameHeight = frameHeight,
        panel = panel,
        mapPaddingTop = if (panel != null && placement.isCard) ceil(panel.bottom).toInt() else 0,
        mapPaddingBottom = if (panel != null && !placement.isCard) ceil(panel.height).toInt() else 0,
        routePadding = maxOf(
            maxOf(frameWidth, frameHeight) * ROUTE_PADDING_RATIO,
            // A marker stands on its point, so at the top edge it needs its whole height.
            ExportRenderScale.markerSize(frameWidth) + shortEdge * 0.02f,
        ).roundToInt(),
    )
}

/**
 * The zoom that shows in a frame [exportWidthPx] wide exactly what the preview shows in one
 * [previewWidthPx] wide. Each zoom level doubles the scale, so this is the frames' ratio in levels.
 */
internal fun comparisonExportZoom(previewZoom: Float, previewWidthPx: Int, exportWidthPx: Int): Float =
    previewZoom + log2(exportWidthPx.toFloat() / previewWidthPx)

/** The same apparent text size as the single-ride panel, on the shared line height. */
private const val COMPARISON_TEXT_RATIO = 0.029f
private const val ROUTE_PADDING_RATIO = 0.06f
private val WHITESPACE = Regex("\\s+")

/**
 * Removes up to 200 m at each endpoint. A sparse/short route is returned unchanged so the map
 * still has a useful marker and never crashes while building bounds.
 */
internal fun trimComparisonEndpoints(
    points: List<GPSPointEntity>,
    trimMeters: Double = COMPARISON_PRIVACY_TRIM_METERS
): List<GPSPointEntity> = trimGpsPointsForExport(points, trimMeters)
