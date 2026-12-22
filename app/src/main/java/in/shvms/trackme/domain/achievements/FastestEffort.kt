package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.processor.RideGaps
import kotlin.math.roundToLong

/** One recorded fix, reduced to what timing a distance needs. */
data class EffortSample(
    val timestampMillis: Long,
    /** The recorder's own running distance. Null on rides from before it was stored. */
    val cumulativeDistanceMeters: Double?,
    /** Paused, or a manual pause boundary. */
    val isPauseBoundary: Boolean = false,
)

/**
 * TASK-422 / R5: the fastest continuous [targetMeters] anywhere in an activity.
 *
 * This is not the fastest split. A split starts at a kilometre mark; a personal best can start
 * anywhere, so this slides a window over the recording and interpolates where it is crossed.
 * Elapsed time is a piecewise-linear function of distance, so the fastest window always has one end
 * on a recorded fix. Checking every fix as a start and as an end is therefore exact.
 *
 * A window must lie inside one stretch of trustworthy recording. A pause, a gap, a backwards step or
 * an impossible jump ends the stretch, because time or distance across it was not observed. Every
 * doubt costs the rider a record rather than inventing one.
 */
object FastestEffort {

    /** The point at which Tracking V2 itself stops claiming a path between two fixes. */
    const val MAX_SAMPLE_GAP_MILLIS = 15_000L

    /**
     * One noisy second can double a walker's apparent speed, so a single leg gets twice the
     * persona's ceiling before it counts as a jump. The whole window has to respect the ceiling.
     */
    private const val LEG_SPEED_TOLERANCE = 2.0

    fun fastestMillis(samples: List<EffortSample>, targetMeters: Double, persona: RidePersona): Long? {
        if (!(targetMeters > 0.0)) return null
        val ceilingMps = RideGaps.maxPlausibleSpeedMps(persona).toDouble()
        val shortestPlausibleMillis = targetMeters / ceilingMps * 1_000.0

        return trustworthyRuns(samples, ceilingMps * LEG_SPEED_TOLERANCE)
            .mapNotNull { fastestWithin(it, targetMeters, shortestPlausibleMillis) }
            .minOrNull()
            ?.roundToLong()
    }

    private class Fix(val millis: Long, val meters: Double)

    private fun trustworthyRuns(samples: List<EffortSample>, maxLegMps: Double): List<List<Fix>> {
        val runs = mutableListOf<List<Fix>>()
        var run = mutableListOf<Fix>()
        fun close() {
            if (run.size > 1) runs += run
            run = mutableListOf()
        }
        for (sample in samples) {
            val meters = sample.cumulativeDistanceMeters
            if (sample.isPauseBoundary || meters == null || !meters.isFinite()) {
                close()
                continue
            }
            val previous = run.lastOrNull()
            if (previous != null) {
                val legMillis = sample.timestampMillis - previous.millis
                val legMeters = meters - previous.meters
                if (legMillis == 0L && legMeters == 0.0) continue
                val broken = legMillis <= 0L || legMillis > MAX_SAMPLE_GAP_MILLIS || legMeters < 0.0 ||
                    legMeters / (legMillis / 1_000.0) > maxLegMps
                if (broken) close()
            }
            run += Fix(sample.timestampMillis, meters)
        }
        close()
        return runs
    }

    private fun fastestWithin(run: List<Fix>, target: Double, floorMillis: Double): Double? {
        if (run.last().meters - run.first().meters < target) return null
        var best: Double? = null
        fun offer(millis: Double) {
            if (millis >= floorMillis && millis < (best ?: Double.POSITIVE_INFINITY)) best = millis
        }

        // Windows that start on a fix: find the first fix at or past the finish.
        var end = 0
        for (start in run.indices) {
            val finish = run[start].meters + target
            while (end < run.size && run[end].meters < finish) end++
            if (end == run.size) break
            offer(millisAt(run, end - 1, finish) - run[start].millis)
        }
        // Windows that end on a fix: find the last fix at or before the start line, so that time
        // spent standing on the line before setting off is not charged to the effort.
        var start = 0
        for (finish in run.indices) {
            val line = run[finish].meters - target
            if (line < run.first().meters) continue
            while (start + 1 < run.size && run[start + 1].meters <= line) start++
            offer(run[finish].millis - millisAt(run, start, line))
        }
        return best
    }

    /** When [meters] was crossed, between fix [index] and the one after it. */
    private fun millisAt(run: List<Fix>, index: Int, meters: Double): Double {
        val from = run[index]
        val to = run[index + 1]
        val fraction = if (to.meters > from.meters) (meters - from.meters) / (to.meters - from.meters) else 0.0
        return from.millis + (to.millis - from.millis) * fraction
    }
}
