package `in`.shvms.trackme.domain.stats

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.isConfirmedAutoPause
import `in`.shvms.trackme.data.local.entity.isManualPauseBoundary
import `in`.shvms.trackme.data.local.entity.isUnknownPauseOrigin
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * TASK-419 / RIDE_EXPERIENCE_IMPLEMENTATION §1 — strict 3-way pause classification.
 * Only [AUTO] qualifies for hiding under the "Show auto-pauses" toggle.
 */
enum class RidePauseKind {
    NONE,
    AUTO,
    MANUAL,
    UNKNOWN,
}

/** Storage-agnostic sample used by the Ride Details chart read-model and unit tests. */
data class RideChartSample(
    val rawIndex: Int,
    val timestampMillis: Long,
    val speedMps: Double,
    val altitudeMeters: Double,
    val cumulativeDistanceMeters: Double? = null,
    val pauseKind: RidePauseKind = RidePauseKind.NONE,
) {
    val isPaused: Boolean get() = pauseKind != RidePauseKind.NONE
}

/**
 * One contiguous pause interval (even a 25-minute stop collapses into exactly one strip).
 *
 * The strip spans from the last fix before the pause to the first fix after it, so the lines end
 * and resume at its edges. Every strip has the same width whatever the pause's length or sample
 * count (pause strip spec, 29 Dec); with auto-pauses hidden an auto strip has no width at all.
 */
data class RideChartPauseInterval(
    val kind: RidePauseKind,
    val startRawIndex: Int,
    val endRawIndex: Int,
    val startTimestampMillis: Long,
    val endTimestampMillis: Long,
    val startVisualX: Float,
    val endVisualX: Float,
) {
    val elapsedDurationMillis: Long
        get() = (endTimestampMillis - startTimestampMillis).coerceAtLeast(0L)
}

/** One GPS signal gap (> 25 s between samples outside an explicit pause). */
data class RideChartGapInterval(
    val startRawIndex: Int,
    val endRawIndex: Int,
    val startTimestampMillis: Long,
    val endTimestampMillis: Long,
    val startVisualX: Float,
    val endVisualX: Float,
)

/** A single plot-width-bounded rendered bucket for the speed/pace & altitude series. */
data class RideChartBucket(
    val representativeRawIndex: Int,
    val startVisualX: Float,
    val endVisualX: Float,
    val visualX: Float,
    val speedMps: Float,
    val minAltitude: Float,
    val maxAltitude: Float,
    val altitude: Float,
    val pauseKind: RidePauseKind,
    /** True for the first moving bucket after a visible pause strip or a GPS gap: lift the pen. */
    val startsNewSegment: Boolean = false,
)

/** Immutable viewport window shared between compact and full-screen Ride Details charts. */
data class RideChartViewport(
    val startFraction: Float = 0f,
    val endFraction: Float = 1f,
) {
    val span: Float get() = (endFraction - startFraction).coerceAtLeast(MIN_SPAN)
    val isZoomed: Boolean get() = startFraction > 0.001f || endFraction < 0.999f

    fun zoomIn(anchorFraction: Float = (startFraction + endFraction) / 2f): RideChartViewport {
        val anchor = anchorFraction.coerceIn(startFraction, endFraction)
        val newSpan = max(MIN_SPAN, span * 0.5f)
        return centeredAt(anchor, newSpan)
    }

    fun zoomOut(anchorFraction: Float = (startFraction + endFraction) / 2f): RideChartViewport {
        val anchor = anchorFraction.coerceIn(startFraction, endFraction)
        val newSpan = min(1f, span * 2f)
        return centeredAt(anchor, newSpan)
    }

    fun panBy(deltaFraction: Float): RideChartViewport {
        val currentSpan = span.coerceIn(MIN_SPAN, 1f)
        val newStart = (startFraction + deltaFraction).coerceIn(0f, 1f - currentSpan)
        return RideChartViewport(newStart, newStart + currentSpan)
    }

    fun focusInterval(start: Float, end: Float): RideChartViewport {
        val lo = min(start, end).coerceIn(0f, 1f)
        val hi = max(start, end).coerceIn(0f, 1f)
        if (hi - lo < MIN_SPAN) {
            return centeredAt((lo + hi) / 2f, MIN_SPAN)
        }
        return RideChartViewport(lo, hi)
    }

    private fun centeredAt(anchor: Float, newSpan: Float): RideChartViewport {
        if (newSpan >= 0.999f) return FULL
        val rel = ((anchor - startFraction) / span).coerceIn(0f, 1f)
        val rawStart = anchor - rel * newSpan
        val clampedStart = rawStart.coerceIn(0f, 1f - newSpan)
        return RideChartViewport(clampedStart, clampedStart + newSpan)
    }

    companion object {
        const val MIN_SPAN = 0.02f
        val FULL = RideChartViewport(0f, 1f)
    }
}

