package `in`.shvms.trackme.domain.route

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.processor.RouteCoordinate
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** TASK-420 (R1/R2) — storage-agnostic route point used for Run/Walk markers and de-jitter. */
internal data class RouteOverlaySample(
    val rawIndex: Int,
    val latitude: Double,
    val longitude: Double,
    val timestampMillis: Long,
    val isPaused: Boolean = false,
    val cumulativeDistanceMeters: Double? = null,
)

/** One completed canonical km/mile marker anchored to an original [rawIndex]. */
internal data class RouteDistanceMarker(
    val unitNumber: Int,
    val rawIndex: Int,
    val latitude: Double,
    val longitude: Double,
    val timestampMillis: Long,
    val bearingDegrees: Double,
)

/** One visible map shield — either a single pass ("2") or a colliding group ("2 · 5"). */
internal data class RouteMarkerCluster(
    val markers: List<RouteDistanceMarker>,
    val latitude: Double,
    val longitude: Double,
    val label: String,
) {
    val isMultiPass: Boolean get() = markers.size > 1
}

/**
 * TASK-420 (R3) — pedestrian path-matching contract.
 * No third-party geometry source is licensed or enabled in v1.9.6, so the default provider
 * always returns [PathMatchResult.RecordedTraceFallback] and never modifies canonical distance.
 */
internal sealed class PathMatchResult {
    data class RecordedTraceFallback(val coordinates: List<RouteCoordinate>) : PathMatchResult()
    data class Matched(val coordinates: List<RouteCoordinate>) : PathMatchResult()
}

internal interface PathMatchingProvider {
    fun matchPedestrianPath(
        coordinates: List<RouteCoordinate>,
        persona: RidePersona,
    ): PathMatchResult
}

internal object NoOpPathMatchingProvider : PathMatchingProvider {
    override fun matchPedestrianPath(
        coordinates: List<RouteCoordinate>,
        persona: RidePersona,
    ): PathMatchResult = PathMatchResult.RecordedTraceFallback(coordinates)
}

internal object RunWalkRouteOverlay {
    const val METERS_PER_KM = 1_000.0
    const val METERS_PER_MILE = 1_609.344
    const val MAX_DEJITTER_DISPLACEMENT_METERS = 3.5
    private const val MAX_NEIGHBOR_STEP_METERS = 25.0

    fun isEligible(persona: RidePersona): Boolean =
        persona == RidePersona.RUN || persona == RidePersona.WALK

    /**
     * R1: density-aware stroke width in pixels for GoogleMap Polyline.
     * Non-Run/Walk rides keep the shipped `10f` px line unchanged; Run/Walk stays strictly
     * thinner (`< 10f` px) across every tested screen density (2.0, 2.625, 3.0, 3.5+).
     */
    fun strokeWidthPx(persona: RidePersona, isZoomedIn: Boolean, density: Float): Float {
        val safeDensity = density.coerceAtLeast(1f)
        if (!isEligible(persona)) return 10f
        val dp = if (isZoomedIn) 2.8f else 2.2f
        return (dp * safeDensity).coerceIn(4f, 9.0f)
    }

    /**
     * R1: gentle offline display-only de-jitter.
     * Keeps endpoints anchored, leaves sharp corners / parallel paths intact by capping per-point
     * displacement to [MAX_DEJITTER_DISPLACEMENT_METERS], and NEVER touches stored distance.
     */
    fun dejitterDisplayCoordinates(
        coordinates: List<RouteCoordinate>,
        maxDisplacementMeters: Double = MAX_DEJITTER_DISPLACEMENT_METERS,
    ): List<RouteCoordinate> {
        if (coordinates.size < 3) return coordinates
        val result = ArrayList<RouteCoordinate>(coordinates.size)
        result += coordinates.first()
        for (i in 1 until coordinates.lastIndex) {
            val prev = coordinates[i - 1]
            val curr = coordinates[i]
            val next = coordinates[i + 1]
            val dPrev = haversineMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            val dNext = haversineMeters(curr.latitude, curr.longitude, next.latitude, next.longitude)
            if (dPrev > MAX_NEIGHBOR_STEP_METERS || dNext > MAX_NEIGHBOR_STEP_METERS) {
                result += curr
                continue
            }
            val avgLat = (prev.latitude + curr.latitude * 2.0 + next.latitude) * 0.25
            val avgLng = (prev.longitude + curr.longitude * 2.0 + next.longitude) * 0.25
            val shift = haversineMeters(curr.latitude, curr.longitude, avgLat, avgLng)
            if (shift <= maxDisplacementMeters || shift < 1e-6) {
                result += RouteCoordinate(avgLat, avgLng)
            } else {
                val ratio = maxDisplacementMeters / shift
                result += RouteCoordinate(
                    latitude = curr.latitude + (avgLat - curr.latitude) * ratio,
                    longitude = curr.longitude + (avgLng - curr.longitude) * ratio,
                )
            }
        }
        result += coordinates.last()
        return result
    }

