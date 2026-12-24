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
import android.view.View
import android.view.ViewGroup
import androidx.core.content.FileProvider
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.GoogleMapOptions
import com.google.android.gms.maps.MapView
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
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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
    private const val SHARE_REQUEST_CODE_RECAP = 4390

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
        val candidates = summaries.mapNotNull { s ->
            if (s.isSample || s.pendingDelete || (s.endTime ?: 0L) <= 0L) return@mapNotNull null
            val distanceKm = (s.distance ?: 0.0) / 1000.0
            if (distanceKm <= 0.0) return@mapNotNull null
            RecapTripCandidate(
                rideId = s.id,
                startTimeMillis = s.startTime,
                distanceKm = distanceKm,
                persona = RideUtils.personaFromStoredName(s.persona),
                points = emptyList(),
            )
        }
        val selection = RecapTripSelector.select(window, candidates)
        if (!selection.isEligible) {
            return@withContext RecapPreparedPeriod(
                window = selection.window,
                selection = selection,
                items = emptyList(),
                totalCities = 0,
                totalCountries = 0,
            )
        }

        val locale = RecapPlaceResolver.localeForAppLanguage(languageCode)
        val dateFmt = SimpleDateFormat("EEE d MMM", locale)
        val items = selection.selected.map { chosen ->
            val c = chosen.candidate
            val points = rideDao.getPointsForRideSync(c.rideId)
            val processed = RecapRouteProcessor.process(points, c.persona)
            val resolved = if (
                processed.coordinates.isNotEmpty() &&
                processed.destinationLat != null &&
                processed.destinationLng != null
            ) {
                placeResolver.resolve(processed.destinationLat, processed.destinationLng, languageCode)
            } else {
                ResolvedRecapPlace(city = null, countryCode = null, countryName = null)
            }
            val shortDate = dateFmt.format(Date(c.startTimeMillis))
            val destLabel = resolved.city ?: shortDate
            val flag = RecapPlaceResolver.flagEmojiForCountryCode(resolved.countryCode)
            RecapItemUi(
                rideId = c.rideId,
                startTimeMillis = c.startTimeMillis,
                distanceKm = c.distanceKm,
                persona = c.persona,
                destinationLabel = destLabel,
                hudLine = "$shortDate · ${strings.personaLabel(c.persona)}",
                dateLabel = shortDate,
                countryCode = resolved.countryCode,
                countryFlag = flag,
                countryName = resolved.countryName.orEmpty(),
                route = processed,
                importanceRank = chosen.importanceRank,
            )
        }
        val cities = items.mapNotNull { it.destinationLabel.takeIf { lbl -> lbl != it.dateLabel } }.toSet().size
        val countries = items.mapNotNull { it.countryCode }.toSet().size
        RecapPreparedPeriod(
            window = selection.window,
            selection = selection,
            items = items,
            totalCities = cities,
            totalCountries = countries,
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
        val totalTrips = activeItems.size + prepared.selection.omittedCount
        val cities = activeItems.mapNotNull { it.destinationLabel.takeIf { l -> l != it.dateLabel } }.toSet().size
        val countries = activeItems.mapNotNull { it.countryCode }.toSet().size
        val outro = buildList {
            add(formatOutroStats(strings, locale, totalTrips, cities, countries))
            val totalOmitted = prepared.selection.omittedCount + plan.countedOnly.size
            if (totalOmitted > 0) {
                add(String.format(locale, strings.recapOutroMoreTrips, totalOmitted))
            }
            val mixSummary = activeItems
                .groupingBy { it.persona }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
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
    ): RecapKeyframes? = keyframes?.takeIf { it.cacheKey == expectedKey }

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
    ): RecapKeyframes? = withContext(Dispatchers.Main) {
        val cacheKey = keyframeCacheKey(period, items)
        if (mapTargetLatLngs(items, items.indices.toList()).isEmpty()) {
            return@withContext buildFallbackKeyframes(items, plan, cacheKey = cacheKey)
        }
        val rootView = activity.window?.decorView as? ViewGroup ?: return@withContext null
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
            val map = withTimeoutOrNull(8_000L) {
                suspendCancellableCoroutine<GoogleMap> { cont ->
                    mapView.getMapAsync { gm -> if (cont.isActive) cont.resume(gm) }
                }
            } ?: return@withContext null

            map.mapType = GoogleMap.MAP_TYPE_NORMAL
            map.uiSettings.setAllGesturesEnabled(false)
            map.uiSettings.isMapToolbarEnabled = false
            map.uiSettings.isCompassEnabled = false
            withTimeoutOrNull(6_000L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    map.setOnMapLoadedCallback { if (cont.isActive) cont.resume(Unit) }
                }
            }

            suspend fun captureShot(indices: List<Int>): RecapKeyframe? {
                ensureActive()
                val allPts = mapTargetLatLngs(items, indices).map { LatLng(it.latitude, it.longitude) }
                if (allPts.isEmpty()) return null
                val boundsBuilder = LatLngBounds.builder()
                allPts.forEach(boundsBuilder::include)
                val idle = CompletableDeferred<Unit>()
                val loaded = CompletableDeferred<Unit>()
                map.setOnCameraIdleListener { idle.complete(Unit) }
                map.setOnMapLoadedCallback { loaded.complete(Unit) }
                if (allPts.size == 1) {
                    map.moveCamera(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder().target(allPts.first()).zoom(13f).tilt(45f).bearing(0f).build()
                        )
                    )
                } else {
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
                withTimeoutOrNull(2_500L) { idle.await() }
                withTimeoutOrNull(2_000L) { loaded.await() }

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
                val bmp = withTimeoutOrNull(3_000L) {
                    suspendCancellableCoroutine<Bitmap?> { cont ->
                        map.snapshot { b -> if (cont.isActive) cont.resume(b) }
                    }
                } ?: return null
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
            val wide = runCatching { captureShot(allIndices) }.getOrNull() ?: fallback.wide
            val perTrip = plan.trips.associate { s ->
                s.tripIndex to (runCatching { captureShot(listOf(s.tripIndex)) }.getOrNull() ?: fallback.perTrip.getValue(s.tripIndex))
            }
            val overviews = plan.overviews.associate { o ->
                val upTo = (0..minOf(o.afterTripIndex + 1, items.lastIndex)).toList()
                o.afterTripIndex to (runCatching { captureShot(upTo) }.getOrNull() ?: fallback.overviews.getValue(o.afterTripIndex))
            }
            val final = runCatching { captureShot(allIndices) }.getOrNull() ?: wide
            RecapKeyframes(wide, perTrip, overviews, final, cacheKey)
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
            return outFile
        } catch (e: CancellationException) {
            outFile.delete()
            throw e
        } catch (t: Throwable) {
            outFile.delete()
            throw t
        }
    }

    fun saveVideoToMovies(context: Context, mp4File: File, period: RecapPeriod): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val resolver = context.contentResolver
        val displayName = "TrackMe_Recap_${period.key}_${System.currentTimeMillis()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/TrackMe")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        var inserted: Uri? = null
        return try {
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
        }
    }

    fun saveVideoToDocument(context: Context, mp4File: File, destination: Uri, period: RecapPeriod): Boolean =
        runCatching {
            context.contentResolver.openOutputStream(destination)?.use { out ->
                mp4File.inputStream().use { input -> input.copyTo(out) }
            } ?: error("Unable to open document output stream")
            AnalyticsManager.trackRecapVideoShared(period.key, "saved")
            true
        }.getOrDefault(false)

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
