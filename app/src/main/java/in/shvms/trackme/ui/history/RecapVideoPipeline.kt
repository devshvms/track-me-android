package `in`.shvms.trackme.ui.history

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.core.content.FileProvider
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.data.local.dao.RideDao
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.export.template.PixelBox
import `in`.shvms.trackme.domain.export.template.RouteProjection
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.processor.RouteCoordinate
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
import `in`.shvms.trackme.domain.recap.RecapText
import `in`.shvms.trackme.domain.recap.RecapTimeline
import `in`.shvms.trackme.domain.recap.RecapTrip
import `in`.shvms.trackme.domain.recap.RecapTripCandidate
import `in`.shvms.trackme.domain.recap.RecapTripSelector
import `in`.shvms.trackme.domain.recap.RecapWindow
import `in`.shvms.trackme.domain.recap.RecapWindowSelector
import `in`.shvms.trackme.domain.recap.ResolvedRecapPlace
import `in`.shvms.trackme.domain.replay.VideoEncoderSpec
import `in`.shvms.trackme.domain.replay.encodeSurfaceVideo
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.utils.RideUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class RecapItemUi(
    val rideId: Long,
    val startTimeMillis: Long,
    val distanceKm: Double,
    val persona: RidePersona,
    val destinationLabel: String,
    val hudLine: String,
    val dateLabel: String,
    val countryCode: String?,
    val countryFlag: String,
    val countryName: String,
    val route: ProcessedRecapRoute,
    val importanceRank: Int,
    val visitedCountryCodes: Set<String> = emptySet(),
    val countrySpans: List<RecapCountrySpan> = emptyList(),
)

internal data class RecapSummary(
    val activeItems: List<RecapItemUi>,
    val tripCount: Int,
    val totalKm: Double,
    val citiesCount: Int,
    val countriesCount: Int,
    val omittedCount: Int,
    val personaCounts: Map<RidePersona, Int>,
)

internal data class RecapPreparedPeriod(
    val window: RecapWindow,
    val selection: RecapSelectionResult,
    val items: List<RecapItemUi>,
    val totalCities: Int,
    val totalCountries: Int,
)

/**
 * Loads rides, resolves city-level place names via [RecapPlaceResolver], simplifies tracks via
 * [RecapRouteProcessor], builds timelines and 720x1280 map snapshots, and encodes 1080x1920 MP4s.
 */
internal object RecapVideoPipeline {
    const val SNAPSHOT_WIDTH = 720
    const val SNAPSHOT_HEIGHT = 1280
    const val EXPORT_WIDTH = 1080
    const val EXPORT_HEIGHT = 1920
    const val EXPORT_FPS = 30
    const val EXPORT_BITRATE = 6_000_000
    private const val TAG = "RecapVideoPipeline"
    private const val SHARE_REQUEST_CODE_RECAP = 4390
    private const val BLANK_CHANNEL_DELTA_MAX = 8
    private const val DEGENERATE_SPAN_DEGREES = 1e-5
    private const val MAP_INIT_TIMEOUT_MS = 12_000L
    private const val CAMERA_IDLE_TIMEOUT_MS = 3_000L
    private const val MAP_LOADED_TIMEOUT_MS = 5_000L
    private const val SNAPSHOT_TIMEOUT_MS = 5_000L
    private const val BLANK_RETRY_SETTLE_MS = 2_000L

