package `in`.shvms.trackme.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import `in`.shvms.trackme.domain.route.RouteMarkerCluster
import kotlin.math.floor

/** An edge-to-edge map overlay can only measure distance after projecting onto the viewport. */
internal fun <T> spacedInspectionMarkers(
    candidates: List<T>,
    spacing: Float,
    width: Int,
    height: Int,
    project: (T) -> Pair<Int, Int>?,
): List<T> {
    if (width <= 0 || height <= 0 || spacing <= 0f) return emptyList()
    val cells = mutableMapOf<Pair<Int, Int>, MutableList<Pair<Int, Int>>>()
    val minDistanceSquared = spacing.toDouble() * spacing
    return candidates.filter { candidate ->
        val point = project(candidate) ?: return@filter false
        val (x, y) = point
        if (x !in 0 until width || y !in 0 until height) return@filter false
        val column = floor(x / spacing).toInt()
        val row = floor(y / spacing).toInt()
        for (i in column - 1..column + 1) {
            for (j in row - 1..row + 1) {
                if (cells[i to j]?.any { (px, py) ->
                        val dx = (x - px).toDouble()
                        val dy = (y - py).toDouble()
                        dx * dx + dy * dy < minDistanceSquared
                    } == true
                ) return@filter false
            }
        }
        cells.getOrPut(column to row) { mutableListOf() }.add(point)
        true
    }
}

@Composable
internal fun rememberSpacedInspectionMarkers(
    camera: CameraPositionState,
    size: IntSize,
    candidates: List<RouteMarkerCluster>,
    loaded: Boolean,
): List<RouteMarkerCluster> {
    val spacing = with(LocalDensity.current) { 48.dp.toPx() }
    val visible by remember(camera, size, candidates, spacing, loaded) {
        derivedStateOf {
            // Reading position invalidates the projection as zoom, pan or bearing changes.
            if (!loaded || !camera.position.zoom.isFinite()) return@derivedStateOf emptyList()
            val projection = camera.projection ?: return@derivedStateOf emptyList()
            spacedInspectionMarkers(candidates, spacing, size.width, size.height) {
                val pixel = projection.toScreenLocation(LatLng(it.latitude, it.longitude))
                pixel.x to pixel.y
            }
        }
    }
    return visible
}
