package `in`.shvms.trackme.domain.recap

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude
import `in`.shvms.trackme.domain.export.trimGpsPointsWithOutcome
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.processor.RideGaps
import `in`.shvms.trackme.domain.processor.RouteCoordinate
import `in`.shvms.trackme.domain.export.template.PixelBox
import `in`.shvms.trackme.domain.export.template.RouteProjection
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Processed route for a recap trip (SCOPE_1.9.8 §13):
 * 1. First and last 300 m trimmed (`trimGpsPointsWithOutcome`).
 * 2. GPS spikes & standing-still jitter dropped; gaps preserved.
 * 3. Simplified with Douglas–Peucker at ~0.3% of the trip's size.
 * 4. Smoothed with one Chaikin pass per contiguous run.
 *
 * Never invents roads or bridges unrecorded gaps: [gapSegmentIndices] marks segments between
 * point `i` and `i + 1` that must render as thin dashed straight lines.
 */
internal data class ProcessedRecapRoute(
    val coordinates: List<RouteCoordinate>,
    /** Index `i` means segment `coordinates[i] -> coordinates[i + 1]` is an unrecorded gap. */
    val gapSegmentIndices: Set<Int>,
    /** Normalized `[x0, y0, x1, y1, ...]` in `0f..1f` for short-trip route cards (no map under it). */
    val normalizedCardShape: FloatArray?,
    /** Gap segment indices inside [normalizedCardShape] (same vertex layout). */
    val cardGapSegments: Set<Int>,
    val anchorLat: Double?,
    val anchorLng: Double?,
    val destinationLat: Double?,
    val destinationLng: Double?,
    val trimmedAverageSpeedMps: Double? = null,
)

internal object RecapRouteProcessor {
    const val RECAP_PRIVACY_TRIM_METERS = 300.0
    private const val MIN_JITTER_METERS = 4.0
    private const val SPIKE_MAX_WINDOW_MILLIS = 10_000L
    private const val SPIKE_SPEED_MULTIPLIER = 1.5
    private const val DOUGLAS_PEUCKER_FRACTION = 0.003
    private const val MIN_DP_EPSILON_DEGREES = 0.00003

    /** Resolves [RidePersona.AUTO] by average speed per SCOPE_1.9.8 §13; keeps explicit personas. */
    fun resolvePersonaBySpeed(
        persona: RidePersona,
        averageSpeedMps: Double?,
    ): RidePersona {
        if (persona != RidePersona.AUTO) return persona
        val speedMps = averageSpeedMps?.takeIf { it.isFinite() && it > 0.0 } ?: return RidePersona.CYCLING
        val kmh = speedMps * 3.6
        return when {
            kmh < 7.0 -> RidePersona.WALK
            kmh < 15.0 -> RidePersona.RUN
            kmh < 30.0 -> RidePersona.CYCLING
            kmh < 55.0 -> RidePersona.BIKE_DRIVE
            else -> RidePersona.CAR_DRIVE
        }
    }

    internal fun trimmedAverageSpeedMps(trimmedPoints: List<GPSPointEntity>): Double? {
        if (trimmedPoints.size < 2) return null
        var activeMeters = 0.0
        var activeSeconds = 0.0
        for (i in 1 until trimmedPoints.size) {
            val prev = trimmedPoints[i - 1]
            val curr = trimmedPoints[i]
            if (prev.isPaused || curr.isPaused) continue
            val dtSec = (curr.timestamp - prev.timestamp) / 1000.0
            if (dtSec > 0.0) {
                activeMeters += RideGaps.haversineMetres(prev, curr)
                activeSeconds += dtSec
            }
        }
        if (activeSeconds > 0.0 && activeMeters > 0.0) {
            return activeMeters / activeSeconds
        }
        val recordedSpeeds = trimmedPoints
            .filter { !it.isPaused && it.speed.isFinite() && it.speed > 0f }
            .map { it.speed.toDouble() }
        return if (recordedSpeeds.isNotEmpty()) recordedSpeeds.average() else null
    }

    private fun hiddenRoute() = ProcessedRecapRoute(
        coordinates = emptyList(),
        gapSegmentIndices = emptySet(),
        normalizedCardShape = null,
        cardGapSegments = emptySet(),
        anchorLat = null,
        anchorLng = null,
        destinationLat = null,
        destinationLng = null,
        trimmedAverageSpeedMps = null,
    )

    fun process(
        rawPoints: List<GPSPointEntity>,
        persona: RidePersona,
        trimMeters: Double = RECAP_PRIVACY_TRIM_METERS,
    ): ProcessedRecapRoute {
        if (rawPoints.isEmpty()) {
            return hiddenRoute()
        }
        val sorted = rawPoints.sortedBy { it.timestamp }

        val trimmed = trimGpsPointsWithOutcome(sorted, trimMeters)
        if (trimmed.hiddenTooShortToTrim || trimmed.points.size < 2) {
            return hiddenRoute()
        }

        val trimmedSpeedMps = trimmedAverageSpeedMps(trimmed.points)
        val effectivePersona = resolvePersonaBySpeed(persona, trimmedSpeedMps)
        val runs = RideGaps.recordedRuns(trimmed.points, effectivePersona)
        if (runs.isEmpty()) {
            return hiddenRoute()
        }

        val allTrimmedCoords = trimmed.points.map { RouteCoordinate(it.presentationLatitude, it.presentationLongitude) }
        val minLat = allTrimmedCoords.minOf { it.latitude }
        val maxLat = allTrimmedCoords.maxOf { it.latitude }
        val minLng = allTrimmedCoords.minOf { it.longitude }
        val maxLng = allTrimmedCoords.maxOf { it.longitude }
        val diagDegrees = hypot(maxLat - minLat, maxLng - minLng)
        val epsilon = max(MIN_DP_EPSILON_DEGREES, diagDegrees * DOUGLAS_PEUCKER_FRACTION)

        val cleanedRuns = runs.mapNotNull { run ->
            val despiked = dropSpikesAndJitter(run, effectivePersona)
            if (despiked.size < 2) null
            else chaikinOnce(douglasPeucker(despiked, epsilon))
        }

        if (cleanedRuns.isEmpty()) {
            return hiddenRoute()
        }

        val flattened = ArrayList<RouteCoordinate>()
        val gaps = HashSet<Int>()
        cleanedRuns.forEachIndexed { runIdx, runCoords ->
            if (runIdx > 0 && flattened.isNotEmpty()) {
                gaps.add(flattened.size - 1)
            }
            flattened.addAll(runCoords)
        }
        if (flattened.size < 2) {
            return hiddenRoute()
        }

        val cardShape = buildNormalizedCardShape(flattened)
        val first = flattened.first()
        val last = flattened.last()

        return ProcessedRecapRoute(
            coordinates = flattened,
            gapSegmentIndices = gaps,
            normalizedCardShape = cardShape,
            cardGapSegments = gaps,
            anchorLat = first.latitude,
            anchorLng = first.longitude,
            destinationLat = last.latitude,
            destinationLng = last.longitude,
            trimmedAverageSpeedMps = trimmedSpeedMps,
        )
    }