    suspend fun loadPeriod(
        rideDao: RideDao,
        placeResolver: RecapPlaceResolver,
        period: RecapPeriod,
        nowMillis: Long,
        strings: AppStrings,
        languageCode: String,
    ): RecapPreparedPeriod? = withContext(Dispatchers.IO) {
        val window = RecapWindowSelector.latestReady(period, nowMillis) ?: return@withContext null
        val summaries = rideDao.getAllCompletedRideSummaries().first()
        val rawPersonaById = HashMap<Long, RidePersona>(summaries.size)
        val candidates = summaries.mapNotNull { s ->
            if (s.isSample || s.pendingDelete || (s.endTime ?: 0L) <= 0L) return@mapNotNull null
            val distanceMeters = s.distance ?: 0.0
            val distanceKm = distanceMeters / 1000.0
            if (distanceKm <= 0.0) return@mapNotNull null
            val rawPersona = RideUtils.personaFromStoredName(s.persona)
            rawPersonaById[s.id] = rawPersona
            val summarySpeedMps = (s.avgSpeed?.toDouble())?.takeIf { it.isFinite() && it > 0.0 }
                ?: if (s.dashboardActiveDurationMillis > 0L) {
                    distanceMeters / (s.dashboardActiveDurationMillis / 1000.0)
                } else if ((s.endTime ?: 0L) > s.startTime) {
                    distanceMeters / (((s.endTime ?: 0L) - s.startTime) / 1000.0)
                } else {
                    null
                }
            RecapTripCandidate(
                rideId = s.id,
                startTimeMillis = s.startTime,
                distanceKm = distanceKm,
                persona = RecapRouteProcessor.resolvePersonaBySpeed(rawPersona, summarySpeedMps),
                points = emptyList(),
            )
        }
        val initialSelection = RecapTripSelector.select(window, candidates)
        if (!initialSelection.isEligible) {
            return@withContext RecapPreparedPeriod(
                window = initialSelection.window,
                selection = initialSelection,
                items = emptyList(),
                totalCities = 0,
                totalCountries = 0,
            )
        }

        val locale = RecapPlaceResolver.localeForAppLanguage(languageCode)
        val dateFmt = SimpleDateFormat("EEE d MMM", locale)
        val updatedPersonaCounts = initialSelection.personaCounts.toMutableMap()
        val items = initialSelection.selected.map { chosen ->
            val c = chosen.candidate
            val rawPersona = rawPersonaById[c.rideId] ?: c.persona
            val points = rideDao.getPointsForRideSync(c.rideId)
            val processed = RecapRouteProcessor.process(points, rawPersona)
            val resolvedPersona = if (rawPersona == RidePersona.AUTO && processed.trimmedAverageSpeedMps != null) {
                RecapRouteProcessor.resolvePersonaBySpeed(RidePersona.AUTO, processed.trimmedAverageSpeedMps)
            } else {
                c.persona
            }
            if (resolvedPersona != c.persona) {
                val prevCount = (updatedPersonaCounts[c.persona] ?: 0) - 1
                if (prevCount > 0) updatedPersonaCounts[c.persona] = prevCount else updatedPersonaCounts.remove(c.persona)
                updatedPersonaCounts[resolvedPersona] = (updatedPersonaCounts[resolvedPersona] ?: 0) + 1
            }

            val placeInfo = resolveTrimmedRoutePlaces(
                coordinates = processed.coordinates,
                checkMidpoint = c.distanceKm >= RecapTimeline.OWN_DRAW_MIN_KM,
                placeResolver = placeResolver,
                languageCode = languageCode,
            )
            val shortDate = dateFmt.format(Date(c.startTimeMillis))
            val destLabel = placeInfo.destinationCity ?: shortDate
            RecapItemUi(
                rideId = c.rideId,
                startTimeMillis = c.startTimeMillis,
                distanceKm = c.distanceKm,
                persona = resolvedPersona,
                destinationLabel = destLabel,
                hudLine = "$shortDate · ${strings.personaLabel(resolvedPersona)}",
                dateLabel = shortDate,
                countryCode = placeInfo.primaryCountryCode,
                countryFlag = placeInfo.primaryCountryFlag,
                countryName = placeInfo.primaryCountryName,
                route = processed,
                importanceRank = chosen.importanceRank,
                visitedCountryCodes = placeInfo.visitedCountryCodes,
                countrySpans = placeInfo.countrySpans,
            )
        }
        val selection = initialSelection.copy(personaCounts = updatedPersonaCounts)
        val summary = summarize(
            prepared = RecapPreparedPeriod(
                window = selection.window,
                selection = selection,
                items = items,
                totalCities = 0,
                totalCountries = 0,
            ),
            includedIds = items.mapTo(HashSet()) { it.rideId },
        )
        RecapPreparedPeriod(
            window = selection.window,
            selection = selection,
            items = items,
            totalCities = summary.citiesCount,
            totalCountries = summary.countriesCount,
        )
    }

    private data class RoutePlaceInfo(
        val destinationCity: String?,
        val primaryCountryCode: String?,
        val primaryCountryFlag: String,
        val primaryCountryName: String,
        val countrySpans: List<RecapCountrySpan>,
        val visitedCountryCodes: Set<String>,
    )

