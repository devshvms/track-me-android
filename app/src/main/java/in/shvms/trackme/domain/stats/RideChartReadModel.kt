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

/** One contiguous pause interval (even a 25-minute stop collapses into exactly one strip). */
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
) {
    val isPlottable: Boolean get() = samples.size >= 2 && maxVisualX > 0f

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
                )
            )
        }

        for (i in startPos..endPos) {
            val s = samples[i]
            val rawBucket = (((visualX[i] - domainLo) / domainSpan) * (bucketCount - 1)).roundToInt()
                .coerceIn(0, bucketCount - 1)
            val forceNewBucket = bucketIdx != -1 && (rawBucket != bucketIdx || s.pauseKind != bPauseKind)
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
        const val VISUAL_PAUSE_CAP_MS = 12_000L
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
        ): RideChartReadModel {
            if (rawSamples.isEmpty()) return empty()
            val n = rawSamples.size
            val originTs = rideStartMillis ?: rawSamples.first().timestampMillis
            val visualX = FloatArray(n)
            val movingMillis = LongArray(n)
            val elapsedMillis = LongArray(n)
            val gaps = mutableListOf<RideChartGapInterval>()

            elapsedMillis[0] = (rawSamples[0].timestampMillis - originTs).coerceAtLeast(0L)
            var curVisualX = 0f
            var curMovingMs = 0L
            for (i in 1 until n) {
                val prev = rawSamples[i - 1]
                val curr = rawSamples[i]
                val dt = (curr.timestampMillis - prev.timestampMillis).coerceAtLeast(0L)
                elapsedMillis[i] = (curr.timestampMillis - originTs).coerceAtLeast(0L)

                if (prev.isPaused || curr.isPaused) {
                    curVisualX += min(dt, VISUAL_PAUSE_CAP_MS).toFloat()
                } else if (dt > GAP_THRESHOLD_MS) {
                    val xStart = curVisualX
                    curVisualX += VISUAL_PAUSE_CAP_MS.toFloat()
                    gaps += RideChartGapInterval(
                        startRawIndex = prev.rawIndex,
                        endRawIndex = curr.rawIndex,
                        startTimestampMillis = prev.timestampMillis,
                        endTimestampMillis = curr.timestampMillis,
                        startVisualX = xStart,
                        endVisualX = curVisualX,
                    )
                } else {
                    curVisualX += dt.toFloat()
                    curMovingMs += dt
                }
                visualX[i] = curVisualX
                movingMillis[i] = curMovingMs
            }

            // Collapse contiguous runs of identical pause kind into exactly one interval/strip.
            val pauses = mutableListOf<RideChartPauseInterval>()
            var runStart = -1
            var runKind = RidePauseKind.NONE
            fun flushPause(endPos: Int) {
                if (runStart < 0 || runKind == RidePauseKind.NONE) return
                // Extend end timestamp to the next moving sample when available so a 25-min stop
                // reports its full elapsed duration rather than stopping at the final paused fix.
                val endSample = rawSamples[endPos]
                val endTs = if (endPos + 1 < n) rawSamples[endPos + 1].timestampMillis else endSample.timestampMillis
                val endX = if (endPos + 1 < n) visualX[endPos + 1] else visualX[endPos]
                pauses += RideChartPauseInterval(
                    kind = runKind,
                    startRawIndex = rawSamples[runStart].rawIndex,
                    endRawIndex = endSample.rawIndex,
                    startTimestampMillis = rawSamples[runStart].timestampMillis,
                    endTimestampMillis = endTs,
                    startVisualX = visualX[runStart],
                    endVisualX = max(endX, visualX[runStart]),
                )
                runStart = -1
                runKind = RidePauseKind.NONE
            }

            for (i in 0 until n) {
                val kind = rawSamples[i].pauseKind
                if (kind != runKind) {
                    flushPause(i - 1)
                    if (kind != RidePauseKind.NONE) {
                        runStart = i
                        runKind = kind
                    }
                }
            }
            flushPause(n - 1)

            return RideChartReadModel(
                samples = rawSamples,
                visualX = visualX,
                movingMillis = movingMillis,
                elapsedMillis = elapsedMillis,
                maxVisualX = curVisualX.coerceAtLeast(1f),
                pauseIntervals = pauses,
                gapIntervals = gaps,
                totalMovingMillis = curMovingMs,
                totalElapsedMillis = elapsedMillis.lastOrNull() ?: 0L,
            )
        }
    }
}
