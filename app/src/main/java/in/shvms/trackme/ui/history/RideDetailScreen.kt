package `in`.shvms.trackme.ui.history
import `in`.shvms.trackme.ui.achievements.earnedAwardsFor
import `in`.shvms.trackme.ui.achievements.EarnedAwardsCard
import `in`.shvms.trackme.domain.processor.RouteRenderPlan
import `in`.shvms.trackme.data.remote.FeatureFlag
import `in`.shvms.trackme.domain.route.RouteDistanceMarker
import `in`.shvms.trackme.domain.route.RouteMarkerCluster
import `in`.shvms.trackme.domain.route.RunWalkRouteOverlay
import `in`.shvms.trackme.domain.stats.ElevationGainStat
import `in`.shvms.trackme.domain.stats.RideChartReadModel
import `in`.shvms.trackme.domain.stats.RideChartViewport
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.analytics.AnalyticsManager
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.filled.Fullscreen

import `in`.shvms.trackme.ui.components.TrackMeMapAttribution
import `in`.shvms.trackme.ui.components.isLightExportBasemap
import `in`.shvms.trackme.ui.components.rememberMessenger
import `in`.shvms.trackme.ui.components.rememberMapStyle
import `in`.shvms.trackme.ui.components.Stat
import `in`.shvms.trackme.ui.components.StatGrid
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import java.io.FileInputStream
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import `in`.shvms.trackme.R
import `in`.shvms.trackme.BuildConfig
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import `in`.shvms.trackme.theme.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.model.usesPace
import `in`.shvms.trackme.ui.components.icon
import `in`.shvms.trackme.ui.components.moveSafely
import `in`.shvms.trackme.ui.components.captureOffscreenMap
import `in`.shvms.trackme.ui.components.visibleBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude
import `in`.shvms.trackme.domain.export.GPXExporterImpl
import `in`.shvms.trackme.domain.export.NativeSnapshotImageExporterImpl
import `in`.shvms.trackme.domain.export.trimGpsPointsForExport
import `in`.shvms.trackme.domain.export.trimGpsPointsWithOutcome
import `in`.shvms.trackme.ui.home.components.MapLayerHorizontalDrawerButton
import `in`.shvms.trackme.config.AppConfig
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.Dot
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import `in`.shvms.trackme.domain.export.ExportOptions
import `in`.shvms.trackme.domain.export.artifactDeepLink
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.*
import androidx.compose.material.icons.filled.Map
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.log2
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.domain.live.LiveShareInterval
import `in`.shvms.trackme.domain.live.LiveShareIntervals
import `in`.shvms.trackme.domain.processor.rideTrimWindow
import `in`.shvms.trackme.domain.config.PersonaAutoPauseConfig
import `in`.shvms.trackme.domain.processor.RideGaps

// Currently has no callers. Kept, but pinned to the canonical ride-summary precision so it cannot
// reintroduce TASK-109's screen-vs-shared-artifact mismatch the moment someone does call it.
fun formatDistance(meters: Double, imperial: Boolean = false): String {
    if (!imperial && meters < 1000) return String.format("%.0f m", meters)
    return `in`.shvms.trackme.domain.UnitFormatter.rideDistance(meters, imperial)
}

// Camera position covering the route, computable before the map has a size so the
// initial composition never shows the world view at (0,0). The zoom is an estimate
// from the bounds span; onMapLoaded snaps to the exact bounds fit.
internal fun initialRouteCamera(latLngs: List<LatLng>, bounds: LatLngBounds): CameraPosition {
    if (latLngs.size == 1) return CameraPosition.fromLatLngZoom(latLngs.first(), 16f)
    val latSpan = bounds.northeast.latitude - bounds.southwest.latitude
    var lngSpan = bounds.northeast.longitude - bounds.southwest.longitude
    if (lngSpan < 0) lngSpan += 360.0
    val span = maxOf(latSpan, lngSpan, 1e-4)
    val zoom = (log2(360.0 / span) - 0.5).toFloat().coerceIn(2f, 17f)
    return CameraPosition.fromLatLngZoom(bounds.center, zoom)
}

/**
 * TASK-251, shvm: the Ride Detail map let you pan to anywhere on earth, far past any part of the
 * route, so a small window could end up showing empty ocean with no polyline in it.
 *
 * The route bounds were already computed here -- theyframe the map on load -- but nothing kept the
 * camera inside them afterwards, so the very first drag left the ride behind. This pads those
 * bounds and hands them to `MapProperties.latLngBoundsForCameraTarget`, which constrains the camera
 * *target*: the visible area may still overhang the route, which is what makes the edges feel
 * natural, but the centre can never leave.
 *
 * Padding is a fraction of the route's own span rather than a fixed degree amount, because a 300 m
 * loop and a 300 km tour need very different slack and a constant would be wrong for one of them.
 */
internal fun routeCameraBounds(bounds: LatLngBounds, paddingFraction: Double = 0.35): LatLngBounds {
    val latSpan = bounds.northeast.latitude - bounds.southwest.latitude
    var lngSpan = bounds.northeast.longitude - bounds.southwest.longitude
    if (lngSpan < 0) lngSpan += 360.0

    // A stationary ride has no span to pad. The floor gives it a small workable box instead of a
    // degenerate one the map would reject.
    val latPad = maxOf(latSpan * paddingFraction, 0.002)
    val lngPad = maxOf(lngSpan * paddingFraction, 0.002)

    val south = (bounds.southwest.latitude - latPad).coerceAtLeast(-85.0)
    val north = (bounds.northeast.latitude + latPad).coerceAtMost(85.0)
    val west = bounds.southwest.longitude - lngPad
    val east = bounds.northeast.longitude + lngPad

    // A route wide enough that padding would wrap the globe is better left unconstrained in
    // longitude than given a box that crosses the antimeridian the wrong way.
    if (east - west >= 360.0) {
        return LatLngBounds(LatLng(south, -180.0), LatLng(north, 180.0))
    }
    return LatLngBounds(
        LatLng(south, normalizeLongitude(west)),
        LatLng(north, normalizeLongitude(east)),
    )
}

/**
 * The furthest out the camera may zoom: roughly the whole padded route and no more.
 *
 * Without this the bounds alone are not enough -- the camera target stays put while the viewport
 * zooms out around it, which is exactly how a 5 km ride ends up as a dot on a continent.
 */
internal fun minZoomForRoute(bounds: LatLngBounds): Float {
    val latSpan = bounds.northeast.latitude - bounds.southwest.latitude
    var lngSpan = bounds.northeast.longitude - bounds.southwest.longitude
    if (lngSpan < 0) lngSpan += 360.0
    val span = maxOf(latSpan, lngSpan, 1e-4)
    // One stop looser than the fit, so the rider keeps a little room to pull back and see the whole
    // shape with context. Tighter than this reads as the map fighting the gesture.
    return (log2(360.0 / span) - 1.5).toFloat().coerceIn(2f, 16f)
}

internal fun normalizeLongitude(degrees: Double): Double {
    var d = degrees
    while (d > 180.0) d -= 360.0
    while (d < -180.0) d += 360.0
    return d
}