    private suspend fun resolveTrimmedRoutePlaces(
        coordinates: List<RouteCoordinate>,
        checkMidpoint: Boolean,
        placeResolver: RecapPlaceResolver,
        languageCode: String,
    ): RoutePlaceInfo {
        if (coordinates.size < 2) {
            return RoutePlaceInfo(
                destinationCity = null,
                primaryCountryCode = null,
                primaryCountryFlag = "",
                primaryCountryName = "",
                countrySpans = emptyList(),
                visitedCountryCodes = emptySet(),
            )
        }

        val gridCache = HashMap<Pair<Double, Double>, ResolvedRecapPlace>()
        suspend fun resolveCoord(lat: Double, lng: Double): ResolvedRecapPlace {
            val gridKey = RecapPlaceResolver.roundToApproxOneKm(lat) to
                RecapPlaceResolver.roundToApproxOneKm(lng)
            return gridCache[gridKey] ?: placeResolver.resolve(lat, lng, languageCode)
                .also { gridCache[gridKey] = it }
        }

        val fractions = computeRouteFractions(coordinates)
        // Maps route progress fraction -> resolved place so border refinement stays exact even
        // when Douglas-Peucker simplifies collinear cross-border points into one long segment.
        val sampledByFraction = sortedMapOf<Float, ResolvedRecapPlace>()
        suspend fun ensureIdx(idx: Int): Float {
            val f = fractions[idx]
            if (f !in sampledByFraction) {
                val c = coordinates[idx]
                sampledByFraction[f] = resolveCoord(c.latitude, c.longitude)
            }
            return f
        }

        val endIdx = coordinates.lastIndex
        val endFrac = ensureIdx(endIdx)
        val startFrac = ensureIdx(0)
        val endPlace = sampledByFraction.getValue(endFrac)
        val startPlace = sampledByFraction.getValue(startFrac)
        if (checkMidpoint && coordinates.size >= 3) {
            val midIdx = fractions.indices.minByOrNull { abs(fractions[it] - 0.5f) } ?: 0
            if (midIdx in 1 until endIdx) {
                ensureIdx(midIdx)
            }
        }

        fun coordAtFraction(targetFrac: Float): RouteCoordinate {
            if (targetFrac <= 0f) return coordinates.first()
            if (targetFrac >= 1f) return coordinates.last()
            for (i in 1 until fractions.size) {
                val f0 = fractions[i - 1]
                val f1 = fractions[i]
                if (targetFrac <= f1) {
                    val span = (f1 - f0).coerceAtLeast(1e-6f)
                    val alpha = ((targetFrac - f0) / span).coerceIn(0f, 1f).toDouble()
                    val a = coordinates[i - 1]
                    val b = coordinates[i]
                    return RouteCoordinate(
                        latitude = a.latitude + (b.latitude - a.latitude) * alpha,
                        longitude = a.longitude + (b.longitude - a.longitude) * alpha,
                    )
                }
            }
            return coordinates.last()
        }

        suspend fun refineCrossing(loFrac: Float, hiFrac: Float, depth: Int = 0) {
            if (hiFrac - loFrac <= 0.02f || depth >= 5) return
            val loCode = sampledByFraction[loFrac]?.countryCode ?: return
            val hiCode = sampledByFraction[hiFrac]?.countryCode ?: return
            if (loCode == hiCode) return
            val midFrac = (loFrac + hiFrac) * 0.5f
            val coord = coordAtFraction(midFrac)
            val midPlace = sampledByFraction[midFrac] ?: resolveCoord(coord.latitude, coord.longitude)
                .also { sampledByFraction[midFrac] = it }
            val midCode = midPlace.countryCode ?: return
            if (midCode != loCode) {
                refineCrossing(loFrac, midFrac, depth + 1)
            }
            if (midCode != hiCode) {
                refineCrossing(midFrac, hiFrac, depth + 1)
            }
        }

        val initialFracs = sampledByFraction.keys.toList()
        for (i in 0 until initialFracs.lastIndex) {
            refineCrossing(initialFracs[i], initialFracs[i + 1])
        }

        val spans = ArrayList<RecapCountrySpan>()
        val visitedCodes = LinkedHashSet<String>()
        var lastKey: String? = null
        for ((frac, place) in sampledByFraction) {
            place.countryCode?.let { visitedCodes.add(it) }
            val flag = RecapPlaceResolver.flagEmojiForCountryCode(place.countryCode)
            val name = place.countryName.orEmpty()
            if (place.countryCode == null && name.isBlank()) continue
            val spanKey = "${place.countryCode.orEmpty()}|$name"
            if (spanKey != lastKey) {
                spans += RecapCountrySpan(
                    startFraction = if (spans.isEmpty()) 0f else frac,
                    countryFlag = flag,
                    countryName = name,
                )
                lastKey = spanKey
            }
        }

        val primaryCode = endPlace.countryCode ?: startPlace.countryCode
        val primaryFlag = RecapPlaceResolver.flagEmojiForCountryCode(primaryCode)
        val primaryName = (endPlace.countryName ?: startPlace.countryName).orEmpty()
        return RoutePlaceInfo(
            destinationCity = endPlace.city,
            primaryCountryCode = primaryCode,
            primaryCountryFlag = primaryFlag,
            primaryCountryName = primaryName,
            countrySpans = spans,
            visitedCountryCodes = visitedCodes,
        )
    }

    private fun computeRouteFractions(coordinates: List<RouteCoordinate>): FloatArray {
        val cum = DoubleArray(coordinates.size)
        for (i in 1 until coordinates.size) {
            val a = coordinates[i - 1]
            val b = coordinates[i]
            cum[i] = cum[i - 1] + hypot(b.latitude - a.latitude, b.longitude - a.longitude)
        }
        val total = cum.last()
        return FloatArray(coordinates.size) { i ->
            if (total > 0.0) (cum[i] / total).toFloat()
            else i.toFloat() / coordinates.lastIndex.coerceAtLeast(1)
        }
    }

