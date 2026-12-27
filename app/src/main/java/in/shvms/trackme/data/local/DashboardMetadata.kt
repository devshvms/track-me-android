package `in`.shvms.trackme.data.local

import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.PolyUtil
import `in`.shvms.trackme.data.local.dao.HomeDashboardRoutePoint
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude

/**
 * Bumped to 3 by TASK-231, which adds [RideEntity.dashboardRoutePolyline] to the rebuildable
 * metadata set, and to 4 by TASK-275, which adds [RideEntity.contentHash].
 *
 * The bump is the mechanism, not an accident of editing. Existing rows fall below the version, the
 * bounded reconciler sweeps them, and every row leaves the candidate set exactly once. A row whose
 * points were pruned simply reconciles to a null polyline -- it does not stay a candidate forever,
 * which a "polyline IS NULL" backfill condition would have caused.
 *
 * TASK-275 needed it for the same reason and nearly missed it: `contentHash` is written by
 * [withDashboardMetadata], which the backfill only calls for rows *below* the current version. Left
 * at 3, every ride that already existed would have kept a null hash forever, and the
 * re-import-your-own-export case would have stayed open for precisely the users who have history.
 */
const val HOME_DASHBOARD_METADATA_VERSION = 4

/**
 * TASK-246, shvm: "default thumbnail only for less than 50 points or distance is 0 or no points".
 *
 * Below this, a drawn shape is worse than no shape. A handful of samples renders as a stray tick
 * that reads like a broken route rather than a short one, and a ride that never moved normalises
 * against a zero span and comes out a dot in the middle of the tile. The glyph says "nothing to
 * show here" honestly; a two-point scribble does not.
 */
const val ROUTE_THUMBNAIL_MIN_POINTS = 50

/** The single rule for whether a History thumbnail draws a route or falls back to the glyph. */
fun routeThumbnailDrawsShape(pointCount: Int, distanceMeters: Double): Boolean =
    pointCount >= ROUTE_THUMBNAIL_MIN_POINTS && distanceMeters > 0.0

/**
 * Point budget for the stored thumbnail shape. 40 vertices is more than a 52dp box can resolve and
 * holds the encoded string to a few hundred bytes, so the History projection stays a single-row read.
 */
const val DASHBOARD_ROUTE_POLYLINE_POINTS = 40

/**
 * Sentinel written to [RideEntity.dashboardRoutePolyline] when a ride has >= 2 points that
 * cannot form a drawable route (e.g. all points at one coordinate). Distinct from `null`
 * ("not yet checked") so `getBackfillCandidates`'s `dashboardRoutePolyline IS NULL` clause
 * never re-selects the row; all UI readers treat empty and null identically (fallback glyph).
 */
const val NO_DRAWABLE_ROUTE_POLYLINE = ""

/**
 * The stored thumbnail shape, in the same encoded-polyline format the export path has used since
 * 1.8.4 (`ImageExporter` -> `PolyUtil.encode`). Derived from the same point list that produces the
 * count, so the two facts on the row can never disagree about whether a ride has a route.
 *
 * Sampling reuses [HomeDashboardRepository.downsampleRoute] rather than a second thinning rule --
 * one definition of "which points survive" for both the Home preview and this.
 */
fun dashboardRoutePolylineFromPoints(points: List<GPSPointEntity>): String? {
    if (points.size < 2) return null
    val presentationPoints = buildList {
        points.forEach { point ->
            val coordinate = HomeDashboardRoutePoint(
                point.presentationLatitude,
                point.presentationLongitude,
            )
            if (lastOrNull() != coordinate) add(coordinate)
        }
    }
    val sampled = HomeDashboardRepository.downsampleRoute(
        presentationPoints,
        DASHBOARD_ROUTE_POLYLINE_POINTS,
    )
    if (sampled.size < 2) return null
    return PolyUtil.encode(sampled.map { LatLng(it.latitude, it.longitude) })
}

