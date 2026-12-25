package `in`.shvms.trackme.domain.recap

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * The pacing of a recap video (SCOPE_1.9.8 §13 "Shots and timing"), ported from the prototype's
 * `buildTimeline` in `.ai/context/recap-video/prototype/index.html` so the app and the prototype
 * cut the same video from the same trips.
 */
object RecapTimeline {
    const val MAX_SECONDS = 50.0
    const val INTRO_SECONDS = 2.6
    const val OUTRO_SECONDS = 5.0
    const val OVERVIEW_SECONDS = 1.95
    const val MIN_SPEED_SCALE = 0.55

    /** Trips of this length or more get their own route draw; shorter ones are city route cards. */
    const val OWN_DRAW_MIN_KM = 15.0

    /** Seconds for the shots between the intro and the outro. */
    const val BUDGET_SECONDS = MAX_SECONDS - INTRO_SECONDS - OUTRO_SECONDS

    /**
     * One trip as the planner sees it. [rank] orders trips for the last resort in the pacing rules
     * (0 = most important); the selection step (longest and most varied, TASK-465) sets it.
     */
    data class TripInput(val km: Double, val rank: Int)

    data class TripShot(
        /** Index into the input list. */
        val tripIndex: Int,
        val flyStart: Double,
        val drawStart: Double,
        val drawEnd: Double,
        val holdEnd: Double,
    )

    data class OverviewShot(val afterTripIndex: Int, val start: Double, val end: Double)

    data class Plan(
        val trips: List<TripShot>,
        val overviews: List<OverviewShot>,
        /** Input indices that are not drawn, only counted in the totals ("+3 more trips"). */
        val countedOnly: List<Int>,
        val speedScale: Double,
        val outroStart: Double,
        val durationSeconds: Double,
    )

    private data class Beats(val fly: Double, val draw: Double, val hold: Double) {
        val total: Double get() = fly + draw + hold
        fun scaled(s: Double) = Beats(fly * s, draw * s, hold * s)
    }

    private fun beatsFor(km: Double, isFirst: Boolean): Beats =
        if (km < OWN_DRAW_MIN_KM) {
            Beats(fly = if (isFirst) 0.0 else 0.9, draw = 1.6, hold = 0.7)
        } else {
            Beats(
                fly = if (isFirst) 0.0 else 0.95,
                draw = min(3.0, max(1.8, 1.35 + 0.55 * log10(km))),
                hold = 0.6,
            )
        }

    fun plan(trips: List<TripInput>): Plan {
        require(trips.isNotEmpty()) { "A recap needs at least one trip" }
        // Rule 3 (last resort): draw only the top trips, keeping their order in time.
        var drawn = trips.indices.toList()
        while (true) {
            val attempt = planDrawn(trips, drawn)
            val fits = attempt.durationSeconds <= MAX_SECONDS + 1e-9
            if (fits || drawn.size == 1) {
                return attempt.copy(countedOnly = trips.indices.filterNot { it in drawn })
            }
            val leastImportant = drawn.maxBy { trips[it].rank }
            drawn = drawn - leastImportant
        }
    }

    private fun planDrawn(trips: List<TripInput>, drawn: List<Int>): Plan {
        val base = drawn.mapIndexed { order, index -> beatsFor(trips[index].km, isFirst = order == 0) }
        // An overview after every third trip, never after the last one.
        val overviewAfter = BooleanArray(drawn.size) { order -> (order + 1) % 3 == 0 && order < drawn.size - 1 }
        fun total(beats: List<Beats>) = beats.sumOf { it.total } + overviewAfter.count { it } * OVERVIEW_SECONDS

        // Rule 1: the overviews drop first, the latest one first.
        while (total(base) > BUDGET_SECONDS && overviewAfter.any { it }) {
            overviewAfter[overviewAfter.lastIndexOf(true)] = false
        }
        // Rule 2: then every trip speeds up, to 55% at the most.
        val over = total(base) - BUDGET_SECONDS
        val scale = if (over > 0) max(MIN_SPEED_SCALE, 1 - over / base.sumOf { it.total }) else 1.0
        val beats = base.map { it.scaled(scale) }

        val tripShots = ArrayList<TripShot>(drawn.size)
        val overviews = ArrayList<OverviewShot>()
        var t = INTRO_SECONDS
        drawn.forEachIndexed { order, index ->
            val b = beats[order]
            val drawStart = t + b.fly
            val drawEnd = drawStart + b.draw
            val holdEnd = drawEnd + b.hold
            tripShots += TripShot(index, flyStart = t, drawStart = drawStart, drawEnd = drawEnd, holdEnd = holdEnd)
            t = holdEnd
            if (overviewAfter[order]) {
                overviews += OverviewShot(afterTripIndex = index, start = t, end = t + OVERVIEW_SECONDS)
                t += OVERVIEW_SECONDS
            }
        }
        return Plan(
            trips = tripShots,
            overviews = overviews,
            countedOnly = emptyList(),
            speedScale = scale,
            outroStart = t,
            durationSeconds = t + OUTRO_SECONDS,
        )
    }
}