    /**
     * Derives preview/export totals from all eligible summaries in the window minus any
     * trips the rider explicitly excluded, preserving cap and timeline omissions.
     */
    internal fun summarize(
        prepared: RecapPreparedPeriod,
        includedIds: Set<Long>,
        plan: RecapTimeline.Plan? = null,
    ): RecapSummary {
        val activeItems = prepared.items.filter { it.rideId in includedIds }
        val excludedItems = prepared.items.filterNot { it.rideId in includedIds }
        val personaCounts = prepared.selection.personaCounts.toMutableMap()
        for (excluded in excludedItems) {
            val next = (personaCounts[excluded.persona] ?: 0) - 1
            if (next > 0) personaCounts[excluded.persona] = next else personaCounts.remove(excluded.persona)
        }
        val citiesCount = activeItems
            .mapNotNull { it.destinationLabel.takeIf { lbl -> lbl != it.dateLabel } }
            .toSet()
            .size
        val countriesCount = activeItems
            .flatMap { it.visitedCountryCodes.ifEmpty { listOfNotNull(it.countryCode) } }
            .toSet()
            .size
        val tripCount = (prepared.selection.totalTripCount - excludedItems.size).coerceAtLeast(0)
        val totalKm = (prepared.selection.totalKm - excludedItems.sumOf { it.distanceKm }).coerceAtLeast(0.0)
        val omittedCount = prepared.selection.omittedCount + (plan?.countedOnly?.size ?: 0)
        return RecapSummary(
            activeItems = activeItems,
            tripCount = tripCount,
            totalKm = totalKm,
            citiesCount = citiesCount,
            countriesCount = countriesCount,
            omittedCount = omittedCount,
            personaCounts = personaCounts,
        )
    }

    fun buildPlanAndTrips(
        prepared: RecapPreparedPeriod,
        includedIds: Set<Long>,
        strings: AppStrings,
        imperial: Boolean,
    ): Pair<RecapTimeline.Plan, List<RecapTrip>>? {
        val activeItems = prepared.items.filter { it.rideId in includedIds }
        if (activeItems.isEmpty()) return null
        val inputs = activeItems.map { RecapTimeline.TripInput(it.distanceKm, it.importanceRank) }
        val plan = RecapTimeline.plan(inputs)
        val unitFactor = if (imperial) 0.621371 else 1.0
        val trips = activeItems.map { item ->
            val isCard = item.distanceKm < RecapTimeline.OWN_DRAW_MIN_KM
            RecapTrip(
                km = item.distanceKm * unitFactor,
                persona = item.persona,
                destination = item.destinationLabel,
                hudLine = item.hudLine,
                gapSegments = item.route.gapSegmentIndices,
                isRouteCard = isCard,
                cardShape = item.route.normalizedCardShape,
                cardGapSegments = item.route.cardGapSegments,
                countryFlag = item.countryFlag,
                countryName = item.countryName,
                countrySpans = item.countrySpans,
            )
        }
        return plan to trips
    }

    fun buildRecapText(
        prepared: RecapPreparedPeriod,
        activeItems: List<RecapItemUi>,
        plan: RecapTimeline.Plan,
        strings: AppStrings,
        imperial: Boolean,
        languageCode: String,
    ): RecapText {
        val locale = RecapPlaceResolver.localeForAppLanguage(languageCode)
        val window = prepared.window
        val periodTitle = when (window.period) {
            RecapPeriod.WEEK -> {
                val startFmt = SimpleDateFormat("d MMM", locale).format(Date(window.startMillis))
                val endFmt = SimpleDateFormat("d MMM", locale).format(Date(window.endMillis))
                "${strings.recapPeriodWeek} · $startFmt–$endFmt"
            }
            RecapPeriod.MONTH -> SimpleDateFormat("LLLL yyyy", locale).format(Date(window.startMillis)).uppercase(locale)
            RecapPeriod.YEAR -> String.format(locale, strings.recapPeriodYear, window.year)
        }
        val hookOne = when (window.period) {
            RecapPeriod.WEEK -> strings.recapHookLineOneWeek
            RecapPeriod.MONTH -> strings.recapHookLineOneMonth
            RecapPeriod.YEAR -> String.format(locale, strings.recapHookLineOneYear, window.year)
        }
        val summary = summarize(
            prepared = prepared,
            includedIds = activeItems.mapTo(HashSet()) { it.rideId },
            plan = plan,
        )
        val unitFactor = if (imperial) 0.621371 else 1.0
        val outro = buildList {
            add(formatOutroStats(strings, locale, summary.tripCount, summary.citiesCount, summary.countriesCount))
            if (summary.omittedCount > 0) {
                add(String.format(locale, strings.recapOutroMoreTrips, summary.omittedCount))
            }
            val mixSummary = summary.personaCounts
                .entries
                .sortedWith(compareByDescending<Map.Entry<RidePersona, Int>> { it.value }.thenBy { it.key.ordinal })
                .take(3)
                .joinToString(" · ") { "${it.value} ${strings.personaLabel(it.key)}" }
            if (mixSummary.isNotBlank()) add(mixSummary)
            add(strings.recapMappedWith)
        }
        return RecapText(
            period = periodTitle,
            hookLines = listOf(hookOne, strings.recapHookLineTwo),
            kmUnit = UnitFormatter.distanceUnitLabel(imperial),
            outroLines = outro,
            attribution = "Google",
            totalKm = summary.totalKm * unitFactor,
        )
    }

