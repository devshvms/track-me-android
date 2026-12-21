package `in`.shvms.trackme.ui.history

import `in`.shvms.trackme.ui.components.TrackMeMapAttribution
import `in`.shvms.trackme.ui.components.isLightExportBasemap
import `in`.shvms.trackme.ui.components.rememberMapStyle
import `in`.shvms.trackme.ui.components.rememberMessenger
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import androidx.compose.runtime.collectAsState
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude
import `in`.shvms.trackme.domain.export.ComparisonImageExporter
import `in`.shvms.trackme.domain.export.ComparisonOverlayPanel
import `in`.shvms.trackme.domain.export.drawComparisonPanel
import `in`.shvms.trackme.domain.export.template.ExportTemplateId
import `in`.shvms.trackme.domain.export.template.PlaceReference
import `in`.shvms.trackme.domain.export.template.SelectionLeg
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.ui.components.moveSafely
import `in`.shvms.trackme.ui.components.captureOffscreenMap
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.Dot
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.PolylineOptions
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapEffect
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.MapType
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * One colour per selected ride. Internal rather than private since 1.8.9 Part 2: the aggregate
 * templates colour their lines by ride, and they have to be *these* colours — a template and the
 * map export of the same selection disagreeing about which ride is blue would be worse than no
 * colour at all.
 */
