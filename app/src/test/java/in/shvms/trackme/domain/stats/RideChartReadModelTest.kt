package `in`.shvms.trackme.domain.stats

import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.ui.history.formatInspectionDuration
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideChartReadModelTest {

    private fun entity(
        index: Int,
        tsMs: Long,
        speedMps: Float = 3.0f,
        alt: Double = 100.0,
        isPaused: Boolean = false,
        origin: PauseOrigin? = null,
        cumDist: Double? = null,
    ) = GPSPointEntity(
        rideId = 1L,
        latitude = 12.9 + index * 0.00001,
        longitude = 77.6 + index * 0.00001,
        altitude = alt,
        accuracy = 4f,
        speed = speedMps,
        timestamp = tsMs,
        isPaused = isPaused,
        pauseOrigin = origin,
        cumulativeDistanceMeters = cumDist,
    )

    @Test
    fun `a ride with every altitude at zero has no altitude data`() {
        val base = 1_700_000_000_000L
        val flat = (0 until 6).map { entity(it, base + it * 1_000L, alt = 0.0, cumDist = it * 3.0) }
        assertFalse(RideChartReadModel.fromEntities(flat).hasAltitudeData)

        val nonFinite = (0 until 6).map { entity(it, base + it * 1_000L, alt = Double.NaN, cumDist = it * 3.0) }
        assertFalse("NaN is stored as 0.0, so it is no data", RideChartReadModel.fromEntities(nonFinite).hasAltitudeData)

        val oneReading = flat.mapIndexed { i, p -> if (i == 3) p.copy(altitude = 0.4) else p }
        assertTrue(RideChartReadModel.fromEntities(oneReading).hasAltitudeData)

        val belowSeaLevel = (0 until 6).map { entity(it, base + it * 1_000L, alt = -12.0, cumDist = it * 3.0) }
        assertTrue(RideChartReadModel.fromEntities(belowSeaLevel).hasAltitudeData)
    }

    @Test
    fun `25-minute contiguous auto pause collapses into one strip with moving vs elapsed split`() {
        val base = 1_700_000_000_000L
        val points = mutableListOf<GPSPointEntity>()
        // 5 moving samples (1s apart)
        for (i in 0 until 5) {
            points += entity(i, base + i * 1_000L, speedMps = 3.0f, isPaused = false, cumDist = i * 3.0)
        }
        // 25-minute auto-pause recorded every 60s
        val pauseStart = base + 5_000L
        for (m in 0 until 25) {
            points += entity(5 + m, pauseStart + m * 60_000L, speedMps = 0f, isPaused = true, origin = PauseOrigin.AUTO, cumDist = 12.0)
        }
        // Resume moving 1 minute after last paused sample (total stop = 25 min)
        val resumeTs = pauseStart + 25 * 60_000L
        for (i in 0 until 5) {
            points += entity(30 + i, resumeTs + i * 1_000L, speedMps = 3.0f, isPaused = false, cumDist = 12.0 + (i + 1) * 3.0)
        }

        val model = RideChartReadModel.fromEntities(points)
        assertTrue(model.isPlottable)
        assertEquals("A 25-min auto-pause must produce exactly 1 strip", 1, model.autoPauseIntervals.size)
        val strip = model.autoPauseIntervals.single()
        assertEquals(RidePauseKind.AUTO, strip.kind)
        assertEquals(25 * 60_000L, strip.elapsedDurationMillis)
        assertEquals(5, strip.startRawIndex)
        assertEquals(29, strip.endRawIndex)
        assertEquals(strip, model.pauseIntervalContaining(15))

        // Auto-pause hidden on toggle-off
        assertTrue(model.visiblePauseIntervals(showAutoPauses = true).size == 1)
        assertTrue(model.visiblePauseIntervals(showAutoPauses = false).isEmpty())

        // Elapsed time includes the 25-min stop; moving time excludes it.
        assertEquals(resumeTs + 4_000L - base, model.totalElapsedMillis)
        assertEquals(8_000L, model.totalMovingMillis)
        assertEquals(resumeTs + 4_000L - base, model.elapsedMillisForRawIndex(34))
        assertEquals(8_000L, model.movingMillisForRawIndex(34))
    }

    @Test
    fun `strict 3-way pause keeps MANUAL and legacy UNKNOWN visible when auto-pauses are hidden`() {
        val base = 1_700_000_000_000L
        val points = listOf(
            entity(0, base, speedMps = 3.0f, isPaused = false),
            entity(1, base + 1_000L, speedMps = 0f, isPaused = true, origin = PauseOrigin.AUTO),
            entity(2, base + 2_000L, speedMps = 3.0f, isPaused = false),
            entity(3, base + 3_000L, speedMps = 0f, isPaused = true, origin = PauseOrigin.MANUAL),
            entity(4, base + 4_000L, speedMps = 3.0f, isPaused = false),
            entity(5, base + 5_000L, speedMps = 0f, isPaused = true, origin = null),
            entity(6, base + 6_000L, speedMps = 3.0f, isPaused = false),
        )

        val model = RideChartReadModel.fromEntities(points)
        assertEquals(3, model.pauseIntervals.size)
        assertEquals(1, model.autoPauseIntervals.size)
        assertEquals(2, model.nonAutoPauseIntervals.size)

        val hidden = model.visiblePauseIntervals(showAutoPauses = false)
        assertEquals(listOf(RidePauseKind.MANUAL, RidePauseKind.UNKNOWN), hidden.map { it.kind })
    }

    @Test
    fun `1h and 8h 1Hz traces downsample strictly within plot width and stay fast`() {
        val base = 1_700_000_000_000L
        for (hours in listOf(1, 8)) {
            val count = hours * 3_600
            val samples = List(count) { i ->
                val alt = if (i in 1_000..1_200) 100.0 + (i - 1_000) * 0.5 else 100.0
                RideChartSample(
                    rawIndex = i,
                    timestampMillis = base + i * 1_000L,
                    speedMps = 3.0,
                    altitudeMeters = alt,
                    cumulativeDistanceMeters = i * 3.0,
                    pauseKind = RidePauseKind.NONE,
                )
            }
            val buildStart = System.nanoTime()
            val model = RideChartReadModel.build(samples)
            val buildMs = (System.nanoTime() - buildStart) / 1_000_000.0
            assertTrue("${hours}h build should stay fast (was ${buildMs}ms)", buildMs < 2_000.0)

            val bucketStart = System.nanoTime()
            val buckets = model.buildBuckets(RideChartViewport.FULL, plotWidthPx = 1080)
            val bucketMs = (System.nanoTime() - bucketStart) / 1_000_000.0
            assertTrue(
                "${hours}h buckets (${buckets.size}) must stay bounded by plot width",
                buckets.size <= RideChartReadModel.MAX_PLOT_BUCKETS + 1,
            )
            assertTrue("${hours}h bucket pass should stay well under frame budget (was ${bucketMs}ms)", bucketMs < 250.0)
            // Climb preserved inside downsampled buckets
            assertTrue("Climb peak must survive downsampling", buckets.maxOf { it.maxAltitude } >= 199f)
            // Distance / moving time speed matches canonical 3.0 m/s
            val midSpeed = buckets[buckets.size / 2].speedMps
            assertEquals(3.0f, midSpeed, 0.2f)
            // Binary search recovers midpoint raw index accurately
            val midRaw = model.nearestRawIndexForVisualX(model.maxVisualX * 0.5f)
            assertTrue("Mid raw index $midRaw should be near ${count / 2}", kotlin.math.abs(midRaw - count / 2) <= 2)
        }
    }

    @Test
    fun `viewport zoom pan focus and reset preserve bounds`() {
        val full = RideChartViewport.FULL
        assertFalse(full.isZoomed)

        val zoomed = full.zoomIn(anchorFraction = 0.5f)
        assertTrue(zoomed.isZoomed)
        assertEquals(0.25f, zoomed.startFraction, 0.001f)
        assertEquals(0.75f, zoomed.endFraction, 0.001f)

        val panned = zoomed.panBy(0.5f)
        assertEquals(0.5f, panned.startFraction, 0.001f)
        assertEquals(1.0f, panned.endFraction, 0.001f)

        val focused = full.focusInterval(0.6f, 0.2f)
        assertEquals(0.2f, focused.startFraction, 0.001f)
        assertEquals(0.6f, focused.endFraction, 0.001f)

        assertEquals(RideChartViewport.FULL, zoomed.zoomOut(0.5f))
    }

    @Test
    fun `ride inspection telemetry omits location data and normalizes surface`() {
        val mapProps = AnalyticsManager.rideDetailExpandedProperties("map")
        val chartProps = AnalyticsManager.rideDetailExpandedProperties("chart")
        val fallbackProps = AnalyticsManager.rideDetailExpandedProperties("other")
        assertEquals(mapOf("surface" to "map"), mapProps)
        assertEquals(mapOf("surface" to "chart"), chartProps)
        assertEquals(mapOf("surface" to "chart"), fallbackProps)

        val toggleOn = AnalyticsManager.autoPauseToggledProperties(true)
        val toggleOff = AnalyticsManager.autoPauseToggledProperties(false)
        assertEquals(mapOf("shown" to true), toggleOn)
        assertEquals(mapOf("shown" to false), toggleOff)
    }

    @Test
    fun `new ride inspection strings are localized across all 6 languages and duration formats cleanly`() {
        assertEquals("00:00", formatInspectionDuration(0L))
        assertEquals("25:00", formatInspectionDuration(25 * 60_000L))
        assertEquals("1:05:09", formatInspectionDuration((3600 + 309) * 1_000L))

        val en = getAppStrings("en")
        listOf("es", "fr", "de", "hi", "ja", "zh").forEach { code ->
            val loc = getAppStrings(code)
            assertNotNull(loc.showAutoPauses)
            assertTrue("$code showAutoPauses should differ from English", loc.showAutoPauses != en.showAutoPauses)
            assertTrue("$code expandChart should differ from English", loc.expandChart != en.expandChart)
            assertTrue("$code movingTimeAxis should differ from English", loc.movingTimeAxis != en.movingTimeAxis)
        }
    }
}