    fun formatOutroStats(
        strings: AppStrings,
        locale: Locale,
        trips: Int,
        cities: Int,
        countries: Int,
    ): String {
        if (cities > 0 && countries > 0) {
            return String.format(locale, strings.recapOutroStats, trips, cities, countries)
        }
        return buildList {
            add(String.format(locale, strings.recapOutroTripsCount, trips))
            if (cities > 0) add(String.format(locale, strings.recapOutroCitiesCount, cities))
            if (countries > 0) add(String.format(locale, strings.recapOutroCountriesCount, countries))
        }.joinToString(" · ")
    }

    internal fun keyframeCacheKey(
        period: RecapPeriod,
        items: List<RecapItemUi>,
    ): RecapKeyframeCacheKey = RecapKeyframeCacheKey(
        period = period,
        rideIds = items.map { it.rideId },
    )

    internal fun matchingKeyframesOrNull(
        keyframes: RecapKeyframes?,
        expectedKey: RecapKeyframeCacheKey,
        requireComplete: Boolean = true,
    ): RecapKeyframes? = keyframes?.takeIf {
        it.cacheKey == expectedKey && (!requireComplete || it.isComplete)
    }

    /** True when all coordinates collapse to a single point (avoids max-zoom empty tiles). */
    internal fun isDegeneratePointCluster(points: List<RouteCoordinate>): Boolean {
        if (points.size <= 1) return true
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY
        for (pt in points) {
            if (pt.latitude < minLat) minLat = pt.latitude
            if (pt.latitude > maxLat) maxLat = pt.latitude
            if (pt.longitude < minLng) minLng = pt.longitude
            if (pt.longitude > maxLng) maxLng = pt.longitude
        }
        return (maxLat - minLat) < DEGENERATE_SPAN_DEGREES &&
            (maxLng - minLng) < DEGENERATE_SPAN_DEGREES
    }

    /** True when sampled ARGB pixels are flat/uniform (e.g. unloaded map tile canvas). */
    internal fun isLikelyBlankSample(argbSamples: IntArray): Boolean {
        if (argbSamples.isEmpty()) return true
        var minR = 255
        var maxR = 0
        var minG = 255
        var maxG = 0
        var minB = 255
        var maxB = 0
        for (px in argbSamples) {
            val r = Color.red(px)
            val g = Color.green(px)
            val b = Color.blue(px)
            if (r < minR) minR = r
            if (r > maxR) maxR = r
            if (g < minG) minG = g
            if (g > maxG) maxG = g
            if (b < minB) minB = b
            if (b > maxB) maxB = b
        }
        return (maxR - minR) <= BLANK_CHANNEL_DELTA_MAX &&
            (maxG - minG) <= BLANK_CHANNEL_DELTA_MAX &&
            (maxB - minB) <= BLANK_CHANNEL_DELTA_MAX
    }

    /** Samples an 8×8 interior grid (skipping outer 15% edge/logo) to detect blank tile frames. */
    internal fun isLikelyBlankBitmap(bitmap: Bitmap): Boolean {
        if (bitmap.width <= 0 || bitmap.height <= 0 || bitmap.isRecycled) return true
        val samples = IntArray(64)
        var idx = 0
        for (gy in 0 until 8) {
            val y = (bitmap.height * (0.15 + 0.70 * gy / 7.0)).toInt().coerceIn(0, bitmap.height - 1)
            for (gx in 0 until 8) {
                val x = (bitmap.width * (0.15 + 0.70 * gx / 7.0)).toInt().coerceIn(0, bitmap.width - 1)
                samples[idx++] = bitmap.getPixel(x, y)
            }
        }
        return isLikelyBlankSample(samples)
    }

    internal suspend fun resolveExportKeyframes(
        period: RecapPeriod,
        items: List<RecapItemUi>,
        plan: RecapTimeline.Plan,
        existingKeyframes: RecapKeyframes?,
        capture: suspend () -> RecapKeyframes?,
    ): RecapKeyframes {
        val expectedKey = keyframeCacheKey(period, items)
        matchingKeyframesOrNull(existingKeyframes, expectedKey)?.let { return it }
        val captured = capture()
        matchingKeyframesOrNull(captured, expectedKey)?.let { return it }
        return buildFallbackKeyframes(items, plan, cacheKey = expectedKey)
    }

    /** Only privacy-trimmed route coordinates may target map snapshots; hidden trips never target the map. */
    internal fun mapTargetLatLngs(
        items: List<RecapItemUi>,
        indices: List<Int>,
    ): List<RouteCoordinate> = indices.flatMap { items[it].route.coordinates }

