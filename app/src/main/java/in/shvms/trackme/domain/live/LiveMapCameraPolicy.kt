package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.ui.localization.AppStrings
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * TASK-474 (SCOPE_1.9.8 §14.1): Live map camera policies for both Watching and Riding together.
 *
 * Mirrors iOS `LiveMapCamera.swift` 1:1 so Android and iOS share identical view transitions,
 * privacy gates, 3 km group radius, 5 s auto-switch interval, and telemetry values.
 *
 * A watcher's own location stays strictly on the device and only drives the local camera.
 */
enum class LiveWatchView(val telemetryValue: String) {
    HOST("a"),
    YOU("b"),
    BOTH("c"),
}

enum class LiveWatchLocationAccess(val telemetryValue: String) {
    NOT_ASKED("not_asked"),
    ALLOWED("granted"),
    DENIED("denied"),
}

data class GeoPoint(val lat: Double, val lng: Double) {
    val isValid: Boolean
        get() = lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0
}

object LiveWatchCamera {
    /** Next view after a GPS button tap once permission status is known. */
    fun next(after: LiveWatchView, access: LiveWatchLocationAccess): LiveWatchView {
        if (access != LiveWatchLocationAccess.ALLOWED) return LiveWatchView.HOST
        return when (after) {
            LiveWatchView.HOST -> LiveWatchView.YOU
            LiveWatchView.YOU -> LiveWatchView.BOTH
            LiveWatchView.BOTH -> LiveWatchView.HOST
        }
    }

    /** First tap on view A with undetermined location permission requests OS permission first. */
    fun needsPermissionPrompt(from: LiveWatchView, access: LiveWatchLocationAccess): Boolean =
        from == LiveWatchView.HOST && access == LiveWatchLocationAccess.NOT_ASKED

    /** Privacy note ("Your location stays on this device...") shows in views B and C only. */
    fun showsPrivacyNote(view: LiveWatchView, access: LiveWatchLocationAccess): Boolean =
        access == LiveWatchLocationAccess.ALLOWED &&
            (view == LiveWatchView.YOU || view == LiveWatchView.BOTH)

    /** Screen-reader label names the view the next tap will show. */
    fun accessibilityLabel(
        current: LiveWatchView,
        access: LiveWatchLocationAccess,
        hostName: String?,
        strings: AppStrings,
    ): String {
        val upcoming = if (access == LiveWatchLocationAccess.DENIED) {
            LiveWatchView.HOST
        } else {
            next(current, LiveWatchLocationAccess.ALLOWED)
        }
        return when (upcoming) {
            LiveWatchView.YOU -> strings.liveWatchLocateYou
            LiveWatchView.BOTH -> strings.liveWatchLocateEveryone
            LiveWatchView.HOST -> {
                val trimmed = hostName?.trim().orEmpty()
                if (trimmed.isNotEmpty()) {
                    String.format(Locale.getDefault(), strings.liveWatchLocateHost, trimmed)
                } else {
                    strings.liveWatchLocateHostNoName
                }
            }
        }
    }

    /** Coordinates to frame for the active watch view; empty when no fix is available yet. */
    fun pointsForBounds(
        view: LiveWatchView,
        host: GeoPoint?,
        you: GeoPoint?,
    ): List<GeoPoint> {
        val validHost = host?.takeIf { it.isValid }
        val validYou = you?.takeIf { it.isValid }
        return when (view) {
            LiveWatchView.HOST -> listOfNotNull(validHost)
            LiveWatchView.YOU -> listOfNotNull(validYou)
            LiveWatchView.BOTH -> when {
                validHost != null && validYou != null -> listOf(validHost, validYou)
                validHost != null -> listOf(validHost)
                validYou != null -> listOf(validYou)
                else -> emptyList()
            }
        }
    }
}

enum class LiveRideGroupView {
    YOU,
    GROUP;

    fun other(): LiveRideGroupView = if (this == YOU) GROUP else YOU
}

object LiveRideGroupCamera {
    const val SWITCH_INTERVAL_MS: Long = 5_000L
    const val GROUP_RADIUS_METERS: Double = 3_000.0
    private const val EARTH_RADIUS_METERS = 6_371_000.0

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        if (!a.isValid || !b.isValid) return Double.POSITIVE_INFINITY
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLng = Math.toRadians(b.lng - a.lng)
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val sinLat = sin(dLat / 2.0)
        val sinLng = sin(dLng / 2.0)
        val h = sinLat.pow(2) + cos(lat1) * cos(lat2) * sinLng.pow(2)
        return 2.0 * EARTH_RADIUS_METERS * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Riders within 3 km of you; anyone farther or invalid stays off screen. */
    fun ridersInRange(you: GeoPoint, riders: List<GeoPoint>): List<GeoPoint> {
        if (!you.isValid) return emptyList()
        return riders.filter { rider ->
            rider.isValid && distanceMeters(you, rider) <= GROUP_RADIUS_METERS
        }
    }

    /** No one within 3 km: B equals A, so the camera stays on you. */
    fun hasGroupView(you: GeoPoint?, riders: List<GeoPoint>): Boolean {
        val validYou = you?.takeIf { it.isValid } ?: return false
        return ridersInRange(validYou, riders).isNotEmpty()
    }

    fun resolved(
        view: LiveRideGroupView,
        you: GeoPoint?,
        riders: List<GeoPoint>,
    ): LiveRideGroupView = if (hasGroupView(you, riders)) view else LiveRideGroupView.YOU

    /** Points for view B (you + every rider within 3 km), or empty when there is no group view. */
    fun groupPoints(you: GeoPoint, riders: List<GeoPoint>): List<GeoPoint> {
        val near = ridersInRange(you, riders)
        if (near.isEmpty()) return emptyList()
        return listOf(you) + near
    }

    /** Screen-reader label names the view a tap will show. */
    fun accessibilityLabel(current: LiveRideGroupView, strings: AppStrings): String =
        if (current == LiveRideGroupView.YOU) strings.liveRideShowGroup else strings.liveWatchLocateYou
}