internal val comparisonRouteColors = listOf(
    0xFF00A6C7.toInt(), // TrackMe cyan
    0xFF7557B5.toInt(),
    0xFF008577.toInt(),
    0xFFD97706.toInt(),
    0xFF2F6FED.toInt(),
    0xFFC2417A.toInt(),
    0xFF4B7F52.toInt(),
    0xFF8A5A2B.toInt()
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MultiRideCompareRoute(
    rideIds: List<Long>,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val rides by produceState<List<RideWithPoints>?>(initialValue = null, rideIds) {
        value = withContext(Dispatchers.IO) {
            val dao = (context.applicationContext as TrackMeApp).database.rideDao()
            rideIds.distinct().take(MAX_COMPARISON_RIDES).mapNotNull { dao.getRideWithPointsById(it) }
        }
    }
    when (val loaded = rides) {
        null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        else -> MultiRideCompareScreen(loaded, onBack)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MultiRideCompareScreen(
    rides: List<RideWithPoints>,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val mapStyle = rememberMapStyle()
    val messenger = rememberMessenger()
    val density = LocalDensity.current.density
    val routes = remember(rides) { prepareComparisonRoutes(rides) }
    val visibleRoutes = remember(routes) { routes.filter { it.points.isNotEmpty() } }
    val connectors = remember(routes) { comparisonConnectors(routes) }
    var showPreview by remember { mutableStateOf(false) }

    val allLatLngs = remember(visibleRoutes) {
        visibleRoutes.flatMap { route -> route.points.map { LatLng(it.presentationLatitude, it.presentationLongitude) } }
    }
    val bounds = remember(allLatLngs) {
        if (allLatLngs.isEmpty()) null else LatLngBounds.Builder().also { builder ->
            allLatLngs.forEach(builder::include)
        }.build()
    }
    val cameraPositionState = rememberCameraPositionState {
        if (bounds != null) position = initialRouteCamera(allLatLngs, bounds)
    }
    val hasExportableRide = remember(routes) { routes.any { it.ride.points.size >= 2 } }
    val openPreview = {
        if (!hasExportableRide) {
            messenger.show(strings.compareRidesMapNotReady)
        } else {
            showPreview = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(strings.compareRidesTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                }
                // No share action in the bar. It opened the same preview as the full-width
                // "Customize & share" button a few hundred pixels below it, so the screen offered
                // one destination through two controls — and the icon gave no hint that tapping it
                // leads to a customisation step rather than straight to the share sheet.
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (routes.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(strings.compareRidesNoSelection)
                }
                return@Scaffold
            }

            if (visibleRoutes.isNotEmpty() && bounds != null) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(360.dp)
                ) {
                    GoogleMap(
                        modifier = Modifier.fillMaxSize(),
                        cameraPositionState = cameraPositionState,
                        properties = MapProperties(isTrafficEnabled = false, mapStyleOptions = mapStyle),
                        uiSettings = MapUiSettings(zoomControlsEnabled = false, compassEnabled = false)
                    ) {
                        routes.forEachIndexed { index, route ->
                            if (route.points.isEmpty()) return@forEachIndexed
                            val routeColor = comparisonRouteColors[index % comparisonRouteColors.size]
                            val latLngs = route.points.map { LatLng(it.presentationLatitude, it.presentationLongitude) }
                            Polyline(points = latLngs, color = Color(routeColor), width = 8f)
                            Marker(
                                state = remember(route.ride.ride.id) { MarkerState(position = latLngs.first()) },
                                icon = remember(route.label, routeColor, density) {
                                    ExportMarkers.aggregate(
                                        ExportMarkerStyle.StartFinish, context, route.label, routeColor,
                                        (24f * density).toInt()
                                    )
                                },
                                title = route.label
                            )
                        }
                        connectors.forEach { connector ->
                            Polyline(
                                points = listOf(
                                    LatLng(connector.from.presentationLatitude, connector.from.presentationLongitude),
                                    LatLng(connector.to.presentationLatitude, connector.to.presentationLongitude)
                                ),
                                color = MaterialTheme.colorScheme.outline,
                                width = 5f,
                                pattern = listOf(Dot(), Gap(12f))
                            )
                        }
                    }
                    LaunchedEffect(bounds) {
                        kotlinx.coroutines.delay(200)
                        cameraPositionState.moveSafely { CameraUpdateFactory.newLatLngBounds(bounds, 72) }
                    }
                    TrackMeMapAttribution(
                        modifier = Modifier.align(Alignment.BottomStart),
                        onLightMap = isLightExportBasemap(com.google.maps.android.compose.MapType.NORMAL, darkTheme = mapStyle != null),
                    )
                }
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = strings.compareRidesNoGps,
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (connectors.isNotEmpty()) {
                Text(
                    text = strings.compareRidesSequenceLink,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(routes, key = { it.ride.ride.id }) { route ->
                    val color = Color(comparisonRouteColors[routes.indexOf(route) % comparisonRouteColors.size])
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(14.dp).background(color),
                            contentAlignment = Alignment.Center
                        ) { Text(route.label, color = Color.White, style = MaterialTheme.typography.labelSmall) }
                        Spacer(Modifier.width(8.dp))
                        Text(route.ride.ride.title?.ifBlank { strings.rideHistoryTitle } ?: strings.rideHistoryTitle)
                    }
                }
            }
            Button(
                onClick = openPreview,
                enabled = hasExportableRide,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            ) {
                Icon(Icons.Default.Share, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(strings.compareRidesShare)
            }
        }
    }

    if (showPreview) {
        UnifiedAggregateRidePreviewDialog(
            routes = routes,
            onDismiss = { showPreview = false }
        )
    }
}

@Composable
private fun UnifiedAggregateRidePreviewDialog(
    routes: List<ComparisonRoute>,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val messenger = rememberMessenger()
    val scope = rememberCoroutineScope()
    var previewMapInstance by remember { mutableStateOf<com.google.android.gms.maps.GoogleMap?>(null) }
    var previewFrameWidthPx by remember { mutableIntStateOf(0) }
    var isExporting by remember { mutableStateOf(false) }
    var exportFailure by remember { mutableStateOf<ExportPreviewFailure?>(null) }
    var pendingGalleryFile by remember { mutableStateOf<java.io.File?>(null) }

    // SCOPE_1.8.9 Part 2 — the Templates tab for a *selection*.
    //
    // Which templates a selection can honestly fill is a question about its shape, and shape is
    // decided from coordinates alone, so it is answered before any lookup: a rider with no network
    // is offered exactly the same strip, with unnamed stops. Geocoded legs replace the plain ones
    // only when the place chip asks for names (§7) — one lookup per selection, never on open.
    val app = context.applicationContext as `in`.shvms.trackme.TrackMeApp
    val unitSystem by app.preferencesManager.unitSystem.collectAsState()
    val imperial = unitSystem == "imperial"
    val locale = java.util.Locale.getDefault()
    var placedLegs by remember(routes) { mutableStateOf<List<SelectionLeg>?>(null) }
    val plainLegs = remember(routes) { ExportTemplateAggregate.legs(routes) }
    val availableTemplates = remember(plainLegs) { ExportTemplateAggregate.available(plainLegs) }
    val aggregateDateLine = remember(routes, locale, strings) {
        val monthFormat = java.text.SimpleDateFormat(
            android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMy"), locale,
        )
        ExportTemplateAggregate.dateLine(routes, strings, locale) { monthFormat.format(java.util.Date(it)) }
    }

    /** The selection as the chosen options describe it: trimmed or whole, named or not. */
    fun templateRoutes(privacyTrim: Boolean): List<ComparisonRoute> = routes
        .map { route -> if (privacyTrim) route else route.copy(points = route.ride.points) }

    fun templateLegs(place: PlaceReference): List<SelectionLeg> =
        if (place == PlaceReference.OFF) plainLegs else placedLegs ?: plainLegs

    val templatesSupport = remember(routes, plainLegs, placedLegs, availableTemplates, imperial, strings, aggregateDateLine) {
        if (availableTemplates.isEmpty() || routes.isEmpty()) {
            null
        } else {
            ExportTemplatesSupport(
                available = availableTemplates,
                render = { choice, canvas, trim, widthPx ->
                    renderAggregateTemplate(
                        context = context,
                        routes = templateRoutes(trim),
                        legs = templateLegs(choice.place),
                        choice = choice,
                        canvas = canvas,
                        widthPx = widthPx,
                        strings = strings,
                        imperial = imperial,
                        dateLine = aggregateDateLine,
                    )
                },
                onPlaceReferenceEnabled = {
                    // Once per selection. Two lookups per ride is already the most an aggregate may
                    // cost, and repeating them on every chip tap would be the network cost the
                    // single-ride path was careful to avoid.
                    if (placedLegs == null) {
                        scope.launch {
                            placedLegs = ExportTemplateAggregate.legsWithPlaces(routes, androidGeocoder(context))
                        }
                    }
                },
                contentVersion = placedLegs,
            )
        }
    }

    val gallerySaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val sourceFile = pendingGalleryFile
        pendingGalleryFile = null
        if (uri == null) {
            isExporting = false
        } else if (sourceFile == null) {
            isExporting = false
            exportFailure = ExportPreviewFailure.Save
        } else {
            scope.launch(Dispatchers.IO) {
                val saved = saveImageToDocument(context, sourceFile, uri)
                withContext(Dispatchers.Main) {
                    isExporting = false
                    if (saved) {
                        messenger.show("Saved to gallery")
                        onDismiss()
                    } else {
                        exportFailure = ExportPreviewFailure.Save
                    }
                }
            }
        }
    }

    /**
     * A template export: the same function the stage draws with, at the canvas's real width. No map
     * is involved, which is why this is answered before `exportPreview`'s readiness check — a
     * template is exportable the moment the dialog opens.
     */
    fun exportTemplate(settings: ExportPreviewSettings, share: Boolean) {
        if (isExporting) return
        val choice = settings.template
        val canvas = settings.templateCanvas
        val kind = if (choice.id == ExportTemplateId.STICKER) {
            `in`.shvms.trackme.analytics.ExportArtifactKind.STICKER
        } else {
            `in`.shvms.trackme.analytics.ExportArtifactKind.IMAGE
        }
        isExporting = true
        exportFailure = null
        val renderStartedAt = android.os.SystemClock.elapsedRealtime()
        scope.launch(Dispatchers.Default) {
            runCatching {
                val bitmap = renderAggregateTemplate(
                    context = context,
                    routes = templateRoutes(settings.privacyTrim),
                    legs = templateLegs(choice.place),
                    choice = choice,
                    canvas = canvas,
                    widthPx = canvas.widthPx,
                    strings = strings,
                    imperial = imperial,
                    dateLine = aggregateDateLine,
                ) ?: error("aggregate template render returned no bitmap")
                writeTemplatePng(context, bitmap, routes.first().ride.ride.id, choice.id).also { bitmap.recycle() }
            }.onSuccess { file ->
                `in`.shvms.trackme.analytics.AnalyticsManager.trackExportRendered(
                    kind = kind,
                    success = true,
                    durationMillis = android.os.SystemClock.elapsedRealtime() - renderStartedAt,
                    template = choice.id.analyticsValue,
                )
                if (share) {
                    withContext(Dispatchers.Main) {
                        runCatching {
                            shareExportedArtifact(
                                context = context,
                                file = file,
                                kind = kind,
                                chooserTitle = strings.shareImage,
                            )
                        }.onSuccess {
                            isExporting = false
                            onDismiss()
                        }.onFailure {
                            isExporting = false
                            exportFailure = ExportPreviewFailure.Save
                        }
                    }
                } else if (shouldUseGalleryDocumentPicker()) {
                    withContext(Dispatchers.Main) {
                        pendingGalleryFile = file
                        val launched = tryLaunchGalleryDocument {
                            gallerySaveLauncher.launch(galleryImageDisplayName("Aggregate"))
                        }
                        if (!launched) {
                            pendingGalleryFile = null
                            isExporting = false
                            exportFailure = ExportPreviewFailure.Save
                        }
                    }
                } else {
                    val saved = saveComparisonImage(context, file)
                    withContext(Dispatchers.Main) {
                        isExporting = false
                        if (saved) {
                            messenger.show("Saved to gallery")
                            onDismiss()
                        } else {
                            exportFailure = ExportPreviewFailure.Save
                        }
                    }
                }
            }.onFailure { error ->
                `in`.shvms.trackme.analytics.AnalyticsManager.trackExportRendered(
                    kind = kind,
                    success = false,
                    durationMillis = android.os.SystemClock.elapsedRealtime() - renderStartedAt,
                    failureReason = error::class.simpleName,
                    template = choice.id.analyticsValue,
                )
                withContext(Dispatchers.Main) {
                    isExporting = false
                    exportFailure = ExportPreviewFailure.Render
                }
            }
        }
    }

    fun exportPreview(settings: ExportPreviewSettings, share: Boolean) {
        if (settings.mode == ExportPreviewMode.Templates && templatesSupport != null) {
            exportTemplate(settings, share)
            return
        }
        val map = previewMapInstance
        if (map == null || isExporting) {
            messenger.show(strings.compareRidesMapNotReady)
            return
        }
        isExporting = true
        exportFailure = null

        // Re-rendered at the selected ratio's true pixel size rather than screenshotting the
        // preview view, which produced an image whose resolution depended on screen density. The
        // framing is the preview's own camera, with its zoom converted to the larger frame.
        val previewCamera = map.cameraPosition
        val (exportWidth, exportHeight) = settings.exportSize
        val exportRoutes = routes
            .map { route -> if (settings.privacyTrim) route else route.copy(points = route.ride.points) }
        if (exportRoutes.none { it.points.isNotEmpty() }) {
            isExporting = false
            messenger.show(strings.compareRidesMapNotReady)
            return
        }
        val exportConnectors = comparisonConnectors(exportRoutes)
        val exportMarkerSize = ExportRenderScale.markerSize(exportWidth)
        val exportStroke = ExportRenderScale.routeStroke(exportWidth)
        val overlay = comparisonOverlayPlan(
            settings.statsOverlay, settings.showLegend, exportRoutes, strings.rideHistoryTitle, exportWidth, exportHeight,
        )

        captureOffscreenMap(
            context = context,
            widthPx = exportWidth,
            heightPx = exportHeight,
            mapType = settings.mapType,
            configure = { exportMap ->
                settings.mapStyle(context)?.let { exportMap.setMapStyle(it) }
                val allPoints = mutableListOf<LatLng>()
                exportRoutes.forEachIndexed { index, route ->
                    if (route.points.isEmpty()) return@forEachIndexed
                    val routeColor = comparisonRouteColors[index % comparisonRouteColors.size]
                    val latLngs = route.points.map { LatLng(it.presentationLatitude, it.presentationLongitude) }
                    allPoints += latLngs
                    exportMap.addPolyline(
                        PolylineOptions().addAll(latLngs).color(routeColor).width(exportStroke)
                    )
                    ExportMarkers.aggregate(settings.markerStyle, context, route.label, routeColor, exportMarkerSize)
                        ?.let { icon ->
                            exportMap.addMarker(
                                MarkerOptions().position(latLngs.first()).icon(icon).title(route.label)
                            )
                        }
                }
                if (settings.showSequence) {
                    exportConnectors.forEach { connector ->
                        exportMap.addPolyline(
                            PolylineOptions()
                                .add(
                                    LatLng(connector.from.presentationLatitude, connector.from.presentationLongitude),
                                    LatLng(connector.to.presentationLatitude, connector.to.presentationLongitude)
                                )
                                .color(android.graphics.Color.GRAY)
                                .width(exportStroke * 0.6f)
                                .pattern(listOf(Dot(), Gap(12f)))
                        )
                    }
                }
                // Before the camera moves: a camera is centred in the padded area, on both maps.
                exportMap.setPadding(0, overlay.mapPaddingTop, 0, overlay.mapPaddingBottom)
                exportMap.moveCamera(
                    if (previewFrameWidthPx > 0) {
                        CameraUpdateFactory.newLatLngZoom(
                            previewCamera.target,
                            comparisonExportZoom(previewCamera.zoom, previewFrameWidthPx, exportWidth),
                        )
                    } else {
                        val all = LatLngBounds.Builder().also { builder -> allPoints.forEach(builder::include) }.build()
                        CameraUpdateFactory.newLatLngBounds(all, overlay.routePadding)
                    }
                )
            }
        ) { snapshot, _ ->
            if (snapshot == null) {
                isExporting = false
                exportFailure = ExportPreviewFailure.Render
                return@captureOffscreenMap
            }
            scope.launch(Dispatchers.IO) {
                runCatching {
                    ComparisonImageExporter(
                        overlay = overlay,
                        darkTheme = settings.darkTheme,
                        typeface = TemplateTypeface.get(context),
                        onLightMap = isLightExportBasemap(settings.mapType, settings.darkTheme),
                    ).export(snapshot, context)
                }.onSuccess { file ->
                    if (share) {
                        withContext(Dispatchers.Main) {
                            runCatching {
                                shareExportedArtifact(
                                    context = context,
                                    file = file,
                                    kind = `in`.shvms.trackme.analytics.ExportArtifactKind.IMAGE,
                                    chooserTitle = strings.shareImage,
                                )
                            }.onSuccess {
                                isExporting = false
                                onDismiss()
                            }.onFailure {
                                isExporting = false
                                exportFailure = ExportPreviewFailure.Save
                            }
                        }
                    } else if (shouldUseGalleryDocumentPicker()) {
                        withContext(Dispatchers.Main) {
                            pendingGalleryFile = file
                            val launched = tryLaunchGalleryDocument {
                                gallerySaveLauncher.launch(galleryImageDisplayName("Aggregate"))
                            }
                            if (!launched) {
                                pendingGalleryFile = null
                                isExporting = false
                                exportFailure = ExportPreviewFailure.Save
                            }
                        }
                    } else {
                        val saved = saveComparisonImage(context, file)
                        withContext(Dispatchers.Main) {
                            isExporting = false
                            if (saved) {
                                messenger.show("Saved to gallery")
                                onDismiss()
                            } else {
                                exportFailure = ExportPreviewFailure.Save
                            }
                        }
                    }
                }.onFailure {
                    withContext(Dispatchers.Main) {
                        isExporting = false
                        exportFailure = ExportPreviewFailure.Render
                    }
                }
            }
        }
    }

    ExportPreviewDialog(
        surface = `in`.shvms.trackme.analytics.ExportSurface.MULTI_RIDE_COMPARE,
        title = strings.aggregatePreviewTitle,
        initialRatio = Pair(1, 1),
        initialMarkerStyle = ExportMarkerStyle.StartFinish,
        initialShowLegend = true,
        initialShowSequence = true,
        showAggregateControls = true,
        canExport = routes.any { it.ride.points.size >= 2 },
        routeHiddenWhenTrimmed = routes.any { it.points.isEmpty() && it.ride.points.size >= 2 },
        blockCustomExportWhenHidden = routes.all { it.points.isEmpty() },
        templates = templatesSupport,
        isExporting = isExporting,
        errorMessage = when (exportFailure) {
            ExportPreviewFailure.Render -> strings.exportRetryMessage
            ExportPreviewFailure.Save -> strings.exportFailed
            null -> null
        },
        onDismiss = onDismiss,
        onShare = { settings -> exportPreview(settings, share = true) },
        onSave = { settings -> exportPreview(settings, share = false) },
        onRetry = { settings -> exportPreview(settings, share = true) }
    ) { modifier, settings ->
        val previewRoutes = remember(routes, settings.privacyTrim) {
            routes.map { route ->
                if (settings.privacyTrim) route else route.copy(points = route.ride.points)
            }
        }
        val previewConnectors = remember(previewRoutes) { comparisonConnectors(previewRoutes) }
        val allLatLngs = remember(previewRoutes) {
            previewRoutes.flatMap { route -> route.points.map { LatLng(it.presentationLatitude, it.presentationLongitude) } }
        }
        if (allLatLngs.isEmpty()) {
            Box(modifier, contentAlignment = Alignment.Center) { Text(strings.compareRidesNoGps) }
        } else {
            val bounds = remember(allLatLngs) {
                LatLngBounds.Builder().also { builder -> allLatLngs.forEach(builder::include) }.build()
            }
            val cameraPositionState = rememberCameraPositionState {
                position = initialRouteCamera(allLatLngs, bounds)
            }
            BoxWithConstraints(modifier) {
                // Preview drawing scales from the preview's own pixel size so that what is on
                // screen and what lands in the file are the same picture — see ExportRenderScale.
                val density = LocalDensity.current
                val previewWidthPx = with(density) { maxWidth.roundToPx() }
                val previewHeightPx = with(density) { maxHeight.roundToPx() }
                val overlay = remember(
                    previewRoutes, settings.statsOverlay, settings.showLegend, strings.rideHistoryTitle, previewWidthPx, previewHeightPx
                ) {
                    comparisonOverlayPlan(
                        settings.statsOverlay, settings.showLegend, previewRoutes, strings.rideHistoryTitle, previewWidthPx, previewHeightPx,
                    )
                }
                val overlayTop = with(density) { overlay.mapPaddingTop.toDp() }
                val overlayBottom = with(density) { overlay.mapPaddingBottom.toDp() }

                // Keyed on the viewport, not only the routes: changing ratio reshapes the viewport,
                // and a fit computed for the previous shape leaves the routes cropped. Moving the
                // panel reshapes the part of it the routes may use, so that refits as well.
                var isPreviewMapLoaded by remember { mutableStateOf(false) }

                // Gated on the map actually being loaded, not on a 200ms guess.

                //

                // `newLatLngBounds` throws if the map has no size yet, and `moveSafely` swallows that by

                // design, so a fit that lost the race left the camera on `initialRouteCamera` -- an estimate

                // from the bounds span that caps at zoom 17. On a short urban route that is street level, and

                // the result was a preview showing the middle of the route with both ends running off the

                // frame, looking as though the polyline had been drawn incompletely.

                //

                // The remaining delay is for the resize on a ratio change to settle, not for the map to exist.

                LaunchedEffect(bounds, previewWidthPx, previewHeightPx, overlayTop, overlayBottom, isPreviewMapLoaded) {

                    if (!isPreviewMapLoaded) return@LaunchedEffect

                    if (previewWidthPx <= 0 || previewHeightPx <= 0) return@LaunchedEffect

                    kotlinx.coroutines.delay(120)
                    cameraPositionState.moveSafely {
                        CameraUpdateFactory.newLatLngBounds(bounds, overlay.routePadding)
                    }
                }

                val previewStroke = ExportRenderScale.routeStroke(previewWidthPx)
                val previewMarkerSize = ExportRenderScale.markerSize(previewWidthPx)

                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = cameraPositionState,
                    properties = MapProperties(
                        mapType = settings.mapType,
                        isTrafficEnabled = false,
                        mapStyleOptions = settings.mapStyle(context)
                    ),
                    // Rotation and tilt off: the export has no notion of a rotated frame, and every
                    // extra gesture the map claims is one more way a pan can be misread.
                    uiSettings = MapUiSettings(
                        zoomControlsEnabled = false,
                        compassEnabled = false,
                        rotationGesturesEnabled = false,
                        tiltGesturesEnabled = false,
                        mapToolbarEnabled = false
                    )
                    ,
                    contentPadding = PaddingValues(top = overlayTop, bottom = overlayBottom),
                    onMapLoaded = { isPreviewMapLoaded = true }
                ) {
                    MapEffect(previewWidthPx) { map ->
                        previewMapInstance = map
                        previewFrameWidthPx = previewWidthPx
                    }
                    previewRoutes.forEachIndexed { index, route ->
                        if (route.points.isEmpty()) return@forEachIndexed
                        val routeColor = comparisonRouteColors[index % comparisonRouteColors.size]
                        val latLngs = route.points.map { LatLng(it.presentationLatitude, it.presentationLongitude) }
                        Polyline(points = latLngs, color = Color(routeColor), width = previewStroke)
                        val markerIcon = remember(route.label, routeColor, previewMarkerSize, settings.markerStyle) {
                            ExportMarkers.aggregate(
                                settings.markerStyle, context, route.label, routeColor, previewMarkerSize
                            )
                        }
                        if (markerIcon != null) {
                            Marker(
                                state = remember(route.ride.ride.id) { MarkerState(position = latLngs.first()) },
                                icon = markerIcon,
                                title = route.label
                            )
                        }
                    }
                    if (settings.showSequence) {
                        previewConnectors.forEach { connector ->
                            Polyline(
                                points = listOf(
                                    LatLng(connector.from.presentationLatitude, connector.from.presentationLongitude),
                                    LatLng(connector.to.presentationLatitude, connector.to.presentationLongitude)
                                ),
                                color = Color.Gray,
                                width = previewStroke * 0.6f,
                                pattern = listOf(Dot(), Gap(12f))
                            )
                        }
                    }
                }
                TrackMeMapAttribution(
                    modifier = Modifier.align(Alignment.BottomStart),
                    bottomOffset = overlayBottom,
                    onLightMap = isLightExportBasemap(settings.mapType, settings.darkTheme),
                )
                overlay.panel?.let { panel -> ComparisonPanel(panel, settings.darkTheme) }
            }
        }
    }
}

/** The export's panel on screen: the same plan through the same drawing code, not a Compose copy of it. */
@Composable
private fun ComparisonPanel(panel: ComparisonOverlayPanel, darkTheme: Boolean) {
    val context = LocalContext.current
    val typeface = remember(context) { TemplateTypeface.get(context) }
    val size = with(LocalDensity.current) { DpSize(panel.width.toDp(), panel.height.toDp()) }
    Box(
        Modifier
            .offset { IntOffset(panel.left.roundToInt(), panel.top.roundToInt()) }
            .size(size)
            .semantics { contentDescription = panel.lines.joinToString("\n") }
            .drawBehind {
                translate(-panel.left, -panel.top) {
                    drawIntoCanvas { drawComparisonPanel(it.nativeCanvas, panel, darkTheme, typeface) }
                }
            }
    )
}

private fun saveComparisonImage(context: Context, file: java.io.File): Boolean =
    saveImageToGallery(context, file, "Aggregate")