    /** Instant offline-safe fallback keyframes so preview renders cleanly before/without map tiles. */
    fun buildFallbackKeyframes(
        items: List<RecapItemUi>,
        plan: RecapTimeline.Plan,
        width: Int = SNAPSHOT_WIDTH,
        height: Int = SNAPSHOT_HEIGHT,
        cacheKey: RecapKeyframeCacheKey? = null,
    ): RecapKeyframes {
        val bgBitmap = Bitmap.createBitmap(36, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(16, 24, 34))
        }
        val box = PixelBox(width * 0.12f, height * 0.18f, width * 0.88f, height * 0.78f)
        fun projectSubset(indices: List<Int>): Map<Int, FloatArray> {
            val allCoords = indices.flatMap { items[it].route.coordinates }
            val proj = if (allCoords.size >= 2) RouteProjection.fit(allCoords, box) else null
            return indices.associateWith { idx ->
                val coords = items[idx].route.coordinates
                if (coords.size < 2 || proj == null) FloatArray(0)
                else FloatArray(coords.size * 2).also { arr ->
                    coords.forEachIndexed { i, c ->
                        val p = proj.project(c)
                        arr[2 * i] = p.x
                        arr[2 * i + 1] = p.y
                    }
                }
            }
        }
        val allIdx = items.indices.toList()
        val wide = RecapKeyframe(width, height, projectSubset(allIdx)) { bgBitmap }
        val perTrip = plan.trips.associate { s ->
            s.tripIndex to RecapKeyframe(width, height, projectSubset(listOf(s.tripIndex))) { bgBitmap }
        }
        val overviews = plan.overviews.associate { o ->
            val upTo = (0..minOf(o.afterTripIndex + 1, items.lastIndex)).toList()
            o.afterTripIndex to RecapKeyframe(width, height, projectSubset(upTo)) { bgBitmap }
        }
        val final = RecapKeyframe(width, height, projectSubset(allIdx)) { bgBitmap }
        return RecapKeyframes(wide, perTrip, overviews, final, cacheKey)
    }

    /**
     * Captures 720x1280 Google Maps snapshots sequentially on Main, compresses each as JPEG, and
     * tears down the off-screen [MapView] completely before returning (gate ruling §13: 48.7 s, +116 MB).
     */
    suspend fun captureMapKeyframes(
        activity: Activity,
        period: RecapPeriod,
        items: List<RecapItemUi>,
        plan: RecapTimeline.Plan,
        onProgressKeyframes: ((RecapKeyframes) -> Unit)? = null,
    ): RecapKeyframes? = withContext(Dispatchers.Main) {
        val startedAt = SystemClock.elapsedRealtime()
        val cacheKey = keyframeCacheKey(period, items)
        if (mapTargetLatLngs(items, items.indices.toList()).isEmpty()) {
            return@withContext buildFallbackKeyframes(items, plan, cacheKey = cacheKey)
        }
        val rootView = activity.window?.decorView as? ViewGroup ?: run {
            Log.w(TAG, "No host activity decorView; skipping recap map capture")
            return@withContext null
        }
        // 2027 Home uses WorldSurface (WebView), so Maps SDK may not be initialized yet.
        runCatching { MapsInitializer.initialize(activity.applicationContext) }
            .onFailure { Log.w(TAG, "MapsInitializer failed", it) }

        val mapView = MapView(activity, GoogleMapOptions().mapType(GoogleMap.MAP_TYPE_NORMAL))
        val w = SNAPSHOT_WIDTH
        val h = SNAPSHOT_HEIGHT
        mapView.layoutParams = ViewGroup.LayoutParams(w, h)
        mapView.translationX = -(w * 2).toFloat()
        rootView.addView(mapView)
        mapView.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        mapView.layout(0, 0, w, h)
        mapView.onCreate(null)
        mapView.onStart()
        mapView.onResume()

        try {
            val laidOut = withTimeoutOrNull(2_000L) {
                while (mapView.width <= 0 || mapView.height <= 0) {
                    delay(16L)
                }
                true
            } ?: false
            if (!laidOut) {
                mapView.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                mapView.layout(0, 0, w, h)
            }
            val map = withTimeoutOrNull(MAP_INIT_TIMEOUT_MS) {
                suspendCancellableCoroutine<GoogleMap> { cont ->
                    mapView.getMapAsync { gm -> if (cont.isActive) cont.resume(gm) }
                }
            } ?: run {
                Log.w(TAG, "getMapAsync timed out after ${MAP_INIT_TIMEOUT_MS}ms")
                return@withContext null
            }

            map.mapType = GoogleMap.MAP_TYPE_NORMAL
            map.uiSettings.setAllGesturesEnabled(false)
            map.uiSettings.isMapToolbarEnabled = false
            map.uiSettings.isCompassEnabled = false

            suspend fun awaitSnapshot(): Bitmap? = withTimeoutOrNull(SNAPSHOT_TIMEOUT_MS) {
                suspendCancellableCoroutine<Bitmap?> { cont ->
                    map.snapshot { b -> if (cont.isActive) cont.resume(b) }
                }
            }

            suspend fun captureShot(label: String, indices: List<Int>): RecapKeyframe? {
                ensureActive()
                val rawCoords = mapTargetLatLngs(items, indices)
                val allPts = rawCoords.map { LatLng(it.latitude, it.longitude) }
                if (allPts.isEmpty()) return null
                val idle = CompletableDeferred<Unit>()
                val loaded = CompletableDeferred<Unit>()
                map.setOnCameraIdleListener { idle.complete(Unit) }
                map.setOnMapLoadedCallback { loaded.complete(Unit) }
                if (isDegeneratePointCluster(rawCoords)) {
                    map.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder().target(allPts.first()).zoom(13f).tilt(45f).bearing(0f).build()
                        )
                    )
                } else {
                    val boundsBuilder = LatLngBounds.builder()
                    allPts.forEach(boundsBuilder::include)
                    map.moveCamera(
                        CameraUpdateFactory.newLatLngBounds(
                            boundsBuilder.build(),
                            w,
                            h,
                            (w * 0.12f).toInt(),
                        )
                    )
                    map.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder(map.cameraPosition).tilt(45f).bearing(0f).build()
                        )
                    )
                }
                withTimeoutOrNull(CAMERA_IDLE_TIMEOUT_MS) { idle.await() }
                withTimeoutOrNull(MAP_LOADED_TIMEOUT_MS) { loaded.await() }

                val projection = map.projection
                val projectedRoutes = indices.associateWith { idx ->
                    val coords = items[idx].route.coordinates
                    FloatArray(coords.size * 2).also { arr ->
                        coords.forEachIndexed { i, c ->
                            val pt = projection.toScreenLocation(LatLng(c.latitude, c.longitude))
                            arr[2 * i] = pt.x.toFloat()
                            arr[2 * i + 1] = pt.y.toFloat()
                        }
                    }
                }
                var bmp = awaitSnapshot()
                if (bmp == null) {
                    Log.w(TAG, "Snapshot timed out for $label after ${SNAPSHOT_TIMEOUT_MS}ms")
                    return null
                }
                if (isLikelyBlankBitmap(bmp)) {
                    bmp.recycle()
                    Log.w(TAG, "Blank map snapshot detected for $label; retrying after ${BLANK_RETRY_SETTLE_MS}ms")
                    delay(BLANK_RETRY_SETTLE_MS)
                    bmp = awaitSnapshot()
                    if (bmp == null || isLikelyBlankBitmap(bmp)) {
                        bmp?.recycle()
                        Log.w(TAG, "Retry snapshot still blank/null for $label; falling back")
                        return null
                    }
                }
                val jpeg = ByteArrayOutputStream().also {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 90, it)
                }.toByteArray()
                bmp.recycle()
                return RecapKeyframe(w, h, projectedRoutes) {
                    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                }
            }

            val allIndices = items.indices.toList()
            val fallback = buildFallbackKeyframes(items, plan, w, h, cacheKey = cacheKey)
            var realShots = 0
            val totalShots = 2 + plan.trips.size + plan.overviews.size
            val perTripMap = fallback.perTrip.toMutableMap()
            val overviewsMap = fallback.overviews.toMutableMap()

            val wideShot = runCatching { captureShot("wide", allIndices) }
                .onFailure { Log.w(TAG, "captureShot wide failed", it) }
                .getOrNull()
            if (wideShot != null) realShots++
            val wide = wideShot ?: fallback.wide
            if (wideShot != null) {
                onProgressKeyframes?.invoke(
                    RecapKeyframes(wide, perTripMap.toMap(), overviewsMap.toMap(), wide, cacheKey, isComplete = false),
                )
            }

            for (s in plan.trips) {
                val shot = runCatching { captureShot("trip${s.tripIndex}", listOf(s.tripIndex)) }
                    .onFailure { Log.w(TAG, "captureShot trip${s.tripIndex} failed", it) }
                    .getOrNull()
                if (shot != null) {
                    realShots++
                    perTripMap[s.tripIndex] = shot
                    onProgressKeyframes?.invoke(
                        RecapKeyframes(wide, perTripMap.toMap(), overviewsMap.toMap(), wide, cacheKey, isComplete = false),
                    )
                }
            }

            for (o in plan.overviews) {
                val upTo = (0..minOf(o.afterTripIndex + 1, items.lastIndex)).toList()
                val shot = runCatching { captureShot("overview${o.afterTripIndex}", upTo) }
                    .onFailure { Log.w(TAG, "captureShot overview${o.afterTripIndex} failed", it) }
                    .getOrNull()
                if (shot != null) {
                    realShots++
                    overviewsMap[o.afterTripIndex] = shot
                    onProgressKeyframes?.invoke(
                        RecapKeyframes(wide, perTripMap.toMap(), overviewsMap.toMap(), wide, cacheKey, isComplete = false),
                    )
                }
            }

            val finalShot = runCatching { captureShot("final", allIndices) }
                .onFailure { Log.w(TAG, "captureShot final failed", it) }
                .getOrNull()
            if (finalShot != null) realShots++
            val final = finalShot ?: wide

            val elapsedMs = SystemClock.elapsedRealtime() - startedAt
            Log.i(TAG, "Captured $realShots/$totalShots map keyframes in ${elapsedMs}ms")
            if (realShots == 0) {
                return@withContext null
            }
            RecapKeyframes(wide, perTripMap.toMap(), overviewsMap.toMap(), final, cacheKey, isComplete = true)
        } finally {
            runCatching { mapView.onPause() }
            runCatching { mapView.onStop() }
            runCatching { mapView.onDestroy() }
            runCatching { rootView.removeView(mapView) }
        }
    }

    suspend fun exportMp4(
        context: Context,
        period: RecapPeriod,
        items: List<RecapItemUi>,
        plan: RecapTimeline.Plan,
        trips: List<RecapTrip>,
        text: RecapText,
        options: RecapFrameComposerOptionsWrapper,
        existingKeyframes: RecapKeyframes?,
        onProgress: (Float) -> Unit,
    ): File {
        val activity = context.findHostActivity()
        val keyframes = resolveExportKeyframes(period, items, plan, existingKeyframes) {
            activity?.let { captureMapKeyframes(it, period, items, plan) }
        }
        coroutineContext.ensureActive()

        val dir = File(context.cacheDir, AppConfig.EXPORT_DIR_NAME).apply { mkdirs() }
        val outFile = File(dir, "TrackMe_Recap_${UUID.randomUUID()}.mp4")
        val frameCount = ceil(plan.durationSeconds * EXPORT_FPS).toInt().coerceAtLeast(1)
        val spec = VideoEncoderSpec(
            width = EXPORT_WIDTH,
            height = EXPORT_HEIGHT,
            fps = EXPORT_FPS,
            bitRate = EXPORT_BITRATE,
            explicitTimestamps = true,
            hardwareCanvas = true,
        )
        val composer = RecapFrameComposer(plan, trips, keyframes, text, options.toComposerOptions())
        try {
            withContext(Dispatchers.Default) {
                encodeSurfaceVideo(outFile, spec, frameCount, onProgress) { canvas, frame ->
                    composer.draw(canvas, frame / EXPORT_FPS.toDouble())
                }
            }
            coroutineContext.ensureActive()
            return outFile
        } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { outFile.delete() }
            throw e
        } catch (t: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { outFile.delete() }
            throw t
        }
    }

    suspend fun saveVideoToMovies(
        context: Context,
        mp4File: File,
        period: RecapPeriod,
        deleteSource: Boolean = true,
    ): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (deleteSource) mp4File.delete()
            return@withContext false
        }
        val resolver = context.contentResolver
        val displayName = "TrackMe_Recap_${period.key}_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/TrackMe")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        var inserted: Uri? = null
        try {
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Unable to insert MediaStore video")
            inserted = uri
            resolver.openOutputStream(uri)?.use { out ->
                mp4File.inputStream().use { input -> input.copyTo(out) }
            } ?: error("Unable to open video output stream")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            AnalyticsManager.trackRecapVideoShared(period.key, "saved")
            true
        } catch (_: Throwable) {
            inserted?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
            false
        } finally {
            if (deleteSource) mp4File.delete()
        }
    }

    suspend fun saveVideoToDocument(
        context: Context,
        mp4File: File,
        destination: Uri,
        period: RecapPeriod,
        deleteSource: Boolean = true,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openOutputStream(destination)?.use { out ->
                mp4File.inputStream().use { input -> input.copyTo(out) }
            } ?: error("Unable to open document output stream")
            AnalyticsManager.trackRecapVideoShared(period.key, "saved")
            true
        } catch (_: Throwable) {
            false
        } finally {
            if (deleteSource) mp4File.delete()
        }
    }

    fun shareVideo(context: Context, mp4File: File, period: RecapPeriod, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", mp4File)
        val link = "https://trackme.shvms.in/?utm_campaign=${period.utmCampaign}"
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, link)
            clipData = ClipData.newRawUri(chooserTitle, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val callback = PendingIntent.getBroadcast(
            context,
            SHARE_REQUEST_CODE_RECAP + period.ordinal,
            Intent(context, ExportSharedReceiver::class.java)
                .setAction(ExportSharedReceiver.ACTION)
                .putExtra(ExportSharedReceiver.EXTRA_KIND, "video")
                .putExtra(ExportSharedReceiver.EXTRA_RECAP_PERIOD, period.key),
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0),
        )
        val chooser = Intent.createChooser(send, chooserTitle, callback.intentSender)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(chooser)
    }

    internal fun Context.findHostActivity(): Activity? {
        var ctx: Context = this
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}

internal data class RecapFrameComposerOptionsWrapper(
    val showPlaceNames: Boolean,
    val showCountryLabel: Boolean,
) {
    fun toComposerOptions() = `in`.shvms.trackme.domain.recap.RecapComposerOptions(
        showPlaceNames = showPlaceNames,
        showCountryLabel = showCountryLabel,
    )
}
