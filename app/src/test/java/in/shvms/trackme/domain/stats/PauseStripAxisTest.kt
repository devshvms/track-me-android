package `in`.shvms.trackme.domain.stats

import `in`.shvms.trackme.ui.history.hitPauseStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ride Details chart: every pause is one thin strip of a fixed width (qa/1.9.8/pause-strip/SPEC.md,
 * shvm 29 Dec). A 24-minute auto-pause sampled every 2 s used to take 29% of a 56-minute chart.
 */
class PauseStripAxisTest {

    private val base = 1_700_000_000_000L

    /** Builds samples from segments: moving at 2 s fixes, or a pause of [kind] at [everyMs]. */
    private class Ride(private val base: Long) {
        val samples = mutableListOf<RideChartSample>()
        var t = base

        fun move(durationMs: Long, everyMs: Long = 2_000L, speed: Double = 5.0): Ride {
            val count = (durationMs / everyMs).toInt()
            repeat(count) { add(speed, RidePauseKind.NONE); t += everyMs }
            return this
        }

        fun pause(durationMs: Long, everyMs: Long, kind: RidePauseKind = RidePauseKind.AUTO): Ride {
            val count = (durationMs / everyMs).toInt().coerceAtLeast(1)
            repeat(count) { add(0.0, kind); t += everyMs }
            return this
        }

        fun gap(durationMs: Long): Ride { t += durationMs; return this }

        private fun add(speed: Double, kind: RidePauseKind) {
            samples += RideChartSample(
                rawIndex = samples.size,
                timestampMillis = t,
                speedMps = speed,
                altitudeMeters = 900.0 + samples.size % 7,
                pauseKind = kind,
            )
        }

        fun model(hideAutoPauses: Boolean = false) =
            RideChartReadModel.build(samples, rideStartMillis = base, hideAutoPauses = hideAutoPauses)
    }

    private fun RideChartPauseInterval.width() = endVisualX - startVisualX

    private fun assertMonotonic(model: RideChartReadModel) {
        for (i in 1 until model.visualX.size) {
            assertTrue("visual X must never go back at $i", model.visualX[i] >= model.visualX[i - 1])
        }
    }

    @Test
    fun `a 24-minute pause has the same width at one fix every 2 s and every minute`() {
        val dense = Ride(base).move(30 * 60_000L).pause(24 * 60_000L, everyMs = 2_000L).move(26 * 60_000L).model()
        val sparse = Ride(base).move(30 * 60_000L).pause(24 * 60_000L, everyMs = 60_000L).move(26 * 60_000L).model()

        val denseStrip = dense.pauseIntervals.single()
        val sparseStrip = sparse.pauseIntervals.single()
        assertEquals(denseStrip.width(), sparseStrip.width(), 1f)
        assertEquals(0.012f * dense.totalMovingMillis, denseStrip.width(), 2f)
        val share = denseStrip.width() / dense.maxVisualX
        assertTrue("a 24-minute pause is a thin strip now, was 29% (got ${share * 100}%)", share in 0.010f..0.012f)
        // Ride totals are untouched.
        assertEquals(24 * 60_000L, denseStrip.elapsedDurationMillis)
        assertEquals(dense.totalMovingMillis, sparse.totalMovingMillis)
    }

    @Test
    fun `short and long pauses get the same width, and GPS gaps match them`() {
        val model = Ride(base)
            .move(20 * 60_000L).pause(20_000L, everyMs = 2_000L)
            .move(20 * 60_000L).pause(45 * 60_000L, everyMs = 2_000L, kind = RidePauseKind.MANUAL)
            .move(20 * 60_000L).gap(10 * 60_000L)
            .move(20 * 60_000L)
            .model()
        val (short, long) = model.pauseIntervals
        assertEquals(short.width(), long.width(), 1f)
        val gap = model.gapIntervals.single()
        assertEquals(short.width(), gap.endVisualX - gap.startVisualX, 1f)
        assertEquals(model.stripWidth, short.width(), 1f)
    }

