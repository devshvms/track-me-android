package `in`.shvms.trackme.ui.world

import org.json.JSONObject
import kotlin.math.floor

internal data class Checkpoint(val id: String, val at: Int, val gate: Int?)
internal data class WorldProgress(
    val minutes: Double,
    val done: Int,
    val last: Checkpoint,
    val next: Checkpoint?,
    val level: Int,
    val region: String,
    val cairn: Int?,
    val launchReady: Boolean,
) {
    val minutesToNext get() = next?.let { it.at - minutes }
    val minutesToCairn get() = cairn?.minus(minutes)
}

internal data class WeekRing(val trips: Int, val goal: Int) {
    init { require(goal in 1..7 && trips >= 0) }
    val fill get() = (trips.toFloat() / goal).coerceAtMost(1f)
}

internal class WorldTrail(data: JSONObject) {
    val checkpoints = data.getJSONArray("checkpoints").let { a ->
        List(a.length()) { i ->
            val c = a.getJSONObject(i)
            Checkpoint(c.getString("id"), c.getInt("minutes"), c.optInt("gateLevel").takeIf { it > 0 })
        }
    }
    private val levels = data.getJSONArray("levels")
    private val spacing = data.getJSONObject("cairns").getInt("everyMinutes")
    private val minSegment = data.getJSONObject("cairns").getInt("onlyOnSegmentsLongerThan")
    private val summit = data.getJSONObject("launchStation").getInt("unlocksAtMinutes")

    init {
        require(checkpoints.firstOrNull()?.at == 0 && checkpoints.zipWithNext().all { (a,b) -> a.at < b.at })
        require(spacing > 0 && levels.length() == 6 && levels.getJSONObject(0).getInt("minMinutes") == 0)
        repeat(levels.length()) {
            levels.getJSONObject(it).getInt("minMinutes")
            require(levels.getJSONObject(it).getString("region").isNotBlank())
        }
    }

    fun at(value: Double): WorldProgress {
        val m = value.takeIf { it.isFinite() && it > 0 } ?: 0.0
        val done = checkpoints.count { it.at <= m }
        val last = checkpoints[done - 1]
        val next = checkpoints.getOrNull(done)
        val level = (levels.length() - 1 downTo 0).first { levels.getJSONObject(it).getInt("minMinutes") <= m }
        val cairn = if (next != null && next.at - last.at > minSegment) {
            (last.at + (floor((m - last.at) / spacing).toInt() + 1) * spacing).takeIf { it < next.at }
        } else null
        return WorldProgress(m, done, last, next, level + 1, levels.getJSONObject(level).getString("region"), cairn, m >= summit)
    }

    fun crossings(from: Double, to: Double) = checkpoints.filter { it.at > from.coerceAtLeast(0.0) && it.at <= to }
}
