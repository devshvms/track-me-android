package `in`.shvms.trackme.domain.tracking

import android.os.PowerManager
import kotlin.math.ceil

/**
 * TASK-425 (G4) — scopes live map geometry copies, redraw cadence, and thermal throttling
 * strictly to map visibility. Zero effect on local GPS capture, persistence, or Live Share.
 */
enum class ThermalLevel {
    NOMINAL,
    MODERATE,
    SEVERE,
    CRITICAL,
    ;

    companion object {
        fun fromAndroidStatus(status: Int): ThermalLevel = when (status) {
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN,
            -> CRITICAL
            PowerManager.THERMAL_STATUS_SEVERE -> SEVERE
            PowerManager.THERMAL_STATUS_MODERATE -> MODERATE
            else -> NOMINAL
        }
    }
}

data class MapRenderBudget(
    val shouldBuildGeometry: Boolean,
    val minRebuildIntervalMs: Long,
    val maxPolylinePoints: Int,
    val allowHeavyAnimations: Boolean,
    val deferRecoverableExports: Boolean,
)

object MapPresentationPolicy {
    fun budget(isMapVisible: Boolean, thermalLevel: ThermalLevel): MapRenderBudget {
        if (!isMapVisible) {
            return MapRenderBudget(
                shouldBuildGeometry = false,
                minRebuildIntervalMs = Long.MAX_VALUE,
                maxPolylinePoints = 0,
                allowHeavyAnimations = false,
                deferRecoverableExports = thermalLevel == ThermalLevel.SEVERE || thermalLevel == ThermalLevel.CRITICAL,
            )
        }
        return when (thermalLevel) {
            ThermalLevel.NOMINAL -> MapRenderBudget(
                shouldBuildGeometry = true,
                minRebuildIntervalMs = 0L,
                maxPolylinePoints = 2_000,
                allowHeavyAnimations = true,
                deferRecoverableExports = false,
            )
            ThermalLevel.MODERATE -> MapRenderBudget(
                shouldBuildGeometry = true,
                minRebuildIntervalMs = 1_000L,
                maxPolylinePoints = 1_000,
                allowHeavyAnimations = true,
                deferRecoverableExports = false,
            )
            ThermalLevel.SEVERE -> MapRenderBudget(
                shouldBuildGeometry = true,
                minRebuildIntervalMs = 2_500L,
                maxPolylinePoints = 400,
                allowHeavyAnimations = false,
                deferRecoverableExports = true,
            )
            ThermalLevel.CRITICAL -> MapRenderBudget(
                shouldBuildGeometry = true,
                minRebuildIntervalMs = 5_000L,
                maxPolylinePoints = 200,
                allowHeavyAnimations = false,
                deferRecoverableExports = true,
            )
        }
    }

    /** Fast return frame & bounded polyline copy: preserves start, latest fix, and even stride. */
    fun <T> decimateForDisplay(points: List<T>, maxPoints: Int): List<T> {
        if (maxPoints <= 0 || points.isEmpty()) return emptyList()
        if (points.size <= maxPoints) return points
        if (maxPoints == 1) return listOf(points.last())
        if (maxPoints == 2) return listOf(points.first(), points.last())
        val step = ceil((points.size - 1).toDouble() / (maxPoints - 1).toDouble()).toInt().coerceAtLeast(1)
        val out = ArrayList<T>(maxPoints)
        var i = 0
        while (i < points.lastIndex) {
            out += points[i]
            i += step
        }
        out += points.last()
        return out
    }
}

/**
 * Pure visibility-gated geometry rebuild tracker used by Home map and unit tests to guarantee
 * zero hidden coordinate copies and fast foreground return without replaying a backlog.
 */
class VisibleMapGeometryGate<T> {
    private var lastBuildTimeMs: Long = Long.MIN_VALUE
    var rebuildCount: Int = 0
        private set
    var hiddenSkipCount: Int = 0
        private set
    var cachedPoints: List<T> = emptyList()
        private set

    fun update(
        source: List<T>,
        isMapVisible: Boolean,
        thermalLevel: ThermalLevel,
        nowMillis: Long,
        forceReturnFrame: Boolean = false,
    ): List<T> {
        val budget = MapPresentationPolicy.budget(isMapVisible, thermalLevel)
        if (!budget.shouldBuildGeometry) {
            hiddenSkipCount++
            return emptyList()
        }
        val elapsed = if (lastBuildTimeMs == Long.MIN_VALUE) Long.MAX_VALUE else (nowMillis - lastBuildTimeMs)
        if (!forceReturnFrame && elapsed < budget.minRebuildIntervalMs && cachedPoints.isNotEmpty()) {
            return cachedPoints
        }
        cachedPoints = MapPresentationPolicy.decimateForDisplay(source, budget.maxPolylinePoints)
        lastBuildTimeMs = nowMillis
        rebuildCount++
        return cachedPoints
    }
}