    @Test
    fun `paused fixes spread evenly inside the strip and scrubbing stays in order`() {
        val model = Ride(base).move(10 * 60_000L).pause(24 * 60_000L, everyMs = 2_000L).move(10 * 60_000L).model()
        assertMonotonic(model)
        val strip = model.pauseIntervals.single()
        val steps = (strip.startRawIndex..strip.endRawIndex + 1).map { model.visualX[it] - model.visualX[it - 1] }
        assertEquals(steps.first(), steps.last(), 0.5f)
        assertTrue(steps.all { it > 0f })
        // The strip runs from the last fix before the pause to the first fix after it.
        assertEquals(model.visualX[strip.startRawIndex - 1], strip.startVisualX, 0f)
        assertEquals(model.visualX[strip.endRawIndex + 1], strip.endVisualX, 0f)

        // Scrubbing left to right across the strip visits every paused fix in order; the map marker follows.
        var last = -1
        val visited = mutableSetOf<Int>()
        val n = 4_000
        for (k in 0..n) {
            val raw = model.nearestRawIndexForVisualX(strip.startVisualX + strip.width() * k / n)
            assertTrue(raw >= last)
            last = raw
            visited += raw
        }
        assertTrue((strip.startRawIndex..strip.endRawIndex).all { it in visited })
        // Timestamps map onto the same axis, in order (the Live Share band uses this).
        val xs = (0..100).map { model.visualXForTimestamp(strip.startTimestampMillis + strip.elapsedDurationMillis * it / 100) }
        assertTrue(xs.zipWithNext().all { (a, b) -> b >= a })
        assertTrue(xs.first() >= strip.startVisualX && xs.last() <= strip.endVisualX)
    }

    @Test
    fun `leading, trailing and back-to-back pauses each take one strip width`() {
        val model = Ride(base)
            .pause(5 * 60_000L, everyMs = 2_000L)
            .move(30 * 60_000L)
            .pause(3 * 60_000L, everyMs = 2_000L).pause(4 * 60_000L, everyMs = 2_000L, kind = RidePauseKind.MANUAL)
            .move(30 * 60_000L)
            .pause(6 * 60_000L, everyMs = 2_000L)
            .model()
        assertMonotonic(model)
        assertEquals(4, model.pauseIntervals.size)
        model.pauseIntervals.forEach { assertEquals(model.stripWidth, it.width(), 1f) }
        assertEquals(0f, model.pauseIntervals.first().startVisualX, 0f)
        assertEquals(model.maxVisualX, model.pauseIntervals.last().endVisualX, 0.5f)
        val (auto, manual) = model.pauseIntervals.subList(1, 3)
        assertEquals("back-to-back strips touch", auto.endVisualX, manual.startVisualX, 0.5f)
    }

    @Test
    fun `forty short pauses shrink equally to 15 percent of the chart`() {
        val ride = Ride(base)
        repeat(40) { ride.move(90_000L).pause(30_000L, everyMs = 2_000L) }
        ride.move(90_000L)
        val model = ride.model()
        assertEquals(40, model.pauseIntervals.size)
        val widths = model.pauseIntervals.map { it.width() }
        assertEquals(widths.min(), widths.max(), 1f)
        assertEquals(0.15f, widths.sum() / model.maxVisualX, 0.002f)
        assertTrue(widths.first() < 0.012f * model.totalMovingMillis)
    }

    @Test
    fun `no pauses or gaps leaves the axis on moving time`() {
        val ride = Ride(base).move(40 * 60_000L, everyMs = 1_000L)
        val model = ride.model()
        assertTrue(model.pauseIntervals.isEmpty() && model.gapIntervals.isEmpty())
        assertEquals(0f, model.stripWidth, 0f)
        for (i in model.visualX.indices) {
            assertEquals((ride.samples[i].timestampMillis - base).toFloat(), model.visualX[i], 0f)
        }
        assertEquals(model.totalMovingMillis.toFloat(), model.maxVisualX, 0f)
    }

    @Test
    fun `a ride with no moving time stays plottable`() {
        val model = Ride(base).pause(10 * 60_000L, everyMs = 2_000L).model()
        assertTrue(model.isPlottable)
        assertEquals(0L, model.totalMovingMillis)
        assertMonotonic(model)
        assertEquals(model.maxVisualX, model.pauseIntervals.single().width(), 0.5f)
    }