    internal fun dropSpikesAndJitter(
        run: List<GPSPointEntity>,
        persona: RidePersona,
    ): List<RouteCoordinate> {
        if (run.size <= 2) {
            return run.map { RouteCoordinate(it.presentationLatitude, it.presentationLongitude) }
        }
        val spikeCeilingMps = RideGaps.maxPlausibleSpeedMps(persona) * SPIKE_SPEED_MULTIPLIER
        val kept = ArrayList<GPSPointEntity>(run.size)
        kept.add(run.first())

        for (i in 1 until run.size - 1) {
            val prev = kept.last()
            val curr = run[i]
            val dtMillis = (curr.timestamp - prev.timestamp).coerceAtLeast(0L)
            val dist = RideGaps.haversineMetres(prev, curr)
            if (dtMillis in 1..SPIKE_MAX_WINDOW_MILLIS) {
                val speedMps = dist / (dtMillis / 1000.0)
                if (speedMps > spikeCeilingMps) continue
            }
            if (dist < MIN_JITTER_METERS) continue
            kept.add(curr)
        }
        val last = run.last()
        val prev = kept.last()
        val dtLast = (last.timestamp - prev.timestamp).coerceAtLeast(0L)
        val distLast = RideGaps.haversineMetres(prev, last)
        val isLastSpike = dtLast in 1..SPIKE_MAX_WINDOW_MILLIS &&
            (distLast / (dtLast / 1000.0)) > spikeCeilingMps
        if (!isLastSpike && (kept.size == 1 || distLast > 0.0)) {
            kept.add(last)
        }
        return kept.map { RouteCoordinate(it.presentationLatitude, it.presentationLongitude) }
    }

    internal fun douglasPeucker(
        points: List<RouteCoordinate>,
        epsilonDegrees: Double,
    ): List<RouteCoordinate> {
        if (points.size <= 2) return points
        var maxDist = 0.0
        var maxIdx = 0
        val start = points.first()
        val end = points.last()

        for (i in 1 until points.size - 1) {
            val d = perpendicularDistanceDegrees(points[i], start, end)
            if (d > maxDist) {
                maxDist = d
                maxIdx = i
            }
        }
        return if (maxDist > epsilonDegrees && maxIdx > 0) {
            val left = douglasPeucker(points.subList(0, maxIdx + 1), epsilonDegrees)
            val right = douglasPeucker(points.subList(maxIdx, points.size), epsilonDegrees)
            left.dropLast(1) + right
        } else {
            listOf(start, end)
        }
    }

    internal fun chaikinOnce(points: List<RouteCoordinate>): List<RouteCoordinate> {
        if (points.size <= 2) return points
        val out = ArrayList<RouteCoordinate>(points.size * 2)
        out.add(points.first())
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            out.add(
                RouteCoordinate(
                    latitude = a.latitude * 0.75 + b.latitude * 0.25,
                    longitude = a.longitude * 0.75 + b.longitude * 0.25,
                )
            )
            out.add(
                RouteCoordinate(
                    latitude = a.latitude * 0.25 + b.latitude * 0.75,
                    longitude = a.longitude * 0.25 + b.longitude * 0.75,
                )
            )
        }
        out.add(points.last())
        return out
    }

    private fun perpendicularDistanceDegrees(
        p: RouteCoordinate,
        a: RouteCoordinate,
        b: RouteCoordinate,
    ): Double {
        val dx = b.longitude - a.longitude
        val dy = b.latitude - a.latitude
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-18) {
            return hypot(p.longitude - a.longitude, p.latitude - a.latitude)
        }
        val t = (((p.longitude - a.longitude) * dx + (p.latitude - a.latitude) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projLng = a.longitude + t * dx
        val projLat = a.latitude + t * dy
        return hypot(p.longitude - projLng, p.latitude - projLat)
    }

    private fun buildNormalizedCardShape(coords: List<RouteCoordinate>): FloatArray? {
        if (coords.size < 2) return null
        val box = PixelBox(0.08f, 0.08f, 0.92f, 0.92f)
        val projection = RouteProjection.fit(coords, box) ?: return null
        val out = FloatArray(coords.size * 2)
        coords.forEachIndexed { i, coord ->
            val projected = projection.project(coord)
            out[2 * i] = projected.x.coerceIn(0f, 1f)
            out[2 * i + 1] = projected.y.coerceIn(0f, 1f)
        }
        return out
    }
}