fun vectorToBitmap(context: android.content.Context, id: Int, color: Int): BitmapDescriptor {
    val vectorDrawable = ContextCompat.getDrawable(context, id)!!
    val bitmap = android.graphics.Bitmap.createBitmap(
        vectorDrawable.intrinsicWidth * 2,
        vectorDrawable.intrinsicHeight * 2,
        android.graphics.Bitmap.Config.ARGB_8888
    )
    val canvas = android.graphics.Canvas(bitmap)
    vectorDrawable.setBounds(0, 0, canvas.width, canvas.height)
    androidx.core.graphics.drawable.DrawableCompat.setTint(vectorDrawable, color)
    vectorDrawable.draw(canvas)
    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/** How close a recorded pause must be to the (possibly trimmed) route to be drawn on it. */
private const val PAUSE_MARKER_ON_ROUTE_METERS = 10f

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun RideDetailScreen(
    rideId: Long,
    viewModel: RideDetailViewModel = viewModel(),
    navController: NavController? = null,
    autoOpenExport: Boolean = false,
    onWorldBack: (() -> Unit)? = null,
) {
    val strings = LocalAppStrings.current
    val rideWithPoints by viewModel.rideWithPoints.collectAsState()
    val loadState by viewModel.loadState.collectAsState()
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val mapStyle = rememberMapStyle()
    val app = context.applicationContext as `in`.shvms.trackme.TrackMeApp
    val unitSystem by app.preferencesManager.unitSystem.collectAsState()
    val imperial = unitSystem == "imperial"
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = `in`.shvms.trackme.LocalSnackbarHostState.current

    var previewMapInstance by remember { mutableStateOf<com.google.android.gms.maps.GoogleMap?>(null) }
    var pendingGpxFile by remember { mutableStateOf<java.io.File?>(null) }
    var pendingGalleryFile by remember { mutableStateOf<java.io.File?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(autoOpenExport) }
    var exportFailure by remember { mutableStateOf<ExportPreviewFailure?>(null) }
    var exportInProgress by remember { mutableStateOf(false) }

    val gpxSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri ->
        val sourceFile = pendingGpxFile
        pendingGpxFile = null
        if (uri != null && sourceFile != null) {
            coroutineScope.launch(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        sourceFile.inputStream().use { input -> input.copyTo(output) }
                    } ?: error("Unable to open destination")
                }.onSuccess {
                    // No withContext needed: show() is non-suspending and dispatches onto the
                    // app-level composition scope itself.
                    messenger.show("Saved successfully")
                }.onFailure { error ->
                    messenger.show("Error saving GPX: ${error.message}")
                }
            }
        }
    }

    val gallerySaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val sourceFile = pendingGalleryFile
        pendingGalleryFile = null
        if (uri == null) {
            exportInProgress = false
        } else if (sourceFile == null) {
            exportInProgress = false
            exportFailure = ExportPreviewFailure.Save
        } else {
            coroutineScope.launch(Dispatchers.IO) {
                val saved = saveImageToDocument(context, sourceFile, uri)
                withContext(Dispatchers.Main) {
                    exportInProgress = false
                    if (saved) {
                        messenger.show("Saved to gallery")
                        showExportDialog = false
                    } else {
                        exportFailure = ExportPreviewFailure.Save
                    }
                }
            }
        }
    }

    var mapInstance by remember { mutableStateOf<com.google.android.gms.maps.GoogleMap?>(null) }

    val exportCanRender = remember(rideWithPoints?.points) {
        rideWithPoints?.points.orEmpty().size >= 2
    }
    val routeHiddenWhenTrimmed = remember(rideWithPoints?.points) {
        trimGpsPointsWithOutcome(rideWithPoints?.points.orEmpty(), AppConfig.PRIVACY_TRIM_METERS).hiddenTooShortToTrim
    }

    LaunchedEffect(rideId) {
        viewModel.loadRide(rideId)
    }

    LaunchedEffect(Unit) {
        viewModel.uiEvent.collect { event ->
            when (event) {
                is RideDetailViewModel.UiEvent.NavigateBack -> {
                    messenger.show("Ride deleted")
                    navController?.popBackStack()
                }
                is RideDetailViewModel.UiEvent.ShowError -> {
                    messenger.show(event.message)
                }
                // SCOPE_1.7.3 §0 contract 6: three outcomes, not two. Only a genuine rejection is
                // an error; a queued delete is told plainly rather than dressed up as either.
                is RideDetailViewModel.UiEvent.DeleteRejected -> {
                    android.widget.Toast.makeText(
                        context, strings.rideDeleteFailed, android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                is RideDetailViewModel.UiEvent.DeleteQueuedOffline -> {
                    android.widget.Toast.makeText(
                        context, strings.rideDeleteQueuedOffline, android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val pauseCircleIcon = remember { ExportMarkers.pause(ExportMarkerStyle.StartFinish, 64) }
    val startCircleIcon = remember { ExportMarkers.start(ExportMarkerStyle.StartFinish, 64) }
    val finishCircleIcon = remember { ExportMarkers.finish(ExportMarkerStyle.StartFinish, 64) }

    Scaffold(
        topBar = {
            var isEditing by remember { mutableStateOf(false) }
            val displayTitle = remember(rideWithPoints) {
                val ride = rideWithPoints?.ride
                if (ride == null) "Ride Details"
                else {
                    var t = ride.title ?: "Ride Details"
                    val persona = `in`.shvms.trackme.utils.RideUtils.personaFromStoredName(ride.persona)
                    if (`in`.shvms.trackme.utils.RideUtils.isGeneratedTitle(t, ride.startTime, persona)) {
                        val maxKmh = (ride.postRideCalculation?.maxSpeed ?: 0f) * 3.6f
                        t = `in`.shvms.trackme.utils.RideUtils.getDefaultTitle(ride.startTime, persona, maxKmh)
                    }
                    t
                }
            }
            var editedTitle by remember(displayTitle) { mutableStateOf(displayTitle) }

            TopAppBar(
                navigationIcon = { onWorldBack?.let { `in`.shvms.trackme.WorldBackButton(it) } },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isEditing) {
                            TextField(
                                value = editedTitle,
                                onValueChange = { editedTitle = it },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        } else {
                            Text(
                                displayTitle,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (rideWithPoints?.ride?.isSample == true) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                shape = RoundedCornerShape(50),
                            ) {
                                Text(
                                    strings.sampleRideBadge,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (isEditing) {
                        TextButton(onClick = {
                            isEditing = false
                            if (editedTitle.isNotBlank()) {
                                viewModel.updateTitle(rideId, editedTitle)
                            }
                        }) {
                            Text(strings.done)
                        }
                    } else if (rideId >= 0) {
                        TextButton(onClick = { isEditing = true }) {
                            Icon(Icons.Default.Edit, contentDescription = strings.edit, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(strings.edit)
                        }
                    }
                }
            )
        },
    ) { padding ->
        if (rideWithPoints == null) {
            if (loadState == RideLoadState.NOT_FOUND) {
                // The ride no longer exists (e.g. a synced ride was cleared on sign-out). Return
                // to the list instead of showing an endless spinner.
                LaunchedEffect(Unit) { navController?.popBackStack() }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else {
            val allPoints = rideWithPoints!!.points
            val ride = rideWithPoints!!.ride

            // TASK-253, shvm: hide the stationary head and tail a rider did not mean to record.
            //
            // A display window, not an edit. Nothing is stored and nothing is deleted, so there is
            // no undo to build -- `showFullRecording` simply stops applying it. The stats are
            // deliberately untouched and are already right: `dashboardActiveDurationFromPoints`
            // excludes paused points, so a forgotten half hour was never in "Duration". It is in
            // "Total", correctly, because the ride really did span that wall time.
            // TASK-257: the persona drives both the trim's pause speed and the gap rule's ceiling.
            val ridePersona = remember(ride.persona) {
                runCatching { RidePersona.valueOf(ride.persona) }.getOrDefault(RidePersona.AUTO)
            }
            val trimPauseSpeedMps = remember(ridePersona) {
                PersonaAutoPauseConfig.getThresholdsForPersona(ridePersona).pauseSpeedMps
            }
            val trim = remember(allPoints, trimPauseSpeedMps) {
                rideTrimWindow(allPoints, trimPauseSpeedMps)
            }
            var showFullRecording by rememberSaveable(rideId) { mutableStateOf(false) }
            val points = remember(allPoints, trim, showFullRecording) {
                if (showFullRecording || !trim.isTrimmed) allPoints
                else allPoints.subList(trim.startIndex, trim.endIndex + 1)
            }
            val scrubIndexState = rememberSaveable(rideId) { mutableStateOf<Int?>(null) }
            val appContext = LocalContext.current.applicationContext as? TrackMeApp
            val flagsMap by appContext?.featureFlagsManager?.flags
                ?.collectAsState(initial = appContext.featureFlagsManager.flags.value)
                ?: remember { mutableStateOf(emptyMap()) }
            val rideInspectionEnabled = flagsMap[FeatureFlag.RX_RIDE_INSPECTION] == true
            val routeMarkersEnabled = flagsMap[FeatureFlag.RX_ROUTE_MARKERS] == true
            val pathMatchingEnabled = flagsMap[FeatureFlag.RX_PATH_MATCHING] == true
            val achievementsEnabled = flagsMap[FeatureFlag.RX_ACHIEVEMENTS] == true
            val fastestSplitsEnabled = flagsMap[FeatureFlag.RX_FASTEST_SPLITS] == true
            val earnedAwards = remember(ride, allPoints, achievementsEnabled, fastestSplitsEnabled) {
                earnedAwardsFor(ride, allPoints, achievementsEnabled, fastestSplitsEnabled)
            }
            var activePassCluster by remember { mutableStateOf<RouteMarkerCluster?>(null) }
            var chartViewport by remember(rideId) { mutableStateOf(RideChartViewport.FULL) }
            var showAutoPauses by rememberSaveable(rideId) { mutableStateOf(true) }
            var expandedInspect by rememberSaveable(rideId) { mutableStateOf(false) }
            val syncChartReadModel = remember(points, ride.startTime, rideInspectionEnabled) {
                if (rideInspectionEnabled && points.size <= 512) {
                    RideChartReadModel.fromEntities(points, rideStartMillis = ride.startTime)
                } else {
                    null
                }
            }
            val asyncChartReadModel by produceState<RideChartReadModel?>(
                initialValue = null,
                key1 = points,
                key2 = ride.startTime,
                key3 = rideInspectionEnabled,
            ) {
                value = if (rideInspectionEnabled && points.size > 512) {
                    withContext(Dispatchers.Default) {
                        // Warm the hidden-auto-pause axis too, so the toggle never builds on the UI thread.
                        RideChartReadModel.fromEntities(points, rideStartMillis = ride.startTime)
                            .also { it.forAutoPauses(show = false) }
                    }
                } else {
                    null
                }
            }
            val baseChartReadModel = syncChartReadModel ?: asyncChartReadModel ?: RideChartReadModel.empty()
            // "Show auto-pauses" off gives auto strips no width, so the axis itself changes.
            val chartReadModel = remember(baseChartReadModel, showAutoPauses) {
                baseChartReadModel.forAutoPauses(showAutoPauses)
            }
            // TASK-444: the whole recording, like the elevation gain it qualifies; null until read.
            val rideHasAltitudeData = remember(allPoints) {
                allPoints.takeIf { it.isNotEmpty() }?.let { pts ->
                    ElevationGainStat.hasAltitudeData(pts.asSequence().map { it.altitude })
                }
            }
            
            val chartUsesPace = ridePersona.usesPace
            // TASK-419 perf: range calculation sorts all N samples (O(N log N));
            // memoize once per (points, chartUsesPace, imperial) so chart scrubbing never re-sorts on UI thread.
            val (minSpeed, maxSpeed) = remember(points, chartUsesPace, imperial) {
                val speeds = points.map { effortValue(it.speed, chartUsesPace, imperial) }
                // Range from the middle 90% of the series, not from its extremes.
                //
                // Pace is 1/speed, so it is violently asymmetric at the slow end: a sample at
                // walking speed is 15 min/km and one at a crawl is 55, while the fast end can
                // only ever reach zero. Ranging on min and max therefore lets a handful of
                // near-stationary samples own most of the axis and squashes the ride into a
                // band at the bottom. Filtering only the clamped ceiling was not enough --
                // the samples just below it do the same damage.
                //
                // Percentiles are the standard answer and cost nothing here; values outside
                // the range are clamped to the edges when drawn, so nothing is hidden.
                val sorted = speeds.ifEmpty { listOf(0f) }.sorted()
                val loIndex = ((sorted.size - 1) * 0.05f).toInt().coerceIn(0, sorted.size - 1)
                val hiIndex = ((sorted.size - 1) * 0.95f).toInt().coerceIn(0, sorted.size - 1)
                val rawMinSpeed = sorted.getOrElse(loIndex) { 0f }
                val rawMaxSpeed = sorted.getOrElse(hiIndex) { rawMinSpeed + 1f }
                val speedRange = if (rawMaxSpeed > rawMinSpeed) rawMaxSpeed - rawMinSpeed else 1f
                (rawMinSpeed - speedRange * 0.1f) to (rawMaxSpeed + speedRange * 0.1f)
            }

            val (minAlt, maxAlt) = remember(points) {
                var rawMinAlt = Float.POSITIVE_INFINITY
                var rawMaxAlt = Float.NEGATIVE_INFINITY
                for (pt in points) {
                    val alt = pt.altitude.toFloat()
                    if (alt < rawMinAlt) rawMinAlt = alt
                    if (alt > rawMaxAlt) rawMaxAlt = alt
                }
                if (!rawMinAlt.isFinite() || !rawMaxAlt.isFinite()) {
                    rawMinAlt = 0f
                    rawMaxAlt = 0f
                }
                val altRange = if (rawMaxAlt > rawMinAlt) rawMaxAlt - rawMinAlt else 1f
                (rawMinAlt - altRange * 0.1f) to (rawMaxAlt + altRange * 0.1f)
            }

            val cumulativeDistances = remember(points) {
                val distances = FloatArray(points.size)
                val segment = FloatArray(1)
                var totalDist = 0f
                for (i in 1 until points.size) {
                    val prev = points[i - 1]
                    val curr = points[i]
                    if (!curr.isPaused) {
                        android.location.Location.distanceBetween(prev.latitude, prev.longitude, curr.latitude, curr.longitude, segment)
                        if (segment[0] >= 3.5f) {
                            totalDist += segment[0]
                        }
                    }
                    distances[i] = totalDist
                }
                distances
            }

            val chartLiveIntervals = remember(
                ride.liveShareIntervalsJson,
                ride.isBroadcasted,
                ride.startTime,
                ride.endTime,
                points.lastOrNull()?.timestamp,
            ) {
                val parsed = LiveShareIntervals.parse(ride.liveShareIntervalsJson)
                if (parsed.isNotEmpty()) {
                    parsed
                } else if (ride.isBroadcasted) {
                    val fallbackEnd = (ride.endTime ?: points.lastOrNull()?.timestamp ?: ride.startTime)
                        .coerceAtLeast(ride.startTime + 1L)
                    listOf(LiveShareInterval(ride.startTime, fallbackEnd))
                } else {
                    emptyList()
                }
            }

            val authoritativeDistKm = ((ride.postRideCalculation?.distance ?: 0.0) / 1000.0).toFloat()
            val lastCumDist = cumulativeDistances.lastOrNull()?.takeIf { it > 0.01f } ?: 1f
            val distAtIndex: (Int) -> String = remember(points, cumulativeDistances, authoritativeDistKm, lastCumDist, imperial) {
                { idx ->
                    val km = if (points[idx].cumulativeDistanceMeters != null) {
                        (points[idx].cumulativeDistanceMeters!! / 1000.0).toFloat()
                    } else if (idx == points.size - 1) {
                        authoritativeDistKm
                    } else {
                        (cumulativeDistances[idx] / lastCumDist) * authoritativeDistKm
                    }
                    `in`.shvms.trackme.domain.UnitFormatter.rideDistance(km * 1000.0, imperial)
                }
            }

            var columnScrollEnabled by remember { mutableStateOf(true) }
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(scrollState, enabled = columnScrollEnabled)
            ) {
                RideSummaryCard(ride = ride, imperial = imperial, strings = strings, hasAltitudeData = rideHasAltitudeData)
                if (earnedAwards.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    EarnedAwardsCard(
                        awards = earnedAwards,
                        persona = runCatching { RidePersona.valueOf(ride.persona) }.getOrDefault(RidePersona.AUTO),
                        imperial = imperial,
                        strings = strings,
                    )
                }
                if (points.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { showExportDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = strings.shareCardAndVideo,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    val isTouched: Boolean = event.changes.any { change -> change.pressed }
                                    if (isTouched) {
                                        columnScrollEnabled = false
                                    } else {
                                        columnScrollEnabled = true
                                    }
                                }
                            }
                        }
                ) {
                    if (points.isNotEmpty()) {
                        val latLngs = remember(points) {
                            points.map { LatLng(it.presentationLatitude, it.presentationLongitude) }
                        }
                        val bounds = remember(latLngs) {
                            val builder = LatLngBounds.Builder()
                            latLngs.forEach { builder.include(it) }
                            builder.build()
                        }
                        
                        val cameraPositionState = rememberCameraPositionState {
                            position = initialRouteCamera(latLngs, bounds)
                        }
                        var isMapLoaded by remember { mutableStateOf(false) }
                        var compactMapSize by remember { mutableStateOf(IntSize.Zero) }

                        val pointerBitmap = remember {
                            val size = 40
                            val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                            val canvas = android.graphics.Canvas(bitmap)
                            val paint = android.graphics.Paint().apply {
                                isAntiAlias = true
                                color = android.graphics.Color.parseColor("#2196F3")
                                style = android.graphics.Paint.Style.FILL
                            }
                            canvas.drawCircle(size / 2f, size / 2f, size / 2f - 4f, paint)
                            paint.color = android.graphics.Color.WHITE
                            paint.style = android.graphics.Paint.Style.STROKE
                            paint.strokeWidth = 4f
                            canvas.drawCircle(size / 2f, size / 2f, size / 2f - 4f, paint)
                            bitmap
                        }

                        val finishFlagIcon = remember {
                            try {
                                val size = 64
                                val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                                val canvas = android.graphics.Canvas(bitmap)
                                val paint = android.graphics.Paint().apply {
                                    isAntiAlias = true
                                    style = android.graphics.Paint.Style.FILL
                                }
                                paint.color = android.graphics.Color.BLACK
                                canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
                                paint.color = android.graphics.Color.WHITE
                                canvas.drawCircle(size / 2f, size / 2f, size / 2f - 5f, paint)
                                paint.color = android.graphics.Color.BLACK
                                val cs = 14f
                                val cx = size / 2f
                                val cy = size / 2f
                                canvas.drawRect(cx - cs, cy - cs, cx, cy, paint)
                                canvas.drawRect(cx, cy, cx + cs, cy + cs, paint)
                                BitmapDescriptorFactory.fromBitmap(bitmap)
                            } catch (e: Exception) {
                                null
                            }
                        }


                        var mapType by remember { mutableStateOf(MapType.NORMAL) }
                        var isTrafficEnabled by remember { mutableStateOf(false) }

                        if (!isMapLoaded) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            )
                        }
                        GoogleMap(
                            modifier = Modifier
                                .fillMaxSize()
                                .onSizeChanged { compactMapSize = it }
                                .alpha(if (isMapLoaded) 1f else 0f),
                            cameraPositionState = cameraPositionState,
                            // TASK-251: fence the camera to the route. The bounds constrain the
                            // target and the min zoom stops the viewport pulling back around it;
                            // rotation, tilt and zoom-in are untouched, which is the part shvm
                            // liked.
                            properties = MapProperties(
                                mapType = mapType,
                                isTrafficEnabled = isTrafficEnabled,
                                mapStyleOptions = mapStyle,
                                latLngBoundsForCameraTarget = remember(bounds) { routeCameraBounds(bounds) },
                                minZoomPreference = remember(bounds) { minZoomForRoute(bounds) },
                            ),
                            uiSettings = MapUiSettings(zoomControlsEnabled = false),
                            onMapLoaded = {
                                if (latLngs.size > 1) {
                                    cameraPositionState.moveSafely { CameraUpdateFactory.newLatLngBounds(bounds, 100) }
                                }
                                isMapLoaded = true
                            }
                        ) {
                            MapEffect { map ->
                                mapInstance = map
                            }
                            // TASK-257, shvm: a solid line asserts "this is where you went". Across
                            // an unrecorded stretch -- a manual pause, a tunnel -- it asserts a route
                            // nobody rode, straight through buildings. Recorded runs stay solid; the
                            // joins between them are dotted, which reads as "we do not know" rather
                            // than as a road.
                            val renderPlan = remember(points, ridePersona) {
                                RouteRenderPlan.build(points, ridePersona)
                            }
                            val density = LocalDensity.current.density
                            val showRunWalkOverlay = routeMarkersEnabled && RunWalkRouteOverlay.isEligible(ridePersona)
                            val isZoomedIn by remember(cameraPositionState, showRunWalkOverlay) {
                                derivedStateOf { showRunWalkOverlay && cameraPositionState.position.zoom >= 15.0f }
                            }
                            val runStrokeWidth = remember(ridePersona, isZoomedIn, density, showRunWalkOverlay) {
                                RunWalkRouteOverlay.strokeWidthPx(
                                    if (showRunWalkOverlay) ridePersona else RidePersona.CAR_DRIVE,
                                    isZoomedIn,
                                    density,
                                )
                            }
                            val authoritativeTotalDist = ride.postRideCalculation?.distance
                            val candidateClusters = remember(points, imperial, showRunWalkOverlay, isZoomedIn, authoritativeTotalDist) {
                                if (!showRunWalkOverlay) {
                                    emptyList()
                                } else {
                                    val markers = RunWalkRouteOverlay.buildDistanceMarkers(
                                        RunWalkRouteOverlay.fromEntities(points),
                                        imperial = imperial,
                                        authoritativeTotalDistanceMeters = authoritativeTotalDist,
                                    )
                                    RunWalkRouteOverlay.clusterMarkers(markers, overviewScale = !isZoomedIn)
                                }
                            }
                            val distanceClusters = rememberSpacedInspectionMarkers(
                                cameraPositionState, compactMapSize, candidateClusters, isMapLoaded
                            )
                            renderPlan.solidRuns.forEach { run ->
                                if (run.size >= 2) {
                                    val runLatLngs = remember(run, showRunWalkOverlay, ridePersona, pathMatchingEnabled) {
                                        val displayRun = if (showRunWalkOverlay) {
                                            val dejittered = RunWalkRouteOverlay.dejitterDisplayCoordinates(run)
                                            RunWalkRouteOverlay.resolveDisplayPath(dejittered, ridePersona, pathMatchingEnabled)
                                        } else {
                                            run
                                        }
                                        displayRun.map { LatLng(it.latitude, it.longitude) }
                                    }
                                    Polyline(
                                        points = runLatLngs,
                                        color = TrackMeBlueDark,
                                        width = runStrokeWidth
                                    )
                                }
                            }
                            val clusterMarkerLookup = remember(distanceClusters) {
                                buildMap<Int, Pair<RouteMarkerCluster, RouteDistanceMarker>> {
                                    for (cluster in distanceClusters) {
                                        for (marker in cluster.markers) {
                                            put(marker.rawIndex, cluster to marker)
                                        }
                                    }
                                }
                            }
                            val mapScrubIcon = remember(pointerBitmap) {
                                try {
                                    BitmapDescriptorFactory.fromBitmap(pointerBitmap)
                                } catch (e: Exception) {
                                    null
                                }
                            }
                            distanceClusters.forEach { cluster ->
                                val markerPos = remember(cluster.latitude, cluster.longitude) {
                                    LatLng(cluster.latitude, cluster.longitude)
                                }
                                val shieldIcon = remember(cluster.label, density) {
                                    createDistanceShieldBitmap(cluster.label, highlighted = false, density = density)
                                }
                                Marker(
                                    state = remember(markerPos) { MarkerState(position = markerPos) },
                                    title = cluster.label,
                                    icon = shieldIcon,
                                    anchor = androidx.compose.ui.geometry.Offset(0.5f, 1f),
                                    onClick = {
                                        if (cluster.isMultiPass) {
                                            activePassCluster = cluster
                                        } else {
                                            scrubIndexState.value = cluster.markers.first().rawIndex.coerceIn(points.indices)
                                        }
                                        true
                                    },
                                )
                            }
                            renderPlan.dottedJoins.forEach { join ->
                                val joinLatLngs = remember(join) { join.map { LatLng(it.latitude, it.longitude) } }
                                Polyline(
                                    points = joinLatLngs,
                                    color = TrackMeBlueDark.copy(alpha = 0.55f),
                                    width = 8f,
                                    pattern = listOf(Dot(), Gap(14f)),
                                )
                            }



                            renderPlan.pauseMarkers.forEach { location ->
                                val pausePos = remember(location.latitude, location.longitude) {
                                    LatLng(location.latitude, location.longitude)
                                }
                                Marker(
                                    state = remember(pausePos) { MarkerState(position = pausePos) },
                                    title = strings.statusPaused,
                                    snippet = "${strings.speed}: ${`in`.shvms.trackme.domain.UnitFormatter.speed(0.0, imperial)}",
                                    icon = pauseCircleIcon,
                                    anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
                                )
                            }

                            Marker(
                                state = remember(latLngs.last()) { MarkerState(position = latLngs.last()) },
                                title = strings.mapFinish,
                                snippet = strings.whenRideEnds,
                                icon = finishFlagIcon,
                                anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
                            )

                            RideMapScrubOverlays(
                                points = points,
                                scrubIndexState = scrubIndexState,
                                suspendUpdates = expandedInspect,
                                clusterMarkerLookup = clusterMarkerLookup,
                                density = density,
                                scrubIcon = mapScrubIcon,
                                imperial = imperial,
                                strings = strings,
                                onSelectCluster = { cluster ->
                                    if (cluster.isMultiPass) {
                                        activePassCluster = cluster
                                    } else {
                                        scrubIndexState.value = cluster.markers.first().rawIndex.coerceIn(points.indices)
                                    }
                                },
                            )
                        }

                        TrackMeMapAttribution(
                            modifier = Modifier.align(Alignment.BottomStart),
                            onLightMap = isLightExportBasemap(mapType, darkTheme = mapStyle != null),
                        )

                        Box(modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 12.dp)) {
                            MapLayerHorizontalDrawerButton(
                                currentMapType = mapType,
                                onMapTypeSelected = { mapType = it },
                                isTrafficEnabled = isTrafficEnabled,
                                onTrafficToggle = { isTrafficEnabled = !isTrafficEnabled }
                            )
                        }

                        if (rideInspectionEnabled) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                                shadowElevation = 3.dp,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                            ) {
                                IconButton(
                                    onClick = {
                                        AnalyticsManager.trackRideDetailExpanded("map")
                                        expandedInspect = true
                                    },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(Icons.Default.Fullscreen, contentDescription = strings.expandMap)
                                }
                            }
                        }

                        if (activePassCluster != null) {
                            RoutePassPickerDialog(
                                cluster = activePassCluster!!,
                                rideStartMillis = ride.startTime,
                                imperial = imperial,
                                strings = strings,
                                onSelectRawIndex = { selectedIdx ->
                                    scrubIndexState.value = selectedIdx.coerceIn(points.indices)
                                },
                                onDismiss = { activePassCluster = null },
                            )
                        }

                        if (expandedInspect && rideInspectionEnabled) {
                            val expandedRenderPlan = remember(points, ridePersona) {
                                RouteRenderPlan.build(points, ridePersona)
                            }
                            val expandedScrubIcon = remember(pointerBitmap) {
                                try {
                                    BitmapDescriptorFactory.fromBitmap(pointerBitmap)
                                } catch (e: Exception) {
                                    null
                                }
                            }
                            SplitRideInspectionDialog(
                                points = points,
                                bounds = bounds,
                                initialCameraPosition = cameraPositionState.position,
                                renderPlan = expandedRenderPlan,
                                mapStyle = mapStyle,
                                initialMapType = mapType,
                                initialTrafficEnabled = isTrafficEnabled,
                                pauseCircleIcon = pauseCircleIcon,
                                finishFlagIcon = finishFlagIcon,
                                scrubIcon = expandedScrubIcon,
                                scrubIndexState = scrubIndexState,
                                imperial = imperial,
                                strings = strings,
                                onDismissWithCamera = { returnedCamera ->
                                    expandedInspect = false
                                    cameraPositionState.moveSafely { CameraUpdateFactory.newCameraPosition(returnedCamera) }
                                },
                                showRunWalkOverlay = routeMarkersEnabled && RunWalkRouteOverlay.isEligible(ridePersona),
                                ridePersona = ridePersona,
                                pathMatchingEnabled = pathMatchingEnabled,
                                authoritativeTotalDistanceMeters = ride.postRideCalculation?.distance,
                                rideStartMillis = ride.startTime,
                                onSelectScrubIndex = { index ->
                                    scrubIndexState.value = index
                                    val selected = chartReadModel.fractionForRawIndex(index)
                                    if (selected !in chartViewport.startFraction..chartViewport.endFraction) {
                                        val center = (chartViewport.startFraction + chartViewport.endFraction) / 2f
                                        chartViewport = chartViewport.panBy(selected - center)
                                    }
                                },
                                onResetChart = { chartViewport = RideChartViewport.FULL },
                            ) { finishScrub, resetMap ->
                                RideSplitChartPanel(
                                    points = points,
                                    readModel = chartReadModel,
                                    viewport = chartViewport,
                                    onViewportChange = { chartViewport = it },
                                    showAutoPauses = showAutoPauses,
                                    onToggleAutoPauses = {
                                        showAutoPauses = !showAutoPauses
                                        AnalyticsManager.trackAutoPauseToggled(showAutoPauses)
                                    },
                                    usesPace = chartUsesPace,
                                    minSpeed = minSpeed,
                                    maxSpeed = maxSpeed,
                                    minAlt = minAlt,
                                    maxAlt = maxAlt,
                                    scrubIndexState = scrubIndexState,
                                    onScrub = { scrubIndexState.value = it },
                                    onScrubFinished = finishScrub,
                                    onFullRide = {
                                        chartViewport = RideChartViewport.FULL
                                        resetMap()
                                    },
                                    distanceTextAt = distAtIndex,
                                    imperial = imperial,
                                    liveShareIntervals = chartLiveIntervals,
                                    strings = strings,
                                )
                            }
                        }
                    } else {
                        Text("No GPS data available", modifier = Modifier.align(Alignment.Center))
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                val chartPersona = remember(ride.persona) {
                    runCatching { RidePersona.valueOf(ride.persona) }.getOrDefault(RidePersona.AUTO)
                }
                val hasChartData = points.size > 1 &&
                    (ride.postRideCalculation?.distance ?: 0.0) >= `in`.shvms.trackme.service.TrackingService.JUNK_RIDE_DISTANCE_METERS

                // Splits are offered only on foot, and are the default there. The line chart
                // answers "what was I doing at this moment", which is what the scrubber is for;
                // splits answer "was I consistent, did I fade", which on foot is usually the
                // question. On wheels a per-kilometre table says little, so the toggle is absent
                // rather than present and pointless.
                val offersSplits = chartPersona.usesPace
                var showSplits by rememberSaveable(offersSplits) { mutableStateOf(offersSplits) }
                val splits = remember(points, imperial, offersSplits) {
                    if (offersSplits) {
                        `in`.shvms.trackme.domain.rideSplits(points, imperial)
                    } else {
                        emptyList()
                    }
                }

                if (hasChartData && offersSplits && splits.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = showSplits,
                            onClick = { showSplits = true },
                            label = { Text(strings.splitsTitle) }
                        )
                        FilterChip(
                            selected = !showSplits,
                            onClick = { showSplits = false },
                            label = { Text(strings.chartTitle) }
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                if (hasChartData && showSplits && splits.isNotEmpty()) {
                    RideSplitsSection(
                        splits = splits,
                        imperial = imperial,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                } else if (hasChartData) {
                    // The effort series is pace on foot and speed on wheels. Plotting km/h for a
                    // walk gives a flat line between 4 and 6 -- a real change in effort is under
                    // two km/h, which is indistinguishable from GPS noise at chart scale, where
                    // the same change is over a minute per kilometre.
                    // TASK-253: the trim announces itself. Quietly dropping part of someone's own
                    // recording would be the same class of problem as deleting it -- they would
                    // have no way to know the chart was not the whole ride, and no way to ask for
                    // it back. One line and one tap, sitting directly above the chart it explains.
                    if (trim.isTrimmed) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = String.format(
                                    Locale.getDefault(),
                                    strings.inactivityHidden,
                                    formatDuration(trim.totalTrimmedMillis),
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { showFullRecording = !showFullRecording }) {
                                Text(
                                    if (showFullRecording) strings.hideInactivity
                                    else strings.showFullRecording
                                )
                            }
                        }
                    }

                    if (rideInspectionEnabled && chartReadModel.isPlottable) {
                        RideInspectionInlineChartHost(
                            points = points,
                            readModel = chartReadModel,
                            viewport = chartViewport,
                            onViewportChange = { chartViewport = it },
                            showAutoPauses = showAutoPauses,
                            onToggleAutoPauses = {
                                showAutoPauses = !showAutoPauses
                                AnalyticsManager.trackAutoPauseToggled(showAutoPauses)
                            },
                            onExpand = {
                                AnalyticsManager.trackRideDetailExpanded("chart")
                                expandedInspect = true
                            },
                            usesPace = chartUsesPace,
                            minSpeed = minSpeed,
                            maxSpeed = maxSpeed,
                            minAlt = minAlt,
                            maxAlt = maxAlt,
                            scrubIndexState = scrubIndexState,
                            suspendUpdates = expandedInspect,
                            onScrub = { scrubIndexState.value = it },
                            distanceTextAt = distAtIndex,
                            imperial = imperial,
                            liveShareIntervals = chartLiveIntervals,
                            strings = strings,
                        )
                    } else {
                        RideLegacyChartHost(
                            points = points,
                            rideStartTime = ride.startTime,
                            usesPace = chartUsesPace,
                            minSpeed = minSpeed,
                            maxSpeed = maxSpeed,
                            minAlt = minAlt,
                            maxAlt = maxAlt,
                            scrubIndexState = scrubIndexState,
                            onScrub = { scrubIndexState.value = it },
                            cumulativeDistances = cumulativeDistances,
                            lastCumDist = lastCumDist,
                            authoritativeDistKm = authoritativeDistKm,
                            imperial = imperial,
                            liveShareIntervals = chartLiveIntervals,
                            strings = strings,
                        )
                    }
                    
                    
                    Spacer(modifier = Modifier.height(16.dp))
                } else if (points.isNotEmpty()) {
                    Text(
                        text = strings.notEnoughGpsDataForChart,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
                


                RecordingDetailsCard(
                    ride = ride,
                    // TASK-253: the full recording. This card is a diagnostic about what the device
                    // captured, so trimming its point count would make it lie about the thing it
                    // exists to report.
                    points = allPoints,
                    strings = strings,
                )
                
                Spacer(modifier = Modifier.height(16.dp))

                // Action Buttons
                if (rideWithPoints != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        if (points.isNotEmpty()) {
                            TextButton(
                                onClick = { showExportDialog = true },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = strings.share, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(strings.share, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }

                            // E9: the replay-video action moved into the shared export preview
                            // (see the ExportPreviewDialog `videoAction` slot below). This row is
                            // deliberately back to three stable-width items — Share / Export GPX /
                            // Delete — so no growing label can squeeze its neighbours.
                            TextButton(
                                onClick = {
                                coroutineScope.launch(Dispatchers.IO) {
                                    try {
                                        val exporter = GPXExporterImpl()
                                        val gpxFile = exporter.export(rideWithPoints!!, context)
                                        val values = android.content.ContentValues().apply {
                                            put(MediaStore.MediaColumns.DISPLAY_NAME, gpxFile.name)
                                            put(MediaStore.MediaColumns.MIME_TYPE, "application/gpx+xml")
                                            put(MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                                        }
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                                            if (uri != null) {
                                                context.contentResolver.openOutputStream(uri)?.use { out ->
                                                    gpxFile.inputStream().use { input -> input.copyTo(out) }
                                                } ?: error("Unable to open Downloads")
                                                messenger.show("Saved to Downloads")
                                            } else {
                                                error("Unable to create Downloads entry")
                                            }
                                        } else {
                                            withContext(Dispatchers.Main) {
                                                pendingGpxFile = gpxFile
                                                gpxSaveLauncher.launch(gpxFile.name)
                                            }
                                        }
                                    } catch (e: Exception) {
                                        messenger.show(strings.exportFailed)
                                    }
                                }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                Icon(Icons.Default.Download, contentDescription = strings.exportGpx, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(strings.exportGpx, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        if (rideId >= 0) TextButton(
                            onClick = { showDeleteDialog = true },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = strings.delete, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(strings.delete, color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                
                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(strings.deleteRide) },
            text = { Text("Are you sure you want to delete this ride? This action cannot be undone and will delete it from cloud if synced.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    viewModel.deleteRide(rideId)
                }) {
                    Text(strings.delete, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(strings.cancel)
                }
            }
        )
    }

    if (showExportDialog) {
        // SCOPE_1.8.9 §9 — the Templates tab for this ride. Rebuilt when the ride changes, which
        // includes its place names arriving, so every preview and thumbnail redraws with them.
        val templateRide = rideWithPoints
        val templatesSupport = remember(templateRide, imperial, strings) {
            templateRide?.let { current ->
                ExportTemplatesSupport(
                    available = ExportTemplateContent.available(current, imperial),
                    render = { choice, canvas, trim, widthPx ->
                        renderTemplate(context, current, choice, canvas, trim, widthPx, strings, imperial)
                    },
                    onPlaceReferenceEnabled = {
                        // Once, and only because the user asked (§7). A cached name is never looked up again.
                        if (current.ride.placeLabelStart == null && current.ride.placeLabelEnd == null) {
                            coroutineScope.launch {
                                val (start, end) = `in`.shvms.trackme.domain.export.template.PlaceLabelResolver(androidGeocoder(context))
                                    .resolve(current.points)
                                if (start != null || end != null) viewModel.savePlaceLabels(current.ride.id, start, end)
                            }
                        }
                    },
                    contentVersion = current.ride.placeLabelStart to current.ride.placeLabelEnd,
                )
            }
        }

        /** Share or save a finished image file — one path for Custom and for every template. */
        suspend fun deliverImage(
            imageFile: java.io.File,
            share: Boolean,
            kind: `in`.shvms.trackme.analytics.ExportArtifactKind,
            rideTitle: String?,
        ) {
            val title = rideTitle?.ifEmpty { "TrackMe Ride" } ?: "TrackMe Ride"
            if (share) {
                withContext(Dispatchers.Main) {
                    runCatching {
                        shareExportedArtifact(
                            context = context,
                            file = imageFile,
                            kind = kind,
                            chooserTitle = strings.shareImage,
                        )
                    }.onSuccess {
                        exportInProgress = false
                        showExportDialog = false
                    }.onFailure {
                        exportInProgress = false
                        exportFailure = ExportPreviewFailure.Save
                    }
                }
            } else if (shouldUseGalleryDocumentPicker()) {
                withContext(Dispatchers.Main) {
                    pendingGalleryFile = imageFile
                    val launched = tryLaunchGalleryDocument {
                        gallerySaveLauncher.launch(galleryImageDisplayName(title))
                    }
                    if (!launched) {
                        pendingGalleryFile = null
                        exportInProgress = false
                        exportFailure = ExportPreviewFailure.Save
                    }
                }
            } else {
                val saved = saveImageToGallery(context, imageFile, title)
                `in`.shvms.trackme.analytics.AnalyticsManager.trackExportSavedToGallery(kind = kind, success = saved)
                withContext(Dispatchers.Main) {
                    exportInProgress = false
                    if (saved) {
                        messenger.show("Saved to gallery")
                        showExportDialog = false
                    } else {
                        exportFailure = ExportPreviewFailure.Save
                    }
                }
            }
        }

        /**
         * A template export: rendered at the canvas's real width by the same function the preview
         * uses — the preview is this picture at a smaller size — then written as PNG, which is what
         * keeps the Sticker transparent all the way to the share sheet and the gallery.
         */
        fun exportTemplate(settings: ExportPreviewSettings, share: Boolean) {
            val ride = templateRide ?: return
            val choice = settings.template
            val canvas = settings.templateCanvas
            val kind = if (choice.id == `in`.shvms.trackme.domain.export.template.ExportTemplateId.STICKER) {
                `in`.shvms.trackme.analytics.ExportArtifactKind.STICKER
            } else {
                `in`.shvms.trackme.analytics.ExportArtifactKind.IMAGE
            }
            exportFailure = null
            exportInProgress = true
            val renderStartedAt = android.os.SystemClock.elapsedRealtime()
            coroutineScope.launch(Dispatchers.Default) {
                runCatching {
                    val bitmap = renderTemplate(context, ride, choice, canvas, settings.privacyTrim, canvas.widthPx, strings, imperial)
                        ?: error("template render returned no bitmap")
                    writeTemplatePng(context, bitmap, ride.ride.id, choice.id).also { bitmap.recycle() }
                }.onSuccess { imageFile ->
                    `in`.shvms.trackme.analytics.AnalyticsManager.trackExportRendered(
                        kind = kind,
                        success = true,
                        durationMillis = android.os.SystemClock.elapsedRealtime() - renderStartedAt,
                        template = choice.id.analyticsValue,
                    )
                    deliverImage(imageFile, share, kind, ride.ride.title)
                }.onFailure { error ->
                    `in`.shvms.trackme.analytics.AnalyticsManager.trackExportRendered(
                        kind = kind,
                        success = false,
                        durationMillis = android.os.SystemClock.elapsedRealtime() - renderStartedAt,
                        failureReason = error::class.simpleName,
                        template = choice.id.analyticsValue,
                    )
                    withContext(Dispatchers.Main) {
                        exportInProgress = false
                        exportFailure = ExportPreviewFailure.Render
                    }
                }
            }
        }

        fun handleExport(settings: ExportPreviewSettings, share: Boolean) {
            if (settings.mode == ExportPreviewMode.Templates) {
                exportTemplate(settings, share)
                return
            }
            val ride = rideWithPoints ?: return
            val routePoints = if (settings.privacyTrim) {
                trimGpsPointsForExport(ride.points, AppConfig.PRIVACY_TRIM_METERS)
            } else {
                ride.points
            }
            if (routePoints.size < 2) {
                exportFailure = ExportPreviewFailure.Render
                return
            }
            exportFailure = null
            exportInProgress = true

            // The framing the user actually composed, as geographic bounds rather than as a zoom
            // level. Zoom is meaningless without a viewport size — the same zoom on a larger
            // surface shows more ground — so carrying bounds is what makes the export reproduce
            // the preview at a different resolution. Rotation and tilt are disabled on the preview
            // map, so bounds describe the framing completely.
            val framing = previewMapInstance?.visibleBounds()
            val (exportWidth, exportHeight) = settings.exportSize
            val markerSize = ExportRenderScale.markerSize(exportWidth)
            val markerStyle = settings.markerStyle
            val artifactLink = artifactDeepLink(ride.ride)
            // TASK-257: `handleExport` has its own `ride`, so the persona is resolved here rather
            // than captured from the composable scope above.
            val exportPersona = runCatching { RidePersona.valueOf(ride.ride.persona) }
                .getOrDefault(RidePersona.AUTO)
            val renderPlan = RouteRenderPlan.build(routePoints, exportPersona)

            captureOffscreenMap(
                context = context,
                widthPx = exportWidth,
                heightPx = exportHeight,
                mapType = settings.mapType,
                configure = { map ->
                    settings.mapStyle(context)?.let { map.setMapStyle(it) }
                    // TASK-271: Consume the shared pure route-render plan.
                    renderPlan.solidRuns.forEach { run ->
                        if (run.size >= 2) {
                            map.addPolyline(
                                com.google.android.gms.maps.model.PolylineOptions()
                                    .addAll(run.map { LatLng(it.latitude, it.longitude) })
                                    .color(TrackMeBlueDark.toArgb())
                                    .width(ExportRenderScale.routeStroke(exportWidth))
                            )
                        }
                    }
                    renderPlan.dottedJoins.forEach { join ->
                        map.addPolyline(
                            com.google.android.gms.maps.model.PolylineOptions()
                                .addAll(join.map { LatLng(it.latitude, it.longitude) })
                                .color(TrackMeBlueDark.copy(alpha = 0.55f).toArgb())
                                .width(ExportRenderScale.routeStroke(exportWidth) * 0.8f)
                                .pattern(listOf(Dot(), Gap(ExportRenderScale.routeStroke(exportWidth) * 1.6f)))
                        )
                    }
                    ExportMarkers.pause(markerStyle, markerSize)?.let { icon ->
                        renderPlan.pauseMarkers.forEach { location ->
                            map.addMarker(
                                com.google.android.gms.maps.model.MarkerOptions()
                                    .position(LatLng(location.latitude, location.longitude)).icon(icon).anchor(0.5f, 0.5f)
                            )
                        }
                    }
                    if (markerStyle.marksStart && routePoints.isNotEmpty()) {
                        val first = routePoints.first()
                        map.addMarker(
                            com.google.android.gms.maps.model.MarkerOptions()
                                .position(LatLng(first.presentationLatitude, first.presentationLongitude))
                                .icon(ExportMarkers.start(markerStyle, markerSize))
                        )
                    }
                    if (markerStyle.marksFinish && routePoints.isNotEmpty()) {
                        val last = routePoints.last()
                        map.addMarker(
                            com.google.android.gms.maps.model.MarkerOptions()
                                .position(LatLng(last.presentationLatitude, last.presentationLongitude))
                                .icon(ExportMarkers.finish(markerStyle, markerSize))
                        )
                    }
                    val target = framing ?: LatLngBounds.Builder()
                        .also { builder -> renderPlan.boundsLimits.forEach { builder.include(LatLng(it.latitude, it.longitude)) } }
                        .build()
                    map.moveCamera(CameraUpdateFactory.newLatLngBounds(target, 0))
                }
            ) { bitmap, _ ->
                if (bitmap == null) {
                    exportInProgress = false
                    exportFailure = ExportPreviewFailure.Render
                    return@captureOffscreenMap
                }
                val renderStartedAt = android.os.SystemClock.elapsedRealtime()
                coroutineScope.launch(Dispatchers.IO) {
                    runCatching {
                        // Built once, here, and handed to both the panel geometry and the exporter.
                        // Deriving it twice is what let the file and the preview disagree (§8.1).
                        val exportDuration = displayExportDuration(ride.ride)
                        val exportOverlayContent = buildOverlayContent(
                            date = java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault())
                                .format(java.util.Date(ride.ride.startTime)),
                            duration = exportDuration ?: strings.unknown,
                            distance = `in`.shvms.trackme.domain.UnitFormatter.rideDistance(
                                ride.ride.postRideCalculation?.distance ?: 0.0,
                                imperial
                            ),
                            showDate = settings.showDate,
                            showDuration = settings.showDuration && exportDuration != null,
                            showDistance = settings.showDistance,
                        )
                        NativeSnapshotImageExporterImpl().export(
                            ride,
                            settings.ratio.first,
                            settings.ratio.second,
                            context,
                            bitmap,
                            ExportOptions(
                                showStats = settings.statsOverlay.isVisible && !exportOverlayContent.isEmpty,
                                statsPanel = settings.statsOverlay.rect(exportOverlayContent)?.let { panel ->
                                    `in`.shvms.trackme.domain.export.StatsPanelRect(
                                        left = panel.left,
                                        top = panel.top,
                                        right = panel.right,
                                        bottom = panel.bottom,
                                        cornerFraction = panel.inset,
                                        alignEnd = settings.statsOverlay.alignsTextEnd,
                                        stackFigures = settings.statsOverlay.stacksFigures,
                                    )
                                },
                                // The exporter renders these verbatim rather than re-deriving them,
                                // so the file cannot say something the preview did not — §8.3.
                                overlayFigures = exportOverlayContent.figures,
                                isDarkTheme = settings.darkTheme,
                                showDistance = settings.showDistance,
                                showDuration = settings.showDuration,
                                showDate = settings.showDate,
                                routePoints = routePoints,
                                deepLink = artifactLink,
                            )
                        )
                    }.onSuccess { imageFile ->
                        `in`.shvms.trackme.analytics.AnalyticsManager.trackExportRendered(
                            kind = `in`.shvms.trackme.analytics.ExportArtifactKind.IMAGE,
                            success = true,
                            durationMillis = android.os.SystemClock.elapsedRealtime() - renderStartedAt,
                        )
                        deliverImage(imageFile, share, `in`.shvms.trackme.analytics.ExportArtifactKind.IMAGE, ride.ride.title)
                    }.onFailure { error ->
                        `in`.shvms.trackme.analytics.AnalyticsManager.trackExportRendered(
                            kind = `in`.shvms.trackme.analytics.ExportArtifactKind.IMAGE,
                            success = false,
                            durationMillis = android.os.SystemClock.elapsedRealtime() - renderStartedAt,
                            failureReason = error::class.simpleName,
                        )
                        withContext(Dispatchers.Main) {
                            exportInProgress = false
                            exportFailure = ExportPreviewFailure.Render
                        }
                    }
                }
            } ?: run {
                exportInProgress = false
                exportFailure = ExportPreviewFailure.Render
            }
        }

        // E9: replay-video export now lives inside the preview rather than Ride Detail's action
        // row. Null when the ride has no loaded points, so the slot is absent rather than inert.
        val currentRideWithPoints = rideWithPoints
        val replayVideoAction: (@Composable (ExportPreviewSettings) -> Unit)? = if (currentRideWithPoints != null) {
            { videoSettings ->
                ReplayExportAction(
                    rideWithPoints = currentRideWithPoints,
                    context = context,
                    settings = videoSettings,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            null
        }

        // TASK-421: the Share Studio tab, only while `rx_share_studio` is on (fails closed).
        val studioFlags by (context.applicationContext as? TrackMeApp)?.featureFlagsManager?.flags?.collectAsState()
            ?: remember { mutableStateOf(emptyMap()) }
        val studioRide = templateRide?.takeIf { studioFlags[FeatureFlag.RX_SHARE_STUDIO] == true }

        ExportPreviewDialog(
            title = strings.exportPreviewTitle,
            initialRatio = Pair(AppConfig.HQ_IMAGE_WIDTH, AppConfig.HQ_IMAGE_RATIO_9_16),
            initialPrivacyTrim = true,
            templates = templatesSupport,
            studio = studioRide?.let { current ->
                { modifier -> ShareStudioPanel(current, strings, imperial, onDone = { showExportDialog = false }, modifier = modifier) }
            },
            canExport = exportCanRender,
            routeHiddenWhenTrimmed = routeHiddenWhenTrimmed,
            isExporting = exportInProgress,
            errorMessage = when (exportFailure) {
                ExportPreviewFailure.Render -> strings.exportRetryMessage
                ExportPreviewFailure.Save -> strings.exportFailed
                null -> null
            },
            onDismiss = { showExportDialog = false },
            onShare = { settings -> handleExport(settings, share = true) },
            onSave = { settings ->
                handleExport(settings, share = false)
            },
            onRetry = { settings ->
                exportFailure = null
                handleExport(settings, share = true)
            },
            videoAction = replayVideoAction
        ) { modifier, settings ->
            val trimResult = remember(rideWithPoints?.points, settings.privacyTrim) {
                val points = rideWithPoints?.points.orEmpty()
                if (settings.privacyTrim) {
                    trimGpsPointsWithOutcome(points, AppConfig.PRIVACY_TRIM_METERS)
                } else {
                    `in`.shvms.trackme.domain.export.PrivacyTrimResult(points, hiddenTooShortToTrim = false)
                }
            }
            val routePoints = trimResult.points
            val exportPersona = remember(rideWithPoints?.ride?.persona) {
                runCatching { RidePersona.valueOf(rideWithPoints?.ride?.persona ?: "") }.getOrDefault(RidePersona.AUTO)
            }
            val renderPlan = remember(routePoints, exportPersona) {
                RouteRenderPlan.build(routePoints, exportPersona)
            }
            if (renderPlan.isEmpty) {
                Box(modifier, contentAlignment = Alignment.Center) {
                    Text(
                        if (trimResult.hiddenTooShortToTrim) strings.routeHiddenTooShortToTrim
                        else strings.notEnoughGpsDataForExport
                    )
                }
            } else {
                val boundsLimitsLatLng = remember(renderPlan.boundsLimits) {
                    renderPlan.boundsLimits.map { LatLng(it.latitude, it.longitude) }
                }
                val bounds = remember(boundsLimitsLatLng) {
                    LatLngBounds.Builder().also { builder -> boundsLimitsLatLng.forEach(builder::include) }.build()
                }
                val cameraPositionState = rememberCameraPositionState {
                    position = initialRouteCamera(boundsLimitsLatLng, bounds)
                }
                BoxWithConstraints(modifier) {
                    // The preview's own pixel size. Everything drawn on it is scaled from this so
                    // the preview and the export render the same picture — see ExportRenderScale.
                    val density = LocalDensity.current
                    val previewWidthPx = with(density) { maxWidth.roundToPx() }
                    val previewHeightPx = with(density) { maxHeight.roundToPx() }

                    var isPreviewMapLoaded by remember { mutableStateOf(false) }
                    var cameraFitSucceeded by remember(
                        bounds,
                        previewWidthPx,
                        previewHeightPx,
                    ) { mutableStateOf(false) }

                    LaunchedEffect(bounds, previewWidthPx, previewHeightPx, isPreviewMapLoaded) {
                        if (!isPreviewMapLoaded) return@LaunchedEffect
                        if (previewWidthPx <= 0 || previewHeightPx <= 0) return@LaunchedEffect
                        if (cameraFitSucceeded) return@LaunchedEffect

                        repeat(4) { attempt ->
                            // First allow the measured resize to settle; later delays are retries
                            // for the uncommon case where Maps reports loaded before its viewport
                            // accepts a bounds update.
                            kotlinx.coroutines.delay(120L + attempt * 80L)
                            val moved = cameraPositionState.moveSafely {
                                CameraUpdateFactory.newLatLngBounds(
                                    bounds,
                                    ExportRenderScale.fitPadding(previewWidthPx, previewHeightPx)
                                )
                            }
                            if (moved) {
                                cameraFitSucceeded = true
                                return@LaunchedEffect
                            }
                        }
                    }

                    val previewMarkerIcons = remember(previewWidthPx, settings.markerStyle) {
                        val size = ExportRenderScale.markerSize(previewWidthPx)
                        Triple(
                            ExportMarkers.start(settings.markerStyle, size),
                            ExportMarkers.finish(settings.markerStyle, size),
                            ExportMarkers.pause(settings.markerStyle, size)
                        )
                    }

                    GoogleMap(
                        modifier = Modifier.fillMaxSize(),
                        cameraPositionState = cameraPositionState,
                        properties = MapProperties(
                            mapType = settings.mapType,
                            isTrafficEnabled = false,
                            mapStyleOptions = settings.mapStyle(context)
                        ),
                        uiSettings = MapUiSettings(
                            zoomControlsEnabled = false,
                            compassEnabled = false,
                            rotationGesturesEnabled = false,
                            tiltGesturesEnabled = false,
                            mapToolbarEnabled = false
                        ),
                        onMapLoaded = { isPreviewMapLoaded = true }
                    ) {
                        MapEffect { map -> previewMapInstance = map }

                        renderPlan.solidRuns.forEach { run ->
                            if (run.size >= 2) {
                                Polyline(
                                    points = run.map { LatLng(it.latitude, it.longitude) },
                                    color = TrackMeBlueDark,
                                    width = ExportRenderScale.routeStroke(previewWidthPx)
                                )
                            }
                        }
                        renderPlan.dottedJoins.forEach { join ->
                            Polyline(
                                points = join.map { LatLng(it.latitude, it.longitude) },
                                color = TrackMeBlueDark.copy(alpha = 0.55f),
                                width = ExportRenderScale.routeStroke(previewWidthPx) * 0.8f,
                                pattern = listOf(Dot(), Gap(ExportRenderScale.routeStroke(previewWidthPx) * 1.6f))
                            )
                        }

                        previewMarkerIcons.third?.let { pauseIcon ->
                            renderPlan.pauseMarkers.forEach { location ->
                                Marker(state = MarkerState(position = LatLng(location.latitude, location.longitude)), icon = pauseIcon, anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f))
                            }
                        }
                        if (settings.markerStyle.marksStart && routePoints.isNotEmpty()) {
                            val first = routePoints.first()
                            Marker(state = remember(first) { MarkerState(position = LatLng(first.presentationLatitude, first.presentationLongitude)) }, title = strings.mapStart, icon = previewMarkerIcons.first)
                        }
                        if (settings.markerStyle.marksFinish && routePoints.isNotEmpty()) {
                            val last = routePoints.last()
                            Marker(state = remember(last) { MarkerState(position = LatLng(last.presentationLatitude, last.presentationLongitude)) }, title = strings.mapFinish, icon = previewMarkerIcons.second)
                        }
                    }
                    // Beside the Google mark the snapshot already carries, never over it.
                    TrackMeMapAttribution(
                        modifier = Modifier.align(Alignment.BottomStart),
                        onLightMap = isLightExportBasemap(settings.mapType, darkTheme = settings.darkTheme),
                    )

                    // The exporter stamps this lockup on every file; the preview never showed it,
                    // so the sharer only met it after exporting (SCOPE_1.8.4 §8.1). Mirrors
                    // `drawTrackMeLockup`'s placement and dark plate.
                    val artifactLink = remember(rideWithPoints?.ride?.firestoreId, rideWithPoints?.ride?.id) {
                        rideWithPoints?.ride?.let(::artifactDeepLink)
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(with(density) { (previewWidthPx * AppConfig.LOCKUP_MARGIN_RATIO).toDp() })
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xDC12161C))
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_trackme_logo),
                                contentDescription = null,
                                modifier = Modifier.size(with(density) { (previewWidthPx * AppConfig.LOCKUP_ICON_RATIO).toDp() })
                            )
                            Text(
                                "TrackMe",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                        artifactLink?.let { link ->
                            Text(
                                link,
                                color = Color.LightGray,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                    }

                    // Nothing selected means nothing drawn. A panel with an empty line in it is a
                    // smear across the map that says less than the map it is covering.
                    val overlayContent = run {
                        val distanceStr = `in`.shvms.trackme.domain.UnitFormatter.rideDistance(rideWithPoints?.ride?.postRideCalculation?.distance ?: 0.0, imperial)
                        val exportDuration = rideWithPoints?.ride?.let(::displayExportDuration)
                        val dateStr = java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.getDefault()).format(java.util.Date(rideWithPoints?.ride?.startTime ?: 0L))
                        buildOverlayContent(
                            date = dateStr,
                            duration = exportDuration ?: strings.unknown,
                            distance = distanceStr,
                            showDate = settings.showDate,
                            showDuration = settings.showDuration && exportDuration != null,
                            showDistance = settings.showDistance,
                        )
                    }
                    settings.statsOverlay.rect(overlayContent)?.let { panel ->
                        val stats = overlayContent.figures
                        val panelColor = if (settings.darkTheme) {
                            Color(AppConfig.OVERLAY_BANNER_COLOR).copy(alpha = AppConfig.OVERLAY_BANNER_ALPHA / 255f)
                        } else {
                            Color.White.copy(alpha = 0.85f)
                        }
                        val onPanel = if (settings.darkTheme) Color.White else Color.Black
                        val cornerPx = panel.cornerRadiusPx(previewWidthPx, previewHeightPx)
                        val cornerDp = with(density) { cornerPx.toDp() }

                        // Positioned from the shared normalised rect, the same one the exporter
                        // uses, so the panel lands in the same place in the file as on screen.
                        Box(
                            modifier = Modifier
                                .offset(
                                    x = with(density) { panel.leftPx(previewWidthPx).toDp() },
                                    y = with(density) { panel.topPx(previewHeightPx).toDp() }
                                )
                                .width(with(density) { (panel.widthFraction * previewWidthPx).toDp() })
                                .height(with(density) { (panel.heightFraction * previewHeightPx).toDp() })
                                .clip(RoundedCornerShape(cornerDp))
                                .background(panelColor)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = if (settings.statsOverlay.alignsTextEnd) {
                                Alignment.CenterEnd
                            } else {
                                Alignment.CenterStart
                            }
                        ) {
                            Column(
                                horizontalAlignment = if (settings.statsOverlay.alignsTextEnd) {
                                    Alignment.End
                                } else {
                                    Alignment.Start
                                }
                            ) {
                                // A card stacks its figures; the full-width band runs them inline.
                                if (settings.statsOverlay.stacksFigures) {
                                    stats.forEach { figure ->
                                        Text(
                                            figure,
                                            color = onPanel,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                } else {
                                    Text(
                                        stats.joinToString(" • "),
                                        color = onPanel,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RideSummaryCard(
    ride: RideEntity,
    imperial: Boolean,
    strings: AppStrings,
    hasAltitudeData: Boolean? = null,
) {
    Card(
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            val ridePersona = remember(ride.persona) {
                runCatching { RidePersona.valueOf(ride.persona) }.getOrDefault(RidePersona.AUTO)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(strings.rideStats, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            imageVector = ridePersona.icon(),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = strings.personaLabel(ridePersona),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            // TASK-229: start time reads as a caption under the heading, not as a grid cell. In a
            // third of a row a date plus a time was always truncated to "Aug 23, 2026 - ...", which
            // drops the one half a rider is actually looking for and says less than 1.8.4 did.
            // Full width, and formatted by the platform so it stays unabbreviated in all seven
            // locales rather than in an en-US pattern.
            // TASK-283: keyed on the locale. Reading Locale.getDefault() inside an unkeyed
            // remember pinned the formatter to whatever the locale was when this card first
            // composed, so an in-session language change left the date in the old locale.
            val dateFormat = remember(java.util.Locale.getDefault()) {
                java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.MEDIUM,
                    java.text.DateFormat.SHORT,
                    java.util.Locale.getDefault(),
                )
            }
            Text(
                text = dateFormat.format(java.util.Date(ride.startTime)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val showLiveBadge = ride.liveShareMode != null || ride.isBroadcasted
            val liveBadgeText = if (ride.liveShareMode == LiveShareIntervals.MODE_PARTIAL) {
                strings.liveShareBadgePartial
            } else {
                strings.liveShareBadgeFull
            }
            if (showLiveBadge || ride.wasGroupRide) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showLiveBadge) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color(0xFF06B6D4).copy(alpha = 0.14f),
                            contentColor = Color(0xFF0891B2),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Sensors,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = liveBadgeText,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    if (ride.wasGroupRide) {
                        val groupLabel = ride.groupRiderCount?.takeIf { it > 1 }
                            ?.let { "${strings.groupRideBadge} · $it" }
                            ?: strings.groupRideBadge
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Groups,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = groupLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            val effortIsPace = ridePersona.usesPace
            val avgMps = (ride.postRideCalculation?.avgSpeed ?: 0f).toDouble()
            val maxMps = (ride.postRideCalculation?.maxSpeed ?: 0f).toDouble()
            StatGrid(
                listOf(
                    Stat(strings.distance, `in`.shvms.trackme.domain.UnitFormatter.rideDistance(ride.postRideCalculation?.distance ?: 0.0, imperial)),
                    // TASK-230/235: this value is the pause-excluded one (SS5.1). It keeps the
                    // label "Duration" and the sixth cell below restores "Total" beside it -- the
                    // same two words the HUD uses mid-ride, which is where a rider learns the
                    // distinction. A single unlabelled figure was the defect; the pair is the fix.
                    Stat(
                        strings.duration,
                        displayActiveDurationMillis(ride)?.let(::formatDuration) ?: strings.unknown,
                    ),
                    Stat(
                        if (effortIsPace) strings.avgPace else strings.avgSpeed,
                        if (effortIsPace) {
                            `in`.shvms.trackme.domain.UnitFormatter.pace(avgMps, imperial)
                        } else {
                            `in`.shvms.trackme.domain.UnitFormatter.speed(avgMps, imperial)
                        },
                    ),
                ),
            )
            // TASK-252, shvm: the two grids sit further apart than their cells are tall, so each
            // row reads as its own group. On iOS the same change had to be paired with pulling the
            // label onto its value; here the hairline-separated cell already does that grouping.
            Spacer(modifier = Modifier.height(16.dp))
            StatGrid(
                listOf(
                    Stat(
                        if (effortIsPace) strings.bestPace else strings.maxSpeed,
                        if (effortIsPace) {
                            `in`.shvms.trackme.domain.UnitFormatter.pace(maxMps, imperial)
                        } else {
                            `in`.shvms.trackme.domain.UnitFormatter.speed(maxMps, imperial)
                        },
                    ),
                    ride.postRideCalculation?.elevationGainMeters?.let { elevationMeters ->
                        if (ElevationGainStat.showsFigure(hasAltitudeData)) {
                            Stat(
                                strings.elevationGain,
                                `in`.shvms.trackme.domain.UnitFormatter.elevation(elevationMeters, imperial),
                            )
                        } else {
                            // No altitude data: "0 m" would claim a flat ride. There is no "not
                            // available" string, so TalkBack reads the translated "Unknown".
                            Stat(strings.elevationGain, ElevationGainStat.UNAVAILABLE_TEXT, valueDescription = strings.unknown)
                        }
                    },
                    // The cell TASK-229 freed. Always rendered, never suppressed when it equals
                    // moving time: a ride with no pause showing both figures equal is the fact,
                    // and it is what makes the pair readable without a legend.
                    Stat(
                        strings.total,
                        displayTotalElapsedMillis(ride)?.let(::formatDuration) ?: strings.unknown,
                    ),
                ).filterNotNull(),
            )
        }
    }
}



@Composable
private fun RecordingDetailsCard(
    ride: RideEntity,
    points: List<GPSPointEntity>,
    strings: AppStrings,
) {
    var showRecordingDetails by rememberSaveable { mutableStateOf(false) }
    val signalGapCount = points.zipWithNext().count { (previous, current) ->
        current.timestamp - previous.timestamp > 25_000L
    }

    Card(
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            TextButton(
                onClick = { showRecordingDetails = !showRecordingDetails },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = if (showRecordingDetails) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = null,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(strings.recordingDetails)
            }
            if (showRecordingDetails) {
                StatGrid(
                    listOf(
                        Stat(strings.gpsPoints, points.size.toString()),
                        Stat(
                            strings.maxGForce,
                            String.format(
                                java.util.Locale.getDefault(),
                                "%.2f G",
                                (ride.postRideCalculation?.maxAcceleration ?: 0f) / 9.8f,
                            ),
                        ),
                        Stat(strings.gpsSignalGaps, signalGapCount.toString()),
                    ),
                )
                Text(
                    text = if (ride.isSynced) strings.syncStatusSynced else strings.syncStatusLocal,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
fun StatItem(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        Text(text = value, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun CombinedMetricLineChart(
    points: List<GPSPointEntity>,
    /** Whether the effort series is pace (minutes per unit) rather than speed. */
    usesPace: Boolean = false,
    minSpeed: Float,
    maxSpeed: Float,
    minAlt: Float,
    maxAlt: Float,
    speedColor: Color,
    altColor: Color,
    scrubIndex: Int? = null,
    onScrub: ((Int) -> Unit)? = null,
    imperial: Boolean = false,
    liveShareIntervals: List<LiveShareInterval> = emptyList(),
    liveScrubBadgeText: String = "Live Share",
    modifier: Modifier = Modifier
) {
    if (points.isEmpty()) return

    val speedRange = if (maxSpeed == minSpeed) 1f else (maxSpeed - minSpeed)
    val altRange = if (maxAlt == minAlt) 1f else (maxAlt - minAlt)
    val scrubLineColor = MaterialTheme.colorScheme.onSurface
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)

    val plotData = remember(points) {
        val list = mutableListOf<Pair<GPSPointEntity, Float>>()
        if (points.isEmpty()) return@remember list
        
        var currentTime = 0L
        list.add(points.first() to currentTime.toFloat())
        for (i in 1 until points.size) {
            val prev = points[i-1]
            val curr = points[i]
            val dt = curr.timestamp - prev.timestamp
            if (prev.isPaused && dt > 60000L) {
                currentTime += 60000L // Cap pauses to 1 minute visually
            } else {
                currentTime += dt
            }
            list.add(curr to currentTime.toFloat())
        }
        list
    }

    // Adaptive visual smoothing window so long rides stay uniform and elegant without spiky noise,
    // while zero underlying data is lost for scrubber inspection.
    // Keyed on the effort unit too. This series is what the line is actually drawn from, and it
    // used to smooth `speed * 3.6` unconditionally -- so on a pace chart the axis was in minutes
    // per km while the line was in km/h. Every plotted value fell below the axis minimum and
    // clamped there, which is why the line was a flat rule along the bottom.
    //
    // Smoothing happens in m/s and converts afterwards, which also happens to be the correct
    // order: averaging pace directly is a harmonic mean in disguise and over-weights the slow
    // samples. The pace of the window average speed is the honest number.
    val smoothedSeries = remember(plotData, usesPace, imperial) {
        val n = plotData.size
        val radius = when {
            n < 30 -> 1
            n < 150 -> 2
            n < 400 -> 4
            else -> (n / 65).coerceIn(4, 18)
        }
        val sSpeeds = FloatArray(n)
        val sAlts = FloatArray(n)
        for (i in 0 until n) {
            var sumSpeed = 0f
            var sumAlt = 0f
            var weightSum = 0f
            for (j in (i - radius)..(i + radius)) {
                if (j in 0 until n) {
                    val dist = kotlin.math.abs(j - i)
                    val w = 1f / (1f + dist * 0.8f)
                    sumSpeed += plotData[j].first.speed * w
                    sumAlt += plotData[j].first.altitude.toFloat() * w
                    weightSum += w
                }
            }
            sSpeeds[i] = effortValue(sumSpeed / weightSum, usesPace, imperial)
            sAlts[i] = sumAlt / weightSum
        }
        sSpeeds to sAlts
    }

    Card(
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.semantics {
            contentDescription = buildChartAccessibilityDescription(points, imperial)
            if (onScrub != null) {
                val index = (scrubIndex ?: points.lastIndex).coerceIn(points.indices)
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..points.lastIndex.toFloat(),
                    (points.size - 2).coerceAtLeast(0))
                stateDescription = formatDuration(points[index].timestamp - points.first().timestamp)
                setProgress { value ->
                    onScrub(value.toInt().coerceIn(points.indices))
                    true
                }
            }
        },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()
            .pointerInput(plotData, onScrub) {
                if (onScrub != null) detectTapGestures { offset ->
                    val target = offset.x.coerceIn(0f, size.width.toFloat()) /
                        size.width.coerceAtLeast(1) * plotData.last().second
                    onScrub(plotData.indices.minByOrNull { kotlin.math.abs(plotData[it].second - target) } ?: 0)
                }
            }
            .pointerInput(plotData, onScrub) {
                if (onScrub != null) detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val target = change.position.x.coerceIn(0f, size.width.toFloat()) /
                        size.width.coerceAtLeast(1) * plotData.last().second
                    onScrub(plotData.indices.minByOrNull { kotlin.math.abs(plotData[it].second - target) } ?: 0)
                }
            }) {
            val width = size.width
            val height = size.height
            val topPadding = 36f
            val bottomPadding = 16f
            val usableHeight = height - topPadding - bottomPadding

            val maxX = plotData.last().second.coerceAtLeast(1f)

            // TASK-366 / SCOPE_1.9.3: shade active Live Share intervals on the chart canvas before curves
            if (liveShareIntervals.isNotEmpty() && plotData.size >= 2) {
                val firstTs = plotData.first().first.timestamp
                val lastTs = plotData.last().first.timestamp
                val liveCyan = Color(0xFF06B6D4)
                val dashEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                liveShareIntervals.forEach { interval ->
                    if (interval.endMillis > firstTs && interval.startMillis < lastTs) {
                        val vStart = timestampToVisualTime(plotData, interval.startMillis.coerceIn(firstTs, lastTs))
                        val vEnd = timestampToVisualTime(plotData, interval.endMillis.coerceIn(firstTs, lastTs))
                        val xStart = (vStart / maxX) * width
                        val xEnd = (vEnd / maxX) * width
                        val bandWidth = (xEnd - xStart).coerceAtLeast(3f)
                        drawRect(
                            color = liveCyan.copy(alpha = 0.14f),
                            topLeft = Offset(xStart, 0f),
                            size = Size(bandWidth, height),
                        )
                        drawRect(
                            color = liveCyan.copy(alpha = 0.85f),
                            topLeft = Offset(xStart, 0f),
                            size = Size(bandWidth, 4f),
                        )
                        drawLine(
                            color = liveCyan.copy(alpha = 0.7f),
                            start = Offset(xStart, 0f),
                            end = Offset(xStart, height),
                            strokeWidth = 2f,
                            pathEffect = dashEffect,
                        )
                        drawLine(
                            color = liveCyan.copy(alpha = 0.7f),
                            start = Offset(xStart + bandWidth, 0f),
                            end = Offset(xStart + bandWidth, height),
                            strokeWidth = 2f,
                            pathEffect = dashEffect,
                        )
                    }
                }
            }

            // Draw subtle vertical red dotted lines for GPS signal gaps > 25 seconds
            for (i in 0 until plotData.size - 1) {
                val (p1, xVal1) = plotData[i]
                val (p2, xVal2) = plotData[i + 1]
                val gapMs = p2.timestamp - p1.timestamp
                if (gapMs > 25_000L) {
                    val xStart = (xVal1 / maxX) * width
                    val xEnd = (xVal2 / maxX) * width
                    var stripeX = xStart
                    while (stripeX <= xEnd) {
                        drawLine(
                            color = Color.Red.copy(alpha = 0.35f),
                            start = Offset(stripeX, 0f),
                            end = Offset(stripeX, height),
                            strokeWidth = 1.5f,
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
                        )
                        stripeX += 14f
                    }
                }
            }

            // Draw clean, smoothed cubic curve paths
            val drawMetricPath = { isSpeed: Boolean ->
                val path = Path()
                var isFirst = true

                val values = if (isSpeed) smoothedSeries.first else smoothedSeries.second

                for (i in 0 until plotData.size - 1) {
                    val xVal1 = plotData[i].second
                    val x1 = (xVal1 / maxX) * width
                    // Clamped to the axis so a stopped sample pins to the edge rather than
                    // dragging the line off the plot.
                    val val1 = if (isSpeed) values[i].coerceIn(minSpeed, maxSpeed) else values[i]
                    val y1 = topPadding + usableHeight - (((val1 - (if (isSpeed) minSpeed else minAlt)) / (if (isSpeed) speedRange else altRange)) * usableHeight)

                    if (isFirst) {
                        path.moveTo(x1, y1)
                        isFirst = false
                    } else {
                        val prevX = (plotData[i - 1].second / maxX) * width
                        val prevVal1 = if (isSpeed) values[i - 1].coerceIn(minSpeed, maxSpeed) else values[i - 1]
                        val prevY = topPadding + usableHeight - (((prevVal1 - (if (isSpeed) minSpeed else minAlt)) / (if (isSpeed) speedRange else altRange)) * usableHeight)
                        val cpX = (prevX + x1) / 2f
                        path.cubicTo(cpX, prevY, cpX, y1, x1, y1)
                    }
                }
                
                val cColor = if (isSpeed) speedColor else altColor
                drawPath(path = path, color = cColor, style = Stroke(width = 3.5f))
            }

            drawMetricPath(true)
            drawMetricPath(false)
            
            // Draw Scrub Line
            if (scrubIndex != null && scrubIndex in plotData.indices) {
                val scrubX = (plotData[scrubIndex].second / maxX) * width
                drawLine(
                    color = scrubLineColor,
                    start = Offset(scrubX, 0f),
                    end = Offset(scrubX, height),
                    strokeWidth = 4f
                )
                
                val p = plotData[scrubIndex].first
                if (LiveShareIntervals.containsTimestamp(liveShareIntervals, p.timestamp)) {
                    val liveLayout = textMeasurer.measure(liveScrubBadgeText, style = labelStyle.copy(color = Color.White))
                    val pillW = liveLayout.size.width + 16f
                    val pillH = liveLayout.size.height + 6f
                    val pillX = (scrubX - pillW / 2f).coerceIn(4f, (width - pillW - 4f).coerceAtLeast(4f))
                    drawRoundRect(
                        color = Color(0xFF0891B2).copy(alpha = 0.92f),
                        topLeft = Offset(pillX, 6f),
                        size = Size(pillW, pillH),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(pillH / 2f, pillH / 2f),
                    )
                    drawText(
                        textLayoutResult = liveLayout,
                        topLeft = Offset(pillX + 8f, 9f),
                    )
                }

                val sVal = effortValue(p.speed, usesPace, imperial).coerceIn(minSpeed, maxSpeed)
                val aVal = p.altitude.toFloat()
                
                val sY = topPadding + usableHeight - (((sVal - minSpeed) / speedRange) * usableHeight)
                val aY = topPadding + usableHeight - (((aVal - minAlt) / altRange) * usableHeight)
                
                // Draw Speed Intersection
                drawCircle(color = speedColor, radius = 8f, center = Offset(scrubX, sY))
                drawCircle(color = Color.White, radius = 4f, center = Offset(scrubX, sY))
                
                val sText = if (usesPace) {
                    `in`.shvms.trackme.domain.UnitFormatter.pace(p.speed.toDouble(), imperial)
                } else {
                    `in`.shvms.trackme.domain.UnitFormatter.speed(p.speed.toDouble(), imperial)
                }
                val sTextLayout = textMeasurer.measure(sText, style = labelStyle.copy(color = Color.White))
                val sLabelW = sTextLayout.size.width + 16f
                val sLabelH = sTextLayout.size.height + 8f
                val sDrawRight = scrubX + 12f + sLabelW < size.width
                val sLabelX = if (sDrawRight) scrubX + 12f else scrubX - 12f - sLabelW
                drawRoundRect(
                    color = speedColor.copy(alpha = 0.8f),
                    topLeft = Offset(sLabelX - 8f, sY - 24f - 4f),
                    size = Size(sLabelW, sLabelH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f)
                )
                drawText(
                    textLayoutResult = sTextLayout,
                    topLeft = Offset(sLabelX, sY - 24f)
                )

                // Draw Altitude Intersection
                drawCircle(color = altColor, radius = 8f, center = Offset(scrubX, aY))
                drawCircle(color = Color.White, radius = 4f, center = Offset(scrubX, aY))
                
                val aText = String.format("%.0f m", aVal)
                val aTextLayout = textMeasurer.measure(aText, style = labelStyle.copy(color = Color.White))
                val aLabelW = aTextLayout.size.width + 16f
                val aLabelH = aTextLayout.size.height + 8f
                val aDrawRight = scrubX + 12f + aLabelW < size.width
                val aLabelX = if (aDrawRight) scrubX + 12f else scrubX - 12f - aLabelW
                drawRoundRect(
                    color = altColor.copy(alpha = 0.8f),
                    topLeft = Offset(aLabelX - 8f, aY - 24f - 4f),
                    size = Size(aLabelW, aLabelH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f, 4f)
                )
                drawText(
                    textLayoutResult = aTextLayout,
                    topLeft = Offset(aLabelX, aY - 24f)
                )

            }
        }
    }
}

private fun timestampToVisualTime(
    plotData: List<Pair<GPSPointEntity, Float>>,
    timestampMillis: Long,
): Float {
    if (plotData.isEmpty()) return 0f
    if (timestampMillis <= plotData.first().first.timestamp) return plotData.first().second
    if (timestampMillis >= plotData.last().first.timestamp) return plotData.last().second
    for (i in 1 until plotData.size) {
        val prev = plotData[i - 1]
        val curr = plotData[i]
        if (timestampMillis <= curr.first.timestamp) {
            val span = (curr.first.timestamp - prev.first.timestamp).coerceAtLeast(1L)
            val frac = (timestampMillis - prev.first.timestamp).toFloat() / span.toFloat()
            return prev.second + frac * (curr.second - prev.second)
        }
    }
    return plotData.last().second
}

internal fun buildChartAccessibilityDescription(points: List<GPSPointEntity>, imperial: Boolean = false): String {
    if (points.isEmpty()) return "Speed and altitude chart. No GPS data available."

    val duration = formatDuration((points.last().timestamp - points.first().timestamp).coerceAtLeast(0L))
    val averageSpeedMps = points.map { it.speed.toDouble() }.average()
    val altitudes = points.mapNotNull { it.altitude.takeIf(Double::isFinite) }
    val gapCount = points.zipWithNext().count { (previous, current) ->
        current.timestamp - previous.timestamp > 25_000L
    }
    val gapSummary = when (gapCount) {
        0 -> "No GPS signal gaps."
        1 -> "1 GPS signal gap."
        else -> "$gapCount GPS signal gaps."
    }

    val averageSpeed = "Average speed ${`in`.shvms.trackme.domain.UnitFormatter.speed(averageSpeedMps, imperial)}. "
    // No altitude data (every point 0.0 m): the chart draws no altitude series, so don't announce one.
    if (altitudes.none { it != 0.0 }) {
        return "Speed chart. Duration $duration. $averageSpeed$gapSummary"
    }
    val minAltitude = altitudes.min()
    val maxAltitude = altitudes.max()
    return "Speed and altitude chart. Duration $duration. $averageSpeed" +
        "Altitude from ${String.format(Locale.getDefault(), "%.0f", minAltitude)} to " +
        "${String.format(Locale.getDefault(), "%.0f", maxAltitude)} meters. $gapSummary"
}

private fun formatDuration(durationMillis: Long): String {
    if (durationMillis <= 0) return "00:00:00"
    val totalSeconds = durationMillis / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return String.format(java.util.Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
}

/** Uses the same reconciled active duration as the History card; never guesses from wall time. */
internal fun displayExportDuration(ride: RideEntity): String? =
    displayActiveDurationMillis(ride)?.let(::compactDuration)

/**
 * One sample of the effort series, in whatever unit the chart is plotting.
 *
 * Speed goes up with effort and pace goes down, so the two curves are mirror images. That is not a
 * bug to correct: a pace chart dipping is what "went faster" looks like to anyone who reads one,
 * and flipping the axis to make it rise would disagree with every other running app.
 *
 * Stopped samples are clamped to the guard ceiling rather than allowed to run to infinity, which
 * would flatten the entire rest of the ride into a single line at the bottom of the plot.
 */
internal fun effortValue(speedMps: Float, usesPace: Boolean, imperial: Boolean): Float {
    if (!usesPace) return speedMps * if (imperial) 2.236936f else 3.6f
    if (speedMps < `in`.shvms.trackme.domain.UnitFormatter.PACE_MIN_SPEED_MPS) {
        return `in`.shvms.trackme.domain.UnitFormatter.PACE_MAX_MINUTES.toFloat()
    }
    val minutes = `in`.shvms.trackme.domain.UnitFormatter
        .paceSecondsPerUnit(speedMps.toDouble(), imperial).toFloat() / 60f
    return minutes.coerceAtMost(`in`.shvms.trackme.domain.UnitFormatter.PACE_MAX_MINUTES.toFloat())
}

/**
 * TASK-419 perf: dedicated GoogleMap recompose scope so scrubIndex changes never recompose
 * RideDetailScreen, static polylines, pause markers, or the 100+ un-selected km clusters.
 */
@GoogleMapComposable
@Composable
private fun RideMapScrubOverlays(
    points: List<GPSPointEntity>,
    scrubIndexState: State<Int?>,
    suspendUpdates: Boolean,
    clusterMarkerLookup: Map<Int, Pair<RouteMarkerCluster, RouteDistanceMarker>>,
    density: Float,
    scrubIcon: BitmapDescriptor?,
    imperial: Boolean,
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
    onSelectCluster: (RouteMarkerCluster) -> Unit,
) {
    // Do not subscribe to scrubIndex while an opaque fullscreen dialog covers the map.
    val lastVisibleScrub = remember { arrayOfNulls<Int>(1) }
    val scrubIdx = if (suspendUpdates) {
        lastVisibleScrub[0]
    } else {
        scrubIndexState.value.also { lastVisibleScrub[0] = it }
    }
    val scrubMarkerState = remember { MarkerState() }
    val selectedMarkerState = remember { MarkerState() }
    val selectedArrowState = remember { MarkerState() }
    val arrowIcon = remember(density) { createDirectionArrowBitmap(density) }

    if (scrubIdx == null || scrubIdx !in points.indices) return

    val match = clusterMarkerLookup[scrubIdx]
    if (match != null) {
        val (cluster, marker) = match
        val target = LatLng(cluster.latitude, cluster.longitude)
        if (selectedMarkerState.position != target) selectedMarkerState.position = target
        if (selectedArrowState.position != target) selectedArrowState.position = target
        val shieldIcon = remember(cluster.label, density) {
            createDistanceShieldBitmap(cluster.label, highlighted = true, density = density)
        }
        Marker(
            state = selectedMarkerState,
            title = cluster.label,
            snippet = formatBearingDegrees(marker.bearingDegrees),
            icon = shieldIcon,
            anchor = androidx.compose.ui.geometry.Offset(0.5f, 1f),
            zIndex = 2f,
            onClick = {
                onSelectCluster(cluster)
                true
            },
        )
        Marker(
            state = selectedArrowState,
            icon = arrowIcon,
            rotation = marker.bearingDegrees.toFloat(),
            flat = true,
            anchor = androidx.compose.ui.geometry.Offset(0.5f, 1.55f),
            zIndex = 2f,
        )
    }

    val p = points[scrubIdx]
    val scrubPos = LatLng(p.presentationLatitude, p.presentationLongitude)
    if (scrubMarkerState.position != scrubPos) scrubMarkerState.position = scrubPos
    Marker(
        state = scrubMarkerState,
        title = strings.scrub,
        snippet = "${strings.speed}: ${`in`.shvms.trackme.domain.UnitFormatter.speed(p.speed.toDouble(), imperial)}",
        icon = scrubIcon,
        anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
        zIndex = 3f,
    )
}

@Composable
private fun RideInspectionInlineChartHost(
    points: List<GPSPointEntity>,
    readModel: RideChartReadModel,
    viewport: RideChartViewport,
    onViewportChange: (RideChartViewport) -> Unit,
    showAutoPauses: Boolean,
    onToggleAutoPauses: () -> Unit,
    onExpand: () -> Unit,
    usesPace: Boolean,
    minSpeed: Float,
    maxSpeed: Float,
    minAlt: Float,
    maxAlt: Float,
    scrubIndexState: State<Int?>,
    suspendUpdates: Boolean,
    onScrub: (Int) -> Unit,
    distanceTextAt: (Int) -> String,
    imperial: Boolean,
    liveShareIntervals: List<LiveShareInterval>,
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
) {
    // TASK-419 perf: keep scrubIndex reads isolated here and paused while ExpandedRideChartDialog covers it.
    val lastVisibleScrub = remember { arrayOfNulls<Int>(1) }
    val rawScrub = if (suspendUpdates) {
        lastVisibleScrub[0]
    } else {
        scrubIndexState.value.also { lastVisibleScrub[0] = it }
    }
    val indexToShow = (rawScrub ?: points.lastIndex).coerceIn(points.indices)
    // The expand icon lives on the chart's legend row; this bar only appears when it has a chip
    // or a zoom to reset, so there is no empty row between the map and the chart.
    val hasAutoPauses = readModel.autoPauseIntervals.isNotEmpty()
    if (hasAutoPauses || viewport.isZoomed) {
        RideChartControlsBar(
            viewport = viewport,
            showAutoPauses = showAutoPauses,
            hasAutoPauses = hasAutoPauses,
            onToggleAutoPauses = onToggleAutoPauses,
            onReset = { onViewportChange(RideChartViewport.FULL) },
            showFullRide = true,
            strings = strings,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(modifier = Modifier.height(4.dp))
    }
    RideBoundedInspectionChart(
        points = points,
        readModel = readModel,
        viewport = viewport,
        onViewportChange = onViewportChange,
        showAutoPauses = showAutoPauses,
        usesPace = usesPace,
        minSpeed = minSpeed,
        maxSpeed = maxSpeed,
        minAlt = minAlt,
        maxAlt = maxAlt,
        speedColor = ChartSpeed,
        altColor = ChartAltitude,
        scrubIndex = indexToShow,
        onScrub = onScrub,
        imperial = imperial,
        liveShareIntervals = liveShareIntervals,
        strings = strings,
        // 190 dp of chart plus the legend row above it.
        modifier = Modifier.fillMaxWidth().height(214.dp).padding(horizontal = 16.dp),
        showLegend = true,
        onExpand = onExpand,
    )
    Spacer(modifier = Modifier.height(10.dp))
    RideInspectorSummaryRow(
        readModel = readModel,
        scrubIndex = indexToShow,
        distanceText = distanceTextAt(indexToShow),
        isLiveWindow = LiveShareIntervals.containsTimestamp(liveShareIntervals, points[indexToShow].timestamp),
        showAutoPauses = showAutoPauses,
        strings = strings,
        modifier = Modifier.padding(horizontal = 16.dp),
        onFocusPause = { pause ->
            if (readModel.maxVisualX > 0f) {
                val pad = (pause.endVisualX - pause.startVisualX)
                    .coerceAtLeast(readModel.maxVisualX * 0.01f) * 0.5f
                onViewportChange(
                    viewport.focusInterval(
                        start = (pause.startVisualX - pad) / readModel.maxVisualX,
                        end = (pause.endVisualX + pad) / readModel.maxVisualX,
                    )
                )
            }
        },
    )
}

@Composable
private fun RideSplitChartPanel(
    points: List<GPSPointEntity>,
    readModel: RideChartReadModel,
    viewport: RideChartViewport,
    onViewportChange: (RideChartViewport) -> Unit,
    showAutoPauses: Boolean,
    onToggleAutoPauses: () -> Unit,
    usesPace: Boolean,
    minSpeed: Float,
    maxSpeed: Float,
    minAlt: Float,
    maxAlt: Float,
    scrubIndexState: State<Int?>,
    onScrub: (Int) -> Unit,
    distanceTextAt: (Int) -> String,
    imperial: Boolean,
    liveShareIntervals: List<LiveShareInterval>,
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
    onScrubFinished: () -> Unit,
    onFullRide: () -> Unit,
) {
    val indexToShow = (scrubIndexState.value ?: points.lastIndex).coerceIn(points.indices)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (readModel.autoPauseIntervals.isNotEmpty()) RideChartControlsBar(
            viewport = viewport,
            showAutoPauses = showAutoPauses,
            hasAutoPauses = readModel.autoPauseIntervals.isNotEmpty(),
            onToggleAutoPauses = onToggleAutoPauses,
            onReset = onFullRide,
            showFullRide = false,
            strings = strings,
        )
        if (readModel.isPlottable) {
            RideBoundedInspectionChart(
                points = points, readModel = readModel, viewport = viewport,
                onViewportChange = onViewportChange, showAutoPauses = showAutoPauses, usesPace = usesPace,
                minSpeed = minSpeed, maxSpeed = maxSpeed, minAlt = minAlt, maxAlt = maxAlt,
                speedColor = ChartSpeed, altColor = ChartAltitude,
                scrubIndex = indexToShow, onScrub = onScrub, imperial = imperial,
                liveShareIntervals = liveShareIntervals, strings = strings,
                modifier = Modifier.fillMaxWidth().weight(1f),
                onScrubFinished = onScrubFinished, onFullRide = onFullRide,
            )
            RideInspectorSummaryRow(
                readModel = readModel, scrubIndex = indexToShow, distanceText = distanceTextAt(indexToShow),
                isLiveWindow = LiveShareIntervals.containsTimestamp(liveShareIntervals, points[indexToShow].timestamp),
                showAutoPauses = showAutoPauses, strings = strings,
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        androidx.compose.material3.AssistChip(onClick = onFullRide, label = { Text(strings.fullRide) })
    }
}

@Composable
private fun RideLegacyChartHost(
    points: List<GPSPointEntity>,
    rideStartTime: Long,
    usesPace: Boolean,
    minSpeed: Float,
    maxSpeed: Float,
    minAlt: Float,
    maxAlt: Float,
    scrubIndexState: State<Int?>,
    onScrub: (Int) -> Unit,
    cumulativeDistances: FloatArray,
    lastCumDist: Float,
    authoritativeDistKm: Float,
    imperial: Boolean,
    liveShareIntervals: List<LiveShareInterval>,
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
) {
    val scrubIndex = scrubIndexState.value
    val indexToShow = (scrubIndex ?: points.lastIndex).coerceIn(points.indices)
    val elapsedMs = points[indexToShow].timestamp - rideStartTime
    val elapsedFormatted = formatDuration(elapsedMs)
    CombinedMetricLineChart(
        points = points,
        usesPace = usesPace,
        minSpeed = minSpeed,
        maxSpeed = maxSpeed,
        minAlt = minAlt,
        maxAlt = maxAlt,
        // C1: chart hues encode data series, not brand or state.
        speedColor = ChartSpeed,
        altColor = ChartAltitude,
        scrubIndex = indexToShow,
        onScrub = onScrub,
        imperial = imperial,
        liveShareIntervals = liveShareIntervals,
        liveScrubBadgeText = strings.liveChartScrubLive,
        modifier = Modifier.fillMaxWidth().height(160.dp).padding(horizontal = 16.dp)
    )
    Spacer(modifier = Modifier.height(16.dp))
    val distKm = if (points[indexToShow].cumulativeDistanceMeters != null) {
        (points[indexToShow].cumulativeDistanceMeters!! / 1000.0).toFloat()
    } else if (scrubIndex == null || scrubIndex == points.size - 1) {
        authoritativeDistKm
    } else {
        (cumulativeDistances[indexToShow] / lastCumDist) * authoritativeDistKm
    }
    Text(
        text = "${strings.durationShortLabel}: $elapsedFormatted  |  ${strings.distanceShortLabel}: ${`in`.shvms.trackme.domain.UnitFormatter.rideDistance(distKm * 1000.0, imperial)}",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center
    )
}