    /** R3: always falls back to the recorded trace when switch is off or provider declines. */
    fun resolveDisplayPath(
        recordedCoordinates: List<RouteCoordinate>,
        persona: RidePersona,
        isPathMatchingEnabled: Boolean,
        provider: PathMatchingProvider = NoOpPathMatchingProvider,
    ): List<RouteCoordinate> {
        if (!isPathMatchingEnabled || !isEligible(persona) || recordedCoordinates.size < 2) {
            return recordedCoordinates
        }
        return when (val result = provider.matchPedestrianPath(recordedCoordinates, persona)) {
            is PathMatchResult.Matched -> result.coordinates.ifEmpty { recordedCoordinates }
            is PathMatchResult.RecordedTraceFallback -> result.coordinates.ifEmpty { recordedCoordinates }
        }
    }

    /**
     * R2: computes one marker per completed km (or mile) using canonical distance.
     * Never derives distance from de-jittered geometry or path-matched lines.
     */
    fun buildDistanceMarkers(
        samples: List<RouteOverlaySample>,
        imperial: Boolean = false,
        authoritativeTotalDistanceMeters: Double? = null,
    ): List<RouteDistanceMarker> {
        if (samples.size < 2) return emptyList()
        val unitMeters = if (imperial) METERS_PER_MILE else METERS_PER_KM
        val cumDist = canonicalCumulativeDistances(samples, authoritativeTotalDistanceMeters)
        val total = cumDist.lastOrNull() ?: return emptyList()
        val maxCompleted = floor(total / unitMeters).toInt()
        if (maxCompleted <= 0) return emptyList()

        val markers = ArrayList<RouteDistanceMarker>(maxCompleted)
        var cursor = 0
        for (unit in 1..maxCompleted) {
            val target = unit * unitMeters
            while (cursor < cumDist.lastIndex - 1 && cumDist[cursor + 1] < target) {
                cursor++
            }
            val a = samples[cursor]
            val b = samples[cursor + 1]
            val dA = cumDist[cursor]
            val dB = cumDist[cursor + 1]
            val frac = if (dB > dA) ((target - dA) / (dB - dA)).coerceIn(0.0, 1.0) else 0.0
            val lat = a.latitude + (b.latitude - a.latitude) * frac
            val lng = a.longitude + (b.longitude - a.longitude) * frac
            val ts = (a.timestampMillis + ((b.timestampMillis - a.timestampMillis) * frac)).toLong()
            val anchorIndex = if (frac <= 0.5) a.rawIndex else b.rawIndex
            val bearing = bearingDegrees(a.latitude, a.longitude, b.latitude, b.longitude)
            markers += RouteDistanceMarker(
                unitNumber = unit,
                rawIndex = anchorIndex,
                latitude = lat,
                longitude = lng,
                timestampMillis = ts,
                bearingDegrees = bearing,
            )
        }
        return markers
    }