/**
 * Time-indexed read model built once off the UI thread per changed point list.
 *
 * Keeps moving-time axis coordinates, canonical elapsed time, raw sample indices, and strict
 * 3-way pause intervals aligned across compact and full-screen views without allocating per frame.
 */
class RideChartReadModel private constructor(
    val samples: List<RideChartSample>,
    val visualX: FloatArray,
    val movingMillis: LongArray,
    val elapsedMillis: LongArray,
    val maxVisualX: Float,
    val pauseIntervals: List<RideChartPauseInterval>,
    val gapIntervals: List<RideChartGapInterval>,
    val totalMovingMillis: Long,
    val totalElapsedMillis: Long,
    /** Width on the visual axis of each visible strip (pause or GPS gap); 0 when there are none. */
    val stripWidth: Float = 0f,
    /** True when this axis gives auto-pauses no width ("Show auto-pauses" off). */
    val autoPausesHidden: Boolean = false,
    private val breakBefore: BooleanArray = BooleanArray(0),
    private val rideStartMillis: Long? = null,
) {
    val isPlottable: Boolean get() = samples.size >= 2 && maxVisualX > 0f

    private val hiddenAutoPauseTwin: RideChartReadModel by lazy {
        build(samples, rideStartMillis = rideStartMillis, hideAutoPauses = true)
    }

    /**
     * The axis to draw for the "Show auto-pauses" toggle. Off, auto strips take no width and the
     * lines close up (spec item 3). Call it on the model [fromEntities] built; the hidden twin is
     * built once, on first use (warm it off the UI thread for long rides).
     */
    fun forAutoPauses(show: Boolean): RideChartReadModel =
        if (show || autoPausesHidden || autoPauseIntervals.isEmpty()) this else hiddenAutoPauseTwin

    /**
     * False when no sample carries an altitude: every one is exactly 0.0 m, which is how a missing
     * or non-finite altitude is stored. The chart then hides the altitude series and its legend
     * chip instead of drawing a flat zero line (SCOPE_1.9.6 §4 "Ride Details polish" 3).
     */
    val hasAltitudeData: Boolean by lazy { ElevationGainStat.hasAltitudeData(samples.asSequence().map { it.altitudeMeters }) }

    /** Auto-pause strips only — the sole category hidden by "Show auto-pauses" off. */
    val autoPauseIntervals: List<RideChartPauseInterval> =
        pauseIntervals.filter { it.kind == RidePauseKind.AUTO }

    /** Manual stops and legacy unknown pauses stay visible even when auto-pauses are hidden. */
    val nonAutoPauseIntervals: List<RideChartPauseInterval> =
        pauseIntervals.filter { it.kind != RidePauseKind.AUTO }

    fun visiblePauseIntervals(showAutoPauses: Boolean): List<RideChartPauseInterval> =
        if (showAutoPauses) pauseIntervals else nonAutoPauseIntervals

    /** Visual-X domain corresponding to [viewport]. */
    fun domainFor(viewport: RideChartViewport): Pair<Float, Float> {
        val lo = (viewport.startFraction.coerceIn(0f, 1f)) * maxVisualX
        val hi = (viewport.endFraction.coerceIn(0f, 1f)) * maxVisualX
        return if (hi > lo) lo to hi else 0f to maxVisualX
    }

    /** Normalized [0..1] visual position for a raw sample index. */
    fun fractionForRawIndex(rawIndex: Int): Float {
        val pos = findPositionForRawIndex(rawIndex)
        return if (pos < 0 || maxVisualX <= 0f) 0f else (visualX[pos] / maxVisualX).coerceIn(0f, 1f)
    }

    fun movingMillisForRawIndex(rawIndex: Int): Long {
        val pos = findPositionForRawIndex(rawIndex)
        return if (pos < 0) 0L else movingMillis[pos]
    }

    fun elapsedMillisForRawIndex(rawIndex: Int): Long {
        val pos = findPositionForRawIndex(rawIndex)
        return if (pos < 0) 0L else elapsedMillis[pos]
    }

    /** O(log n) lookup from a visual X coordinate back to the exact original [RideChartSample.rawIndex]. */
    fun nearestRawIndexForVisualX(targetVisualX: Float): Int {
        if (samples.isEmpty()) return 0
        if (samples.size == 1) return samples[0].rawIndex
        val clamped = targetVisualX.coerceIn(0f, maxVisualX)
        var lo = 0
        var hi = visualX.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (visualX[mid] < clamped) lo = mid + 1 else hi = mid
        }
        val best = if (lo > 0 && abs(visualX[lo - 1] - clamped) <= abs(visualX[lo] - clamped)) lo - 1 else lo
        return samples[best].rawIndex
    }

    /** Maps a raw epoch timestamp into the compressed moving-time visual X axis. */
    fun visualXForTimestamp(timestampMillis: Long): Float {
        if (samples.isEmpty()) return 0f
        if (timestampMillis <= samples.first().timestampMillis) return visualX.first()
        if (timestampMillis >= samples.last().timestampMillis) return visualX.last()
        var lo = 0
        var hi = samples.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (samples[mid].timestampMillis < timestampMillis) lo = mid + 1 else hi = mid
        }
        if (lo == 0) return visualX[0]
        val prevSample = samples[lo - 1]
        val currSample = samples[lo]
        val span = (currSample.timestampMillis - prevSample.timestampMillis).coerceAtLeast(1L)
        val frac = (timestampMillis - prevSample.timestampMillis).toFloat() / span.toFloat()
        return visualX[lo - 1] + frac * (visualX[lo] - visualX[lo - 1])
    }

    /** Returns the pause interval enclosing [rawIndex], if any. */
    fun pauseIntervalContaining(rawIndex: Int): RideChartPauseInterval? =
        pauseIntervals.firstOrNull { rawIndex in it.startRawIndex..it.endRawIndex }

    /**
     * Downsamples the visible slice of [samples] to at most [maxBuckets] buckets (bounded by plot
     * width). Speed uses distance over moving time when canonical cumulative distance advances;
     * altitude preserves min/max range inside each bucket so climbs are never erased.
     */
    fun buildBuckets(
        viewport: RideChartViewport,
        plotWidthPx: Int,
        includeRawIndex: Int? = null,
    ): List<RideChartBucket> {
        if (!isPlottable) return emptyList()
        val maxBuckets = plotWidthPx.coerceIn(MIN_PLOT_BUCKETS, MAX_PLOT_BUCKETS)
        val (domainLo, domainHi) = domainFor(viewport)
        val domainSpan = (domainHi - domainLo).coerceAtLeast(1f)

        val startPos = lowerBoundVisualX(domainLo)
        val endPos = upperBoundVisualX(domainHi).coerceAtLeast(startPos)
        val visibleCount = endPos - startPos + 1
        if (visibleCount <= 0) return emptyList()

        val includePos = includeRawIndex?.let { findPositionForRawIndex(it) }?.takeIf { it in startPos..endPos }

        // If the visible slice already fits within the plot width budget, emit samples directly.
        if (visibleCount <= maxBuckets) {
            return ArrayList<RideChartBucket>(visibleCount).apply {
                for (i in startPos..endPos) {
                    val s = samples[i]
                    add(
                        RideChartBucket(
                            representativeRawIndex = s.rawIndex,
                            startVisualX = visualX[i],
                            endVisualX = visualX[i],
                            visualX = visualX[i],
                            speedMps = s.speedMps.toFloat(),
                            minAltitude = s.altitudeMeters.toFloat(),
                            maxAltitude = s.altitudeMeters.toFloat(),
                            altitude = s.altitudeMeters.toFloat(),
                            pauseKind = s.pauseKind,
                            startsNewSegment = breaksBefore(i),
                        )
                    )
                }
            }
        }

        val bucketCount = maxBuckets
        val result = ArrayList<RideChartBucket>(bucketCount + 1)
        var bucketIdx = -1
        var bStartPos = startPos
        var bMinAlt = Double.POSITIVE_INFINITY
        var bMaxAlt = Double.NEGATIVE_INFINITY
        var bWeightedSpeedSum = 0.0
        var bMovingWeightMs = 0.0
        var bDistMovingMs = 0.0
        var bRawSpeedSum = 0.0
        var bCount = 0
        var bAltSum = 0.0
        var bFirstDist: Double? = null
        var bLastDist: Double? = null
        var bPauseKind = RidePauseKind.NONE
        var bStartsNewSegment = false
        var bRepRawIndex = samples[startPos].rawIndex

        fun flush(endInclusive: Int) {
            if (bCount <= 0) return
            val bStartX = visualX[bStartPos]
            val bEndX = visualX[endInclusive]
            val distDelta = if (bFirstDist != null && bLastDist != null && bLastDist!! > bFirstDist!!) {
                bLastDist!! - bFirstDist!!
            } else {
                null
            }
            val movingDeltaSec = (if (distDelta != null) bDistMovingMs else bMovingWeightMs) / 1_000.0
            val speed = when {
                distDelta != null && movingDeltaSec > 0.05 -> (distDelta / movingDeltaSec).coerceIn(0.0, MAX_PLAUSIBLE_SPEED_MPS)
                bMovingWeightMs > 0.0 -> (bWeightedSpeedSum / bMovingWeightMs).coerceIn(0.0, MAX_PLAUSIBLE_SPEED_MPS)
                else -> (bRawSpeedSum / bCount).coerceIn(0.0, MAX_PLAUSIBLE_SPEED_MPS)
            }
            result.add(
                RideChartBucket(
                    representativeRawIndex = bRepRawIndex,
                    startVisualX = bStartX,
                    endVisualX = bEndX,
                    visualX = (bStartX + bEndX) * 0.5f,
                    speedMps = speed.toFloat(),
                    minAltitude = bMinAlt.toFloat(),
                    maxAltitude = bMaxAlt.toFloat(),
                    altitude = (bAltSum / bCount).toFloat(),
                    pauseKind = bPauseKind,
                    startsNewSegment = bStartsNewSegment,
                )
            )
        }

        for (i in startPos..endPos) {
            val s = samples[i]
            val rawBucket = (((visualX[i] - domainLo) / domainSpan) * (bucketCount - 1)).roundToInt()
                .coerceIn(0, bucketCount - 1)
            val forceNewBucket = bucketIdx != -1 &&
                (rawBucket != bucketIdx || s.pauseKind != bPauseKind || breaksBefore(i))
            if (forceNewBucket) {
                flush(i - 1)
                bCount = 0
                bStartPos = i
                bMinAlt = Double.POSITIVE_INFINITY
                bMaxAlt = Double.NEGATIVE_INFINITY
                bWeightedSpeedSum = 0.0
                bMovingWeightMs = 0.0
                bDistMovingMs = 0.0
                bRawSpeedSum = 0.0
                bAltSum = 0.0
                bFirstDist = null
                bLastDist = null
            }
            if (bCount == 0) {
                bStartPos = i
                bPauseKind = s.pauseKind
                bStartsNewSegment = breaksBefore(i)
                bRepRawIndex = s.rawIndex
            }
            bucketIdx = rawBucket
            bCount++
            if (s.altitudeMeters < bMinAlt) bMinAlt = s.altitudeMeters
            if (s.altitudeMeters > bMaxAlt) bMaxAlt = s.altitudeMeters
            bAltSum += s.altitudeMeters
            bRawSpeedSum += s.speedMps
            if (i == includePos) {
                bRepRawIndex = s.rawIndex
            }
            if (i > startPos) {
                val dt = (s.timestampMillis - samples[i - 1].timestampMillis).coerceIn(0L, MAX_SAMPLE_DT_MS)
                if (!s.isPaused && !samples[i - 1].isPaused && dt > 0L) {
                    bWeightedSpeedSum += s.speedMps * dt
                    bMovingWeightMs += dt
                    if (bFirstDist != null) {
                        bDistMovingMs += dt
                    }
                }
            }
            s.cumulativeDistanceMeters?.takeIf { it.isFinite() }?.let { d ->
                if (bFirstDist == null) bFirstDist = d
                bLastDist = d
            }
        }
        flush(endPos)
        return result
    }

    private fun breaksBefore(position: Int): Boolean = breakBefore.getOrElse(position) { false }

    private fun findPositionForRawIndex(rawIndex: Int): Int {
        // Fast path: rawIndex typically equals position in finalized lists.
        if (rawIndex in samples.indices && samples[rawIndex].rawIndex == rawIndex) return rawIndex
        var lo = 0
        var hi = samples.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = samples[mid].rawIndex
            when {
                v < rawIndex -> lo = mid + 1
                v > rawIndex -> hi = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    private fun lowerBoundVisualX(target: Float): Int {
        var lo = 0
        var hi = visualX.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (visualX[mid] < target) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun upperBoundVisualX(target: Float): Int {
        var lo = 0
        var hi = visualX.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (visualX[mid] > target) hi = mid - 1 else lo = mid
        }
        return lo
    }

    companion object {
        const val GAP_THRESHOLD_MS = 25_000L

        /** Each pause or GPS gap strip is this share of the ride's moving time (spec item 1). */
        const val STRIP_SHARE_OF_MOVING_TIME = 0.012

        /** All strips together take at most this share of the chart; past it they shrink equally. */
        const val MAX_TOTAL_STRIP_SHARE = 0.15

        /** Strip width when the ride has no moving time, so the chart stays plottable. */
        const val NO_MOVING_TIME_STRIP_WIDTH_MS = 1_000.0
        const val MIN_PLOT_BUCKETS = 64
        const val MAX_PLOT_BUCKETS = 480
        private const val MAX_SAMPLE_DT_MS = 25_000L
        private const val MAX_PLAUSIBLE_SPEED_MPS = 120.0

        fun fromEntities(
            points: List<GPSPointEntity>,
            rideStartMillis: Long? = null,
        ): RideChartReadModel {
            if (points.isEmpty()) return empty()
            val samples = points.mapIndexed { index, point ->
                val kind = when {
                    point.isConfirmedAutoPause -> RidePauseKind.AUTO
                    point.isManualPauseBoundary && point.isPaused -> RidePauseKind.MANUAL
                    point.isUnknownPauseOrigin -> RidePauseKind.UNKNOWN
                    point.pauseOrigin == PauseOrigin.MANUAL -> RidePauseKind.MANUAL
                    else -> RidePauseKind.NONE
                }
                RideChartSample(
                    rawIndex = index,
                    timestampMillis = point.timestamp,
                    speedMps = point.speed.toDouble().takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0,
                    altitudeMeters = point.altitude.takeIf { it.isFinite() } ?: 0.0,
                    cumulativeDistanceMeters = point.cumulativeDistanceMeters?.takeIf { it.isFinite() },
                    pauseKind = kind,
                )
            }
            return build(samples, rideStartMillis = rideStartMillis)
        }

        /** Width of each strip: 1.2% of moving time, shrunk equally so all of them stay within 15%. */
        internal fun stripWidthFor(movingMillis: Long, stripCount: Int): Double = when {
            stripCount <= 0 -> 0.0
            movingMillis <= 0L -> NO_MOVING_TIME_STRIP_WIDTH_MS
            else -> min(
                STRIP_SHARE_OF_MOVING_TIME * movingMillis,
                MAX_TOTAL_STRIP_SHARE / (1.0 - MAX_TOTAL_STRIP_SHARE) * movingMillis / stripCount,
            )
        }

        fun empty(): RideChartReadModel = RideChartReadModel(
            samples = emptyList(),
            visualX = FloatArray(0),
            movingMillis = LongArray(0),
            elapsedMillis = LongArray(0),
            maxVisualX = 0f,
            pauseIntervals = emptyList(),
            gapIntervals = emptyList(),
            totalMovingMillis = 0L,
            totalElapsedMillis = 0L,
        )

        fun build(
            rawSamples: List<RideChartSample>,
            rideStartMillis: Long? = null,
            hideAutoPauses: Boolean = false,
        ): RideChartReadModel {
            if (rawSamples.isEmpty()) return empty()
            val n = rawSamples.size
            val originTs = rideStartMillis ?: rawSamples.first().timestampMillis
            val visualX = FloatArray(n)
            val movingMillis = LongArray(n)
            val elapsedMillis = LongArray(n)

            // Contiguous runs of one pause kind: each is exactly one strip.
            val runOfSample = IntArray(n) { -1 }
            val runStarts = ArrayList<Int>()
            val runEnds = ArrayList<Int>()
            for (i in 0 until n) {
                val kind = rawSamples[i].pauseKind
                if (kind == RidePauseKind.NONE) continue
                if (i == 0 || rawSamples[i - 1].pauseKind != kind) {
                    runStarts += i
                    runEnds += i
                } else {
                    runEnds[runEnds.lastIndex] = i
                }
                runOfSample[i] = runStarts.lastIndex
            }
            val runCount = runStarts.size

            // Pass 1: moving time, GPS gaps, and which strip owns each step between two fixes.
            // A step into a paused fix belongs to that fix's run; a step out of a pause to its run.
            val pairOwner = IntArray(n) { -1 }
            val isGapStep = BooleanArray(n)
            val runSteps = IntArray(runCount)
            elapsedMillis[0] = (rawSamples[0].timestampMillis - originTs).coerceAtLeast(0L)
            var curMovingMs = 0L
            var gapCount = 0
            for (i in 1 until n) {
                val prev = rawSamples[i - 1]
                val curr = rawSamples[i]
                val dt = (curr.timestampMillis - prev.timestampMillis).coerceAtLeast(0L)
                elapsedMillis[i] = (curr.timestampMillis - originTs).coerceAtLeast(0L)
                val owner = if (runOfSample[i] >= 0) runOfSample[i] else runOfSample[i - 1]
                if (owner >= 0) {
                    pairOwner[i] = owner
                    runSteps[owner]++
                } else if (dt > GAP_THRESHOLD_MS) {
                    isGapStep[i] = true
                    gapCount++
                } else {
                    curMovingMs += dt
                }
                movingMillis[i] = curMovingMs
            }

            val runVisible = BooleanArray(runCount) { r ->
                runSteps[r] > 0 && !(hideAutoPauses && rawSamples[runStarts[r]].pauseKind == RidePauseKind.AUTO)
            }
            val stripCount = runVisible.count { it } + gapCount
            val stripWidth = stripWidthFor(curMovingMs, stripCount)

            // Pass 2: the axis. Moving steps keep their real length; a strip's steps share its
            // fixed width evenly, so scrubbing and timestamp lookups stay monotonic inside it.
            val gaps = mutableListOf<RideChartGapInterval>()
            val breakBefore = BooleanArray(n)
            var x = 0.0
            for (i in 1 until n) {
                val owner = pairOwner[i]
                val xStart = x
                when {
                    owner >= 0 -> {
                        if (runVisible[owner]) {
                            x += stripWidth / runSteps[owner]
                            // Leaving a visible strip: the lines resume at its far edge.
                            if (runOfSample[i] < 0) breakBefore[i] = true
                        }
                    }
                    isGapStep[i] -> {
                        x += stripWidth
                        breakBefore[i] = true
                        gaps += RideChartGapInterval(
                            startRawIndex = rawSamples[i - 1].rawIndex,
                            endRawIndex = rawSamples[i].rawIndex,
                            startTimestampMillis = rawSamples[i - 1].timestampMillis,
                            endTimestampMillis = rawSamples[i].timestampMillis,
                            startVisualX = xStart.toFloat(),
                            endVisualX = x.toFloat(),
                        )
                    }
                    else -> x += (rawSamples[i].timestampMillis - rawSamples[i - 1].timestampMillis).coerceAtLeast(0L)
                }
                visualX[i] = x.toFloat()
            }

            val pauses = ArrayList<RideChartPauseInterval>(runCount)
            for (r in 0 until runCount) {
                val a = runStarts[r]
                val b = runEnds[r]
                val startX = if (a > 0 && pairOwner[a] == r) visualX[a - 1] else visualX[a]
                val endX = if (b + 1 < n && pairOwner[b + 1] == r) visualX[b + 1] else visualX[b]
                // The end timestamp is the next fix when there is one, so a 25-min stop reports
                // its full elapsed duration rather than stopping at the final paused fix.
                val endTs = if (b + 1 < n) rawSamples[b + 1].timestampMillis else rawSamples[b].timestampMillis
                pauses += RideChartPauseInterval(
                    kind = rawSamples[a].pauseKind,
                    startRawIndex = rawSamples[a].rawIndex,
                    endRawIndex = rawSamples[b].rawIndex,
                    startTimestampMillis = rawSamples[a].timestampMillis,
                    endTimestampMillis = endTs,
                    startVisualX = startX,
                    endVisualX = max(endX, startX),
                )
            }

            return RideChartReadModel(
                samples = rawSamples,
                visualX = visualX,
                movingMillis = movingMillis,
                elapsedMillis = elapsedMillis,
                maxVisualX = x.toFloat().coerceAtLeast(1f),
                pauseIntervals = pauses,
                gapIntervals = gaps,
                totalMovingMillis = curMovingMs,
                totalElapsedMillis = elapsedMillis.lastOrNull() ?: 0L,
                stripWidth = stripWidth.toFloat(),
                autoPausesHidden = hideAutoPauses,
                breakBefore = breakBefore,
                rideStartMillis = rideStartMillis,
            )
        }
    }
}
