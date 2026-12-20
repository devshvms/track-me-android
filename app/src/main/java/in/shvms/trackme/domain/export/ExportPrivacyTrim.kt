package `in`.shvms.trackme.domain.export

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal fun gpsDistanceMeters(from: GPSPointEntity, to: GPSPointEntity): Double {
    val earthRadius = 6_371_000.0
    val dLat = Math.toRadians(to.latitude - from.latitude)
    val dLon = Math.toRadians(to.longitude - from.longitude)
    val lat1 = Math.toRadians(from.latitude)
    val lat2 = Math.toRadians(to.latitude)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
    return earthRadius * 2.0 * atan2(sqrt(h), sqrt(1.0 - h))
}

internal data class PrivacyTrimResult(
    val points: List<GPSPointEntity>,
    val hiddenTooShortToTrim: Boolean,
)

/**
 * TASK-431 — trims a presentation-only route at each end.
 *
 * The stored ride and its GPS points are never mutated. When trim is enabled (`trimMeters > 0`)
 * and the route is `<= trimMeters * 2` (400 m or less for the default 200 m trim), the route
 * cannot be trimmed safely, so this returns an empty list with `hiddenTooShortToTrim = true`
 * rather than leaking the rider's exact start and finish.
 */
internal fun trimGpsPointsWithOutcome(
    points: List<GPSPointEntity>,
    trimMeters: Double,
    distanceMeters: (GPSPointEntity, GPSPointEntity) -> Double = ::gpsDistanceMeters
): PrivacyTrimResult {
    if (trimMeters <= 0.0) return PrivacyTrimResult(points, hiddenTooShortToTrim = false)
    if (points.size < 2) return PrivacyTrimResult(emptyList(), hiddenTooShortToTrim = points.isNotEmpty())

    val segmentDistances = DoubleArray(points.lastIndex)
    var totalMeters = 0.0
    for (index in segmentDistances.indices) {
        val segment = distanceMeters(points[index], points[index + 1]).coerceAtLeast(0.0)
        segmentDistances[index] = segment
        totalMeters += segment
    }

    if (totalMeters <= trimMeters * 2.0) {
        return PrivacyTrimResult(emptyList(), hiddenTooShortToTrim = true)
    }

    var startIndex = 0
    var startMeters = 0.0
    while (startIndex < points.lastIndex && startMeters < trimMeters) {
        startMeters += segmentDistances[startIndex]
        startIndex++
    }

    var endIndex = points.lastIndex
    var endMeters = 0.0
    while (endIndex > 0 && endMeters < trimMeters) {
        endMeters += segmentDistances[endIndex - 1]
        endIndex--
    }

    return if (startIndex < endIndex) {
        PrivacyTrimResult(points.subList(startIndex, endIndex + 1), hiddenTooShortToTrim = false)
    } else {
        PrivacyTrimResult(emptyList(), hiddenTooShortToTrim = true)
    }
}

internal fun trimGpsPointsForExport(
    points: List<GPSPointEntity>,
    trimMeters: Double,
    distanceMeters: (GPSPointEntity, GPSPointEntity) -> Double = ::gpsDistanceMeters
): List<GPSPointEntity> = trimGpsPointsWithOutcome(points, trimMeters, distanceMeters).points