    @Test
    fun `show auto-pauses off gives auto strips no width and the lines close up`() {
        val ride = Ride(base)
            .move(20 * 60_000L).pause(24 * 60_000L, everyMs = 2_000L)
            .move(20 * 60_000L).pause(5 * 60_000L, everyMs = 2_000L, kind = RidePauseKind.MANUAL)
            .move(20 * 60_000L)
        val shown = ride.model()
        val hidden = shown.forAutoPauses(show = false)
        assertTrue(hidden.autoPausesHidden)
        assertTrue(shown.forAutoPauses(show = true) === shown)
        assertTrue("the hidden axis is built once", shown.forAutoPauses(show = false) === hidden)
        assertMonotonic(hidden)

        val auto = hidden.autoPauseIntervals.single()
        assertEquals(0f, auto.width(), 0f)
        val manual = hidden.nonAutoPauseIntervals.single()
        assertEquals(hidden.stripWidth, manual.width(), 1f)
        assertTrue("one strip fewer, so each is a little wider", hidden.stripWidth >= shown.stripWidth)
        assertEquals(shown.totalMovingMillis, hidden.totalMovingMillis)
        assertEquals(hidden.totalMovingMillis + hidden.stripWidth, hidden.maxVisualX, 2f)

        // Lines: no break where the auto-pause was, a break after the manual strip.
        val buckets = hidden.buildBuckets(RideChartViewport.FULL, plotWidthPx = 1080)
        val resumeAfterAuto = buckets.first { it.pauseKind == RidePauseKind.NONE && it.representativeRawIndex > auto.endRawIndex }
        assertFalse(resumeAfterAuto.startsNewSegment)
        val resumeAfterManual = buckets.first { it.pauseKind == RidePauseKind.NONE && it.representativeRawIndex > manual.endRawIndex }
        assertTrue(resumeAfterManual.startsNewSegment)

        val shownBuckets = shown.buildBuckets(RideChartViewport.FULL, plotWidthPx = 1080)
        assertTrue(shownBuckets.first { it.pauseKind == RidePauseKind.NONE && it.representativeRawIndex > auto.endRawIndex }.startsNewSegment)
    }

    @Test
    fun `the lines break at every strip and gap, in both bucketed and direct charts`() {
        val ride = Ride(base)
            .move(10 * 60_000L).pause(2 * 60_000L, everyMs = 2_000L)
            .move(10 * 60_000L).gap(5 * 60_000L)
            .move(10 * 60_000L)
        val model = ride.model()
        for (width in listOf(64, 1080, 4_000)) {
            val buckets = model.buildBuckets(RideChartViewport.FULL, plotWidthPx = width)
            val moving = buckets.filter { it.pauseKind == RidePauseKind.NONE }
            assertEquals("plot width $width: one break after the pause, one after the gap", 2, moving.count { it.startsNewSegment })
        }
        // Zoomed in far enough that every fix is its own point.
        val strip = model.pauseIntervals.single()
        val zoom = RideChartViewport.FULL.focusInterval(
            (strip.startVisualX - model.stripWidth) / model.maxVisualX,
            (strip.endVisualX + model.stripWidth) / model.maxVisualX,
        )
        val direct = model.buildBuckets(zoom, plotWidthPx = 1080)
        assertTrue(direct.any { it.startsNewSegment && it.pauseKind == RidePauseKind.NONE })
    }

    @Test
    fun `a thin strip keeps a tap target of at least 48 dp`() {
        val model = Ride(base).move(30 * 60_000L).pause(10 * 60_000L, everyMs = 2_000L).move(30 * 60_000L).model()
        val strip = model.pauseIntervals.single()
        val chartWidthDp = 328f
        val halfTarget = 24f / chartWidthDp * model.maxVisualX
        val center = (strip.startVisualX + strip.endVisualX) / 2f
        assertNotNull(hitPauseStrip(model.pauseIntervals, center, halfTarget))
        assertNotNull(hitPauseStrip(model.pauseIntervals, center - halfTarget * 0.95f, halfTarget))
        assertNotNull(hitPauseStrip(model.pauseIntervals, center + halfTarget * 0.95f, halfTarget))
        assertNull(hitPauseStrip(model.pauseIntervals, center + halfTarget * 1.2f, halfTarget))
        assertTrue("the strip is thinner than its target", strip.width() < halfTarget * 2f)
    }

    @Test
    fun `an 8 h ride with 40 pauses still builds and buckets within the frame budget`() {
        val ride = Ride(base)
        repeat(40) { ride.move(11 * 60_000L, everyMs = 1_000L).pause(60_000L, everyMs = 1_000L) }
        assertTrue(ride.samples.size > 28_000)
        val start = System.nanoTime()
        val model = ride.model()
        val hidden = model.forAutoPauses(show = false)
        val buildMs = (System.nanoTime() - start) / 1_000_000.0
        assertTrue("build was $buildMs ms", buildMs < 2_000.0)
        val bucketStart = System.nanoTime()
        val buckets = hidden.buildBuckets(RideChartViewport.FULL, plotWidthPx = 1080)
        val bucketMs = (System.nanoTime() - bucketStart) / 1_000_000.0
        assertTrue("bucket pass was $bucketMs ms", bucketMs < 250.0)
        assertTrue(buckets.size <= RideChartReadModel.MAX_PLOT_BUCKETS + 2 * 40 + 1)
    }
}