    /**
     * R2: reduces overview label clutter and merges physically colliding markers into
     * time-ordered pass clusters like `"2 · 5"`.
     */
    fun clusterMarkers(
        markers: List<RouteDistanceMarker>,
        overviewScale: Boolean,
        clusterRadiusMeters: Double = if (overviewScale) 110.0 else 40.0,
    ): List<RouteMarkerCluster> {
        if (markers.isEmpty()) return emptyList()
        val filtered = if (overviewScale && markers.size > 10) {
            val stride = if (markers.size > 24) 5 else 2
            markers.filter { it.unitNumber == 1 || it.unitNumber % stride == 0 || it.unitNumber == markers.last().unitNumber }
        } else {
            markers
        }

        val groups = mutableListOf<MutableList<RouteDistanceMarker>>()
        val sumLats = mutableListOf<Double>()
        val sumLngs = mutableListOf<Double>()
        for (marker in filtered) {
            var matchedIndex = -1
            for (g in groups.indices) {
                val count = groups[g].size
                val centerLat = sumLats[g] / count
                val centerLng = sumLngs[g] / count
                if (haversineMeters(centerLat, centerLng, marker.latitude, marker.longitude) <= clusterRadiusMeters) {
                    matchedIndex = g
                    break
                }
            }
            if (matchedIndex >= 0) {
                groups[matchedIndex] += marker
                sumLats[matchedIndex] += marker.latitude
                sumLngs[matchedIndex] += marker.longitude
            } else {
                groups += mutableListOf(marker)
                sumLats += marker.latitude
                sumLngs += marker.longitude
            }
        }

        return groups.mapIndexed { g, group ->
            val ordered = group.sortedBy { it.unitNumber }
            val label = when {
                ordered.size == 1 -> ordered[0].unitNumber.toString()
                ordered.size <= 3 -> ordered.joinToString(" · ") { it.unitNumber.toString() }
                else -> "${ordered[0].unitNumber} · ${ordered[1].unitNumber} +${ordered.size - 2}"
            }
            RouteMarkerCluster(
                markers = ordered,
                latitude = sumLats[g] / ordered.size,
                longitude = sumLngs[g] / ordered.size,
                label = label,
            )
        }
    }

    fun fromEntities(points: List<GPSPointEntity>): List<RouteOverlaySample> =
        points.mapIndexed { index, pt ->
            RouteOverlaySample(
                rawIndex = index,
                latitude = pt.presentationLatitude,
                longitude = pt.presentationLongitude,
                timestampMillis = pt.timestamp,
                isPaused = pt.isPaused,
                cumulativeDistanceMeters = pt.cumulativeDistanceMeters?.takeIf { it.isFinite() },
            )
        }

    fun canonicalCumulativeDistances(
        samples: List<RouteOverlaySample>,
        authoritativeTotalDistanceMeters: Double? = null,
    ): DoubleArray {
        val result = DoubleArray(samples.size)
        val hasCheckpoints = samples.count { it.cumulativeDistanceMeters != null } >= max(2, samples.size / 2)
        if (hasCheckpoints) {
            var running = 0.0
            for (i in samples.indices) {
                samples[i].cumulativeDistanceMeters?.let { cp ->
                    if (cp.isFinite()) running = max(running, cp)
                }
                result[i] = running
            }
            return result
        }
        var running = 0.0
        for (i in 1 until samples.size) {
            val prev = samples[i - 1]
            val curr = samples[i]
            if (!prev.isPaused && !curr.isPaused) {
                running += haversineMeters(prev.latitude, prev.longitude, curr.latitude, curr.longitude)
            }
            result[i] = running
        }
        val official = authoritativeTotalDistanceMeters?.takeIf { it.isFinite() && it >= 0.0 }
        if (official != null && running > 0.0) {
            val scale = official / running
            for (i in result.indices) {
                result[i] = (result[i] * scale).coerceAtMost(official)
            }
        }
        return result
    }

    internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = (lat2 - lat1) * PI / 180.0
        val dLon = (lon2 - lon1) * PI / 180.0
        val rLat1 = lat1 * PI / 180.0
        val rLat2 = lat2 * PI / 180.0
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(rLat1) * cos(rLat2) * sin(dLon / 2) * sin(dLon / 2)
        return r * 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
    }

    internal fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rLat1 = lat1 * PI / 180.0
        val rLat2 = lat2 * PI / 180.0
        val dLon = (lon2 - lon1) * PI / 180.0
        val y = sin(dLon) * cos(rLat2)
        val x = cos(rLat1) * sin(rLat2) - sin(rLat1) * cos(rLat2) * cos(dLon)
        val deg = atan2(y, x) * 180.0 / PI
        return (deg + 360.0) % 360.0
    }
}