/** Applies the one canonical qualification rule after aggregate metadata has been persisted. */
fun withDashboardMetadata(
    ride: RideEntity,
    activeDurationMillis: Long,
    pointCount: Int = ride.dashboardPointCount,
    // TASK-246: deliberately has no default. It used to default to the ride's existing polyline,
    // which reads as harmless preservation but silently produced null on every path that builds a
    // fresh entity -- cloud download, GPX import, orphan recovery -- while still stamping the
    // current metadata version, so the backfill's version gate skipped those rows forever and they
    // kept the generic glyph. Requiring the argument makes the compiler ask the question at every
    // call site, which is the only reason all five of them are now correct.
    routePolyline: String?,
    // TASK-275: no default either, and for the same reason TASK-246 gave. A default would silently
    // preserve null on exactly the paths that construct a fresh entity -- import, cloud download,
    // orphan recovery -- which are the paths whose rides most need an identity. Compute it from the
    // same point list that produced the count and the polyline, so all three facts agree.
    contentHash: String?,
): RideEntity {
    val duration = activeDurationMillis.coerceAtLeast(0L)
    val distance = ride.postRideCalculation?.distance ?: 0.0
    val complete = ride.endTime?.let { it > ride.startTime } == true && ride.postRideCalculation != null
    val junk = distance < 10.0 && duration < 120_000L
    return ride.copy(
        qualifiesForStats = complete && !ride.isSample && !ride.pendingDelete && !junk,
        dashboardActiveDurationMillis = duration,
        dashboardPointCount = pointCount.coerceAtLeast(0),
        dashboardRoutePolyline = routePolyline,
        dashboardMetadataVersion = HOME_DASHBOARD_METADATA_VERSION,
        contentHash = contentHash ?: ride.contentHash,
    )
}

/**
 * Marks a completed row as reconciled without pretending unknown active time is wall time. The
 * route shape is still stored: a ride whose active duration cannot be proven may still have a
 * perfectly drawable track, and the thumbnail is not gated on qualifying for stats.
 */
fun withUnavailableDashboardMetadata(
    ride: RideEntity,
    pointCount: Int,
    // TASK-246: no default, for the reason given on `withDashboardMetadata`.
    routePolyline: String?,
): RideEntity = ride.copy(
    qualifiesForStats = false,
    dashboardActiveDurationMillis = 0L,
    dashboardPointCount = pointCount.coerceAtLeast(0),
    dashboardRoutePolyline = routePolyline,
    dashboardMetadataVersion = HOME_DASHBOARD_METADATA_VERSION,
)

/**
 * Reconstructs the same pause-excluded interval sum used at recording finalisation. A single point
 * cannot prove a duration, so null means "unknown" and keeps the ride out of dashboard summaries.
 */
/**
 * TASK-259: the one rule for whether the interval between two fixes counts as moving time.
 *
 * Found by review. Five paths computed active duration and **three of them disagreed**: ride
 * finalisation, crash recovery and this reconstruction counted every positive gap; `GPSProcessor`
 * capped at 15 s; the cloud path capped at 60 s behind a comment claiming it matched the processor,
 * which it never did. A ride's duration -- and therefore its average speed, its dashboard totals and
 * anything derived from them -- changed depending on which path last touched it.
 *
 * That is the same defect shape as TASK-239's elevation and TASK-246's thumbnails: one quantity,
 * several implementations, silently drifting. The fix is one function, called everywhere.
 *
 * **The threshold is [RideGaps.GAP_THRESHOLD_MILLIS], deliberately.** 25 s is already what this app
 * *calls* a GPS signal gap -- it is the number behind the count shown in Recording details and
 * behind TASK-257's dotted segments. A stretch the app reports to a rider as a gap is a stretch it
 * should not also be counting as time they spent moving.
 */
fun countsAsMovingTime(previous: GPSPointEntity, current: GPSPointEntity): Boolean {
    if (previous.isPaused || current.isPaused) return false
    val gap = current.timestamp - previous.timestamp
    return gap > 0L && gap <= `in`.shvms.trackme.domain.processor.RideGaps.GAP_THRESHOLD_MILLIS
}

fun dashboardActiveDurationFromPoints(points: List<GPSPointEntity>): Long? {
    if (points.size < 2) return null
    var activeDurationMillis = 0L
    for (index in 1 until points.size) {
        val previous = points[index - 1]
        val current = points[index]
        if (countsAsMovingTime(previous, current)) {
            activeDurationMillis += current.timestamp - previous.timestamp
        }
    }
    return activeDurationMillis
}
