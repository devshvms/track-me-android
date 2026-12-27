package `in`.shvms.trackme.ui.history

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.location.Address
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.recap.ProcessedRecapRoute
import `in`.shvms.trackme.domain.recap.RecapCountrySpan
import `in`.shvms.trackme.domain.recap.RecapFrameComposer
import `in`.shvms.trackme.domain.recap.RecapKeyframe
import `in`.shvms.trackme.domain.recap.RecapKeyframeCacheKey
import `in`.shvms.trackme.domain.recap.RecapKeyframes
import `in`.shvms.trackme.domain.recap.RecapPeriod
import `in`.shvms.trackme.domain.recap.RecapPlaceResolver
import `in`.shvms.trackme.domain.recap.RecapRouteProcessor
import `in`.shvms.trackme.domain.recap.RecapSelectionResult
import `in`.shvms.trackme.domain.recap.RecapTimeline
import `in`.shvms.trackme.domain.recap.RecapWindow
import `in`.shvms.trackme.domain.recap.RecapWindowSelector
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecapVideoPipelineTest {
    private lateinit var context: Application
    private lateinit var db: AppDatabase

    // Fixed time in December 2026 so November 2026 is always the latest ready MONTH window.
    private val zone = ZoneId.systemDefault()
    private val nowMillis = LocalDate.of(2026, 12, 15).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val nov10Start = LocalDate.of(2026, 11, 10).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
    private val nov12Start = LocalDate.of(2026, 11, 12).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
    private val nov14Start = LocalDate.of(2026, 11, 14).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun insertTrip(
        startMillis: Long,
        distanceMeters: Double,
        persona: RidePersona,
        pointsBuilder: (rideId: Long) -> List<GPSPointEntity>,
    ): Long {
        val rideId = db.rideDao().insertRide(
            RideEntity(
                startTime = startMillis,
                endTime = startMillis + 1_800_000L,
                persona = persona.name,
                postRideCalculation = PostRideCalculation(
                    maxSpeed = 6f,
                    distance = distanceMeters,
                    avgSpeed = 4f,
                    pauseDuration = 0L,
                ),
            )
        )
        db.rideDao().insertGPSPoints(pointsBuilder(rideId))
        return rideId
    }

    private fun longTrackPoints(rideId: Long, startLat: Double, startLng: Double, startMillis: Long): List<GPSPointEntity> =
        (0..60).map { i ->
            GPSPointEntity(
                rideId = rideId,
                latitude = startLat + i * 0.0008, // ~5.3 km northbound
                longitude = startLng,
                altitude = 0.0,
                timestamp = startMillis + i * 10_000L,
                speed = 5f,
                accuracy = 4f,
                isPaused = false,
            )
        }

    private fun shortTrackPoints(rideId: Long, startLat: Double, startLng: Double, startMillis: Long): List<GPSPointEntity> =
        (0..4).map { i ->
            GPSPointEntity(
                rideId = rideId,
                latitude = startLat + i * 0.0009, // ~400 m total
                longitude = startLng,
                altitude = 0.0,
                timestamp = startMillis + i * 15_000L,
                speed = 2f,
                accuracy = 4f,
                isPaused = false,
            )
        }

    @Test
    fun `mixed recap skips geocoder and map targeting for 400 m hidden trip and uses date-only card`() = runBlocking {
        val hiddenId = insertTrip(nov10Start, 400.0, RidePersona.WALK) { id ->
            shortTrackPoints(id, 12.9716, 77.5946, nov10Start)
        }
        val visibleId = insertTrip(nov12Start, 5_200.0, RidePersona.CYCLING) { id ->
            longTrackPoints(id, 28.6000, 77.2000, nov12Start)
        }

        val geocodeQueries = mutableListOf<Pair<Double, Double>>()
        val prefs = context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE)
        val resolver = RecapPlaceResolver(prefs) { lat, lng, locale ->
            geocodeQueries += lat to lng
            Address(locale).apply {
                locality = "New Delhi"
                countryCode = "IN"
                countryName = "India"
            }
        }

        val prepared = RecapVideoPipeline.loadPeriod(
            rideDao = db.rideDao(),
            placeResolver = resolver,
            period = RecapPeriod.MONTH,
            nowMillis = nowMillis,
            strings = AppStrings(),
            languageCode = "en",
        )!!

        assertTrue(prepared.selection.isEligible)
        assertEquals(listOf(hiddenId, visibleId), prepared.items.map { it.rideId })

        // Geocoder must only be called for the 5.2 km trimmed trip, never for the 400 m trip.
        assertTrue(geocodeQueries.isNotEmpty())
        assertTrue("Expected Delhi queries only, got $geocodeQueries", geocodeQueries.all { it.first > 28.0 })
        assertTrue(
            "Hidden Bengaluru endpoint leaked to geocoder: $geocodeQueries",
            geocodeQueries.none { abs(it.first - 12.97) < 0.5 && abs(it.second - 77.59) < 0.5 },
        )

        val hiddenItem = prepared.items.first { it.rideId == hiddenId }
        assertTrue(hiddenItem.route.coordinates.isEmpty())
        assertNull(hiddenItem.route.normalizedCardShape)
        assertNull(hiddenItem.route.anchorLat)
        assertNull(hiddenItem.route.anchorLng)
        assertNull(hiddenItem.route.destinationLat)
        assertNull(hiddenItem.route.destinationLng)
        assertEquals(hiddenItem.dateLabel, hiddenItem.destinationLabel)
        assertNull(hiddenItem.countryCode)

        // Map targeting for the hidden trip must be empty; combined targeting must never include hidden coordinates.
        assertTrue(RecapVideoPipeline.mapTargetLatLngs(prepared.items, listOf(0)).isEmpty())
        val combinedTargets = RecapVideoPipeline.mapTargetLatLngs(prepared.items, listOf(0, 1))
        assertTrue(combinedTargets.isNotEmpty())
        assertTrue(combinedTargets.all { it.latitude > 28.0 })

        // Rendering the mixed recap draws the hidden trip as a date-only card cleanly across all frames.
        val (plan, trips) = RecapVideoPipeline.buildPlanAndTrips(
            prepared,
            prepared.items.map { it.rideId }.toSet(),
            AppStrings(),
            imperial = false,
        )!!
        assertTrue(trips[0].isRouteCard)
        assertNull(trips[0].cardShape)
        assertEquals(hiddenItem.dateLabel, trips[0].destination)

        val keyframes = RecapVideoPipeline.buildFallbackKeyframes(prepared.items, plan)
        val text = RecapVideoPipeline.buildRecapText(prepared, prepared.items, plan, AppStrings(), false, "en")
        val composer = RecapFrameComposer(plan, trips, keyframes, text)
        val canvas = Canvas(Bitmap.createBitmap(108, 192, Bitmap.Config.ARGB_8888))
        val frames = ceil(plan.durationSeconds * 30).toInt()
        for (f in 0 until frames step 5) {
            composer.draw(canvas, f / 30.0)
        }
    }

    @Test
    fun `all-date fallback reports zero cities and countries and omits unknown totals across 7 languages`() = runBlocking {
        insertTrip(nov10Start, 2_200.0, RidePersona.WALK) { id -> longTrackPoints(id, 28.6000, 77.2000, nov10Start) }
        insertTrip(nov12Start, 3_400.0, RidePersona.RUN) { id -> longTrackPoints(id, 28.6100, 77.2100, nov12Start) }
        insertTrip(nov14Start, 4_100.0, RidePersona.CYCLING) { id -> longTrackPoints(id, 28.6200, 77.2200, nov14Start) }

        val prefs = context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE)
        val failingResolver = RecapPlaceResolver(prefs) { _, _, _ -> null }

        val prepared = RecapVideoPipeline.loadPeriod(
            rideDao = db.rideDao(),
            placeResolver = failingResolver,
            period = RecapPeriod.MONTH,
            nowMillis = nowMillis,
            strings = AppStrings(),
            languageCode = "en",
        )!!

        assertEquals(3, prepared.items.size)
        assertEquals(0, prepared.totalCities)
        assertEquals(0, prepared.totalCountries)
        assertTrue(prepared.items.all { it.destinationLabel == it.dateLabel && it.countryCode == null })

        val (plan, _) = RecapVideoPipeline.buildPlanAndTrips(
            prepared,
            prepared.items.map { it.rideId }.toSet(),
            AppStrings(),
            imperial = false,
        )!!

        SUPPORTED_LANGUAGE_CODES.forEach { lang ->
            val strings = getAppStrings(lang)
            val locale = RecapPlaceResolver.localeForAppLanguage(lang)
            val text = RecapVideoPipeline.buildRecapText(prepared, prepared.items, plan, strings, false, lang)
            val statsLine = text.outroLines.first()
            assertEquals(String.format(locale, strings.recapOutroTripsCount, 3), statsLine)
            assertFalse("Unknown city/country 0 leaked for $lang: $statsLine", statsLine.contains("0"))
        }

        // Verify partial totals omit only the unknown dimension.
        val en = AppStrings()
        assertEquals("3 trips", RecapVideoPipeline.formatOutroStats(en, Locale.US, 3, 0, 0))
        assertEquals("3 trips · 2 cities", RecapVideoPipeline.formatOutroStats(en, Locale.US, 3, 2, 0))
        assertEquals("3 trips · 1 countries", RecapVideoPipeline.formatOutroStats(en, Locale.US, 3, 0, 1))
        assertEquals("3 trips · 2 cities · 1 countries", RecapVideoPipeline.formatOutroStats(en, Locale.US, 3, 2, 1))
    }

    @Test
    fun `resolveExportKeyframes rejects stale period or ride-list frames and falls back to active trips only`() = runBlocking {
        val window = RecapWindowSelector.latestReady(RecapPeriod.MONTH, nowMillis)!!
        val items = listOf(101L, 102L, 103L).mapIndexed { i, id -> dummyItem(id, idx = i) }
        val activeTwo = items.drop(1) // User removed first of three trips (101L).
        val planThree = RecapTimeline.plan(items.mapIndexed { i, it -> RecapTimeline.TripInput(it.distanceKm, i) })
        val planTwo = RecapTimeline.plan(activeTwo.mapIndexed { i, it -> RecapTimeline.TripInput(it.distanceKm, i) })

        val staleThreeKeyframes = RecapVideoPipeline.buildFallbackKeyframes(
            items = items,
            plan = planThree,
            cacheKey = RecapKeyframeCacheKey(RecapPeriod.MONTH, listOf(101L, 102L, 103L)),
        )
        val unkeyedFrames = RecapVideoPipeline.buildFallbackKeyframes(items, planThree, cacheKey = null)

        // 1. Delayed recapture succeeds with matching key -> returns fresh [102, 103], never stale [101, 102, 103].
        val freshTwo = RecapVideoPipeline.buildFallbackKeyframes(
            items = activeTwo,
            plan = planTwo,
            cacheKey = RecapKeyframeCacheKey(RecapPeriod.MONTH, listOf(102L, 103L)),
        )
        var captures = 0
        val resolvedFresh = RecapVideoPipeline.resolveExportKeyframes(
            period = RecapPeriod.MONTH,
            items = activeTwo,
            plan = planTwo,
            existingKeyframes = staleThreeKeyframes,
        ) {
            captures++
            freshTwo
        }
        assertEquals(1, captures)
        assertSame(freshTwo, resolvedFresh)

        // 2. Failed recapture (null) -> rejects stale & unkeyed, builds clean fallback for [102, 103] only.
        val resolvedAfterFailure = RecapVideoPipeline.resolveExportKeyframes(
            period = RecapPeriod.MONTH,
            items = activeTwo,
            plan = planTwo,
            existingKeyframes = unkeyedFrames,
        ) { null }
        assertEquals(RecapKeyframeCacheKey(RecapPeriod.MONTH, listOf(102L, 103L)), resolvedAfterFailure.cacheKey)
        assertEquals(setOf(0, 1), resolvedAfterFailure.perTrip.keys)
        assertEquals(setOf(0, 1), resolvedAfterFailure.wide.routes.keys)

        // 3. Wrong period or stale async capture -> rejected in favor of [102, 103] fallback.
        val wrongPeriodCapture = RecapVideoPipeline.buildFallbackKeyframes(
            items = activeTwo,
            plan = planTwo,
            cacheKey = RecapKeyframeCacheKey(RecapPeriod.WEEK, listOf(102L, 103L)),
        )
        val resolvedAfterWrongPeriod = RecapVideoPipeline.resolveExportKeyframes(
            period = RecapPeriod.MONTH,
            items = activeTwo,
            plan = planTwo,
            existingKeyframes = wrongPeriodCapture,
        ) { staleThreeKeyframes }
        assertEquals(RecapKeyframeCacheKey(RecapPeriod.MONTH, listOf(102L, 103L)), resolvedAfterWrongPeriod.cacheKey)
        assertEquals(setOf(0, 1), resolvedAfterWrongPeriod.perTrip.keys)
    }

    @Test
    fun `eight 10 km trips in one week export 8 and 80 then 7 and 70 after exclusion`() = runBlocking {
        // Monday Dec 21 2026 12:00 UTC -> latest ready WEEK is W51 (Dec 14..Dec 20 2026).
        val weekNow = LocalDate.of(2026, 12, 21).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val dec14 = LocalDate.of(2026, 12, 14).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        for (i in 0 until 8) {
            val dayStart = dec14 + i * 18_000_000L // all within Dec 14..Dec 16
            insertTrip(dayStart, 10_000.0, RidePersona.CYCLING) { id ->
                longTrackPoints(id, 28.6000 + i * 0.01, 77.2000, dayStart)
            }
        }

        val prefs = context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE)
        val resolver = RecapPlaceResolver(prefs) { _, _, locale ->
            Address(locale).apply {
                locality = "Delhi"
                countryCode = "IN"
                countryName = "India"
            }
        }
        val prepared = RecapVideoPipeline.loadPeriod(
            rideDao = db.rideDao(),
            placeResolver = resolver,
            period = RecapPeriod.WEEK,
            nowMillis = weekNow,
            strings = AppStrings(),
            languageCode = "en",
        )!!

        assertEquals(7, prepared.items.size)
        assertEquals(8, prepared.selection.totalTripCount)
        assertEquals(80.0, prepared.selection.totalKm, 1e-6)
        assertEquals(1, prepared.selection.omittedCount)

        val fullIds = prepared.items.mapTo(HashSet()) { it.rideId }
        val (plan8, _) = RecapVideoPipeline.buildPlanAndTrips(prepared, fullIds, AppStrings(), imperial = false)!!
        val text8 = RecapVideoPipeline.buildRecapText(prepared, prepared.items, plan8, AppStrings(), false, "en")
        assertEquals(80.0, text8.totalKm!!, 1e-6)
        assertTrue(text8.outroLines.first().startsWith("8 trips"))
        assertTrue(text8.outroLines.any { it.contains("1 more trips") })
        assertTrue(text8.outroLines.any { it.contains("8 Cycling") })

        // Deselect one trip -> summary and export drop to 7 trips / 70 km, preserving the cap omission.
        val activeSeven = prepared.items.drop(1)
        val sevenIds = activeSeven.mapTo(HashSet()) { it.rideId }
        val (plan7, _) = RecapVideoPipeline.buildPlanAndTrips(prepared, sevenIds, AppStrings(), imperial = false)!!
        val text7 = RecapVideoPipeline.buildRecapText(prepared, activeSeven, plan7, AppStrings(), false, "en")
        assertEquals(70.0, text7.totalKm!!, 1e-6)
        assertTrue(text7.outroLines.first().startsWith("7 trips"))
        assertTrue(text7.outroLines.any { it.contains("7 Cycling") })
    }

    @Test
    fun `walking-speed AUTO resolves to WALK from trimmed track and cross-border switches countries`() = runBlocking {
        // Trip 1: stored persona = AUTO, slow walking points (~1.25 m/s = 4.5 km/h) over ~2.2 km.
        val walkAutoId = insertTrip(nov10Start, 2_200.0, RidePersona.AUTO) { id ->
            (0..24).map { i ->
                GPSPointEntity(
                    rideId = id,
                    latitude = 28.5000 + i * 0.0008, // ~89 m step
                    longitude = 77.2000,
                    altitude = 0.0,
                    timestamp = nov10Start + i * 72_000L, // 89 m / 72 s ≈ 1.24 m/s (4.45 km/h)
                    speed = 1.24f,
                    accuracy = 4f,
                    isPaused = false,
                )
            }
        }

        // Trip 2: long cross-border track (26.8 -> 28.2 lat, crossing India -> Nepal at 27.5 lat).
        val crossBorderId = insertTrip(nov12Start, 160_000.0, RidePersona.CAR_DRIVE) { id ->
            (0..20).map { i ->
                GPSPointEntity(
                    rideId = id,
                    latitude = 26.80 + i * 0.07, // 26.80 -> 28.20 (border 27.50 cleanly inside trimmed points)
                    longitude = 83.45 + i * 0.02,
                    altitude = 0.0,
                    timestamp = nov12Start + i * 600_000L,
                    speed = 18f,
                    accuracy = 5f,
                    isPaused = false,
                )
            }
        }

        val prefs = context.getSharedPreferences(RecapPlaceResolver.PREFS_NAME, Context.MODE_PRIVATE)
        val resolver = RecapPlaceResolver(prefs) { lat, _, locale ->
            if (lat < 27.5) {
                Address(locale).apply {
                    locality = "Gorakhpur"
                    countryCode = "IN"
                    countryName = "India"
                }
            } else {
                Address(locale).apply {
                    locality = "Pokhara"
                    countryCode = "NP"
                    countryName = "Nepal"
                }
            }
        }

        val prepared = RecapVideoPipeline.loadPeriod(
            rideDao = db.rideDao(),
            placeResolver = resolver,
            period = RecapPeriod.MONTH,
            nowMillis = nowMillis,
            strings = AppStrings(),
            languageCode = "en",
        )!!

        val walkItem = prepared.items.first { it.rideId == walkAutoId }
        assertEquals(RidePersona.WALK, walkItem.persona)
        assertTrue(walkItem.hudLine.contains(AppStrings().personaWalk))
        assertFalse(prepared.selection.personaCounts.containsKey(RidePersona.AUTO))
        assertEquals(1, prepared.selection.personaCounts[RidePersona.WALK])

        val crossItem = prepared.items.first { it.rideId == crossBorderId }
        assertEquals(setOf("IN", "NP"), crossItem.visitedCountryCodes)
        assertEquals(2, crossItem.countrySpans.size)
        assertEquals(2, prepared.totalCountries)

        val (plan, trips) = RecapVideoPipeline.buildPlanAndTrips(
            prepared,
            prepared.items.map { it.rideId }.toSet(),
            AppStrings(),
            imperial = false,
        )!!
        val text = RecapVideoPipeline.buildRecapText(prepared, prepared.items, plan, AppStrings(), false, "en")
        assertTrue("Expected 2 countries in outro: ${text.outroLines}", text.outroLines.first().contains("2 countries"))
        assertTrue(text.outroLines.any { it.contains("1 Walk") })

        val composer = RecapFrameComposer(plan, trips, RecapVideoPipeline.buildFallbackKeyframes(prepared.items, plan), text)
        val crossShot = plan.trips[1]
        assertEquals(
            "🇮🇳 India",
            composer.countryLabelAt(crossShot.drawStart + (crossShot.drawEnd - crossShot.drawStart) * 0.1),
        )
        assertEquals(
            "🇳🇵 Nepal",
            composer.countryLabelAt(crossShot.drawStart + (crossShot.drawEnd - crossShot.drawStart) * 0.9),
        )
    }

    private fun dummyItem(rideId: Long, idx: Int): RecapItemUi {
        val processed = ProcessedRecapRoute(
            coordinates = emptyList(),
            gapSegmentIndices = emptySet(),
            normalizedCardShape = null,
            cardGapSegments = emptySet(),
            anchorLat = null,
            anchorLng = null,
            destinationLat = null,
            destinationLng = null,
        )
        return RecapItemUi(
            rideId = rideId,
            startTimeMillis = nov10Start + idx * 86_400_000L,
            distanceKm = 4.0 + idx,
            persona = RidePersona.WALK,
            destinationLabel = "Trip $rideId",
            hudLine = "Tue 10 Nov · Walk",
            dateLabel = "Tue 10 Nov",
            countryCode = null,
            countryFlag = "",
            countryName = "",
            route = processed,
            importanceRank = idx,
        )
    }

    @Test
    fun `isLikelyBlankSample catches empty, flat, and low-noise frames and keeps varied maps`() {
        assertTrue(RecapVideoPipeline.isLikelyBlankSample(IntArray(0)))
        assertTrue(RecapVideoPipeline.isLikelyBlankSample(IntArray(64) { Color.rgb(16, 24, 34) }))
        assertTrue(RecapVideoPipeline.isLikelyBlankSample(IntArray(64) { Color.rgb(237, 233, 224) }))
        assertTrue(
            RecapVideoPipeline.isLikelyBlankSample(
                IntArray(64) { i -> Color.rgb(220 + (i % 5), 220 + (i % 4), 220 + (i % 3)) },
            ),
        )
        val variedMap = IntArray(64) { i ->
            when (i % 3) {
                0 -> Color.rgb(212, 234, 210) // park green
                1 -> Color.rgb(245, 245, 242) // road/land
                else -> Color.rgb(170, 205, 245) // water blue
            }
        }
        assertFalse(RecapVideoPipeline.isLikelyBlankSample(variedMap))
    }

    @Test
    fun `isDegeneratePointCluster flags empty, single, repeated, and tiny spans`() {
        val rc = `in`.shvms.trackme.domain.processor.RouteCoordinate(28.6139, 77.2090)
        val jitter = `in`.shvms.trackme.domain.processor.RouteCoordinate(28.613904, 77.209004)
        val far = `in`.shvms.trackme.domain.processor.RouteCoordinate(28.6200, 77.2150)
        assertTrue(RecapVideoPipeline.isDegeneratePointCluster(emptyList()))
        assertTrue(RecapVideoPipeline.isDegeneratePointCluster(listOf(rc)))
        assertTrue(RecapVideoPipeline.isDegeneratePointCluster(listOf(rc, rc, rc)))
        assertTrue(RecapVideoPipeline.isDegeneratePointCluster(listOf(rc, jitter)))
        assertFalse(RecapVideoPipeline.isDegeneratePointCluster(listOf(rc, far)))
    }

    @Test
    fun `matchingKeyframesOrNull accepts partial keyframes for preview but rejects them for export`() {
        val key = RecapKeyframeCacheKey(RecapPeriod.MONTH, listOf(1L, 2L))
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val kf = RecapKeyframe.of(bmp, emptyMap())
        val partial = RecapKeyframes(kf, emptyMap(), emptyMap(), kf, cacheKey = key, isComplete = false)
        val complete = RecapKeyframes(kf, emptyMap(), emptyMap(), kf, cacheKey = key, isComplete = true)

        assertSame(partial, RecapVideoPipeline.matchingKeyframesOrNull(partial, key, requireComplete = false))
        assertNull(RecapVideoPipeline.matchingKeyframesOrNull(partial, key, requireComplete = true))
        assertNull(RecapVideoPipeline.matchingKeyframesOrNull(partial, key))
        assertSame(complete, RecapVideoPipeline.matchingKeyframesOrNull(complete, key, requireComplete = true))
    }
}
