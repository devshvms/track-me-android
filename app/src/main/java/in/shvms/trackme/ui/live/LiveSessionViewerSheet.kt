package `in`.shvms.trackme.ui.live

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import `in`.shvms.trackme.domain.live.GeoPoint
import `in`.shvms.trackme.domain.live.LiveWatchCamera
import `in`.shvms.trackme.domain.live.LiveWatchLocationAccess
import `in`.shvms.trackme.domain.live.LiveWatchView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.animation.core.animateFloatAsState
import `in`.shvms.trackme.theme.LocalTrackMeMotion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.data.remote.LiveSessionFetchResult
import `in`.shvms.trackme.data.remote.LiveSessionSnapshot
import `in`.shvms.trackme.data.remote.LiveSessionViewerRepository
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.ui.components.animateSafely
import `in`.shvms.trackme.ui.components.moveSafely
import `in`.shvms.trackme.ui.components.rememberIsOffline
import `in`.shvms.trackme.ui.history.ExportMarkerStyle
import `in`.shvms.trackme.ui.history.ExportMarkers
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * TASK-366 / SCOPE_1.9.3: Native in-app Live Share Viewer.
 * Renders the rider's cyan breadcrumb polyline, start marker, rotated heading cone, and live stats.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveSessionViewerSheet(
    sessionId: String,
    repository: LiveSessionViewerRepository,
    imperial: Boolean,
    onDismiss: () -> Unit,
    liveRideEnabled: Boolean = false,
    groupSession: `in`.shvms.trackme.data.remote.GroupSessionState? = null,
    onSessionEnded: () -> Unit = {},
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val viewerId = remember(sessionId) { "android_${UUID.randomUUID()}" }
    val isJoinedRiderInSession by rememberUpdatedState(
        liveRideEnabled &&
            groupSession?.isActive == true &&
            (groupSession.liveSessionId == null || groupSession.liveSessionId == sessionId),
    )

    val cachedSnapshot: LiveSessionSnapshot? = remember(sessionId) { repository.getCachedSnapshot(sessionId) }
    var snapshot by remember(sessionId) { mutableStateOf<LiveSessionSnapshot?>(cachedSnapshot) }
    var isExpiredOrMissing by remember(sessionId) { mutableStateOf(false) }
    var errorMessage by remember(sessionId) { mutableStateOf<String?>(null) }
    var isLoading by remember(sessionId) { mutableStateOf(snapshot == null) }
    var isFollowingRider by rememberSaveable(sessionId) { mutableStateOf(true) }
    var lastUserInteractionEpochMs by remember(sessionId) { mutableStateOf<Long?>(System.currentTimeMillis()) }
    // TASK-474 (§14.1): watch view A (host) -> B (you) -> C (both) -> A.
    // Watcher location stays strictly in local memory and never leaves the device.
    var watchView by rememberSaveable(sessionId) { mutableStateOf(LiveWatchView.HOST) }
    var locationAccess by remember(sessionId) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        mutableStateOf(if (granted) LiveWatchLocationAccess.ALLOWED else LiveWatchLocationAccess.NOT_ASKED)
    }
    var watcherLocation by remember(sessionId) { mutableStateOf<LatLng?>(null) }
    var showLocationDeniedNotice by remember(sessionId) { mutableStateOf(false) }
    var locateTrigger by remember(sessionId) { mutableIntStateOf(0) }
    var hasCenteredInitially by rememberSaveable(sessionId) { mutableStateOf(cachedSnapshot != null) }
    var hasRenderedLocationInitially by rememberSaveable(sessionId) { mutableStateOf(cachedSnapshot != null) }
    var nowEpochMillis by remember(sessionId) { mutableLongStateOf(System.currentTimeMillis()) }
    var refreshTrigger by remember(sessionId) { mutableIntStateOf(0) }
    var lastTrackedLowBattery by remember(sessionId) { mutableStateOf<Int?>(null) }
    var continuousBearing by remember(sessionId) { mutableFloatStateOf(0f) }
    var hasInitializedBearing by remember(sessionId) { mutableStateOf(false) }
    var stoppedSinceEpochMs by remember(sessionId) { mutableStateOf<Long?>(null) }
    var isImperial by rememberSaveable(sessionId) { mutableStateOf(imperial) }
    val isOffline = rememberIsOffline()
    var wasOffline by remember(sessionId) { mutableStateOf(false) }
    var showReconnectedToast by remember(sessionId) { mutableStateOf(false) }

    LaunchedEffect(isOffline) {
        if (isOffline) {
            wasOffline = true
            showReconnectedToast = false
        } else if (wasOffline) {
            wasOffline = false
            errorMessage = null
            refreshTrigger++
            showReconnectedToast = true
            delay(3500)
            showReconnectedToast = false
        }
    }

    val isReducedMotion = remember {
        try {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }

    val motion = LocalTrackMeMotion.current
    val animatedBearing by animateFloatAsState(
        targetValue = continuousBearing,
        animationSpec = if (isReducedMotion) androidx.compose.animation.core.snap() else motion.spatialBounded.spec(),
        label = "viewer_heading_rotation",
    )

    // Lifecycle-aware polling: pauses completely when backgrounded and refreshes immediately on resume or retry.
    LaunchedEffect(sessionId, lifecycleOwner, refreshTrigger) {
        AnalyticsManager.trackLiveShareViewed(sessionId, surface = "in_app_viewer")
        var stopPolling = false
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (stopPolling) return@repeatOnLifecycle
            var consecutiveErrors = 0
            var consecutivePingErrors = 0
            var lastPingSentEpochMs = 0L
            var isPingInFlight = false
            // Clear any stale error message upon returning to foreground so fresh fetch displays cleanly (CIE-027)
            errorMessage = null
            while (isActive && !stopPolling) {
                nowEpochMillis = System.currentTimeMillis()
                val pollStartMs = System.currentTimeMillis()
                val res = repository.fetchSnapshot(sessionId)
                val pollLatencyMs = LiveSessionViewerRepository.computePollLatencyMs(pollStartMs, System.currentTimeMillis())
                val nextDelay = when (res) {
                    is LiveSessionFetchResult.Success -> {
                        if (LiveSessionViewerRepository.shouldSampleViewerHealth()) {
                            AnalyticsManager.trackLiveShareViewerHealthSampled(
                                sessionId = sessionId,
                                pollLatencyMs = pollLatencyMs,
                                statusCode = 200,
                                isActive = res.snapshot.isActive,
                                hasLocation = res.snapshot.lastLocation != null,
                                batteryLevel = LiveSessionViewerRepository.clampBatteryLevel(res.snapshot.lastLocation?.batteryLevel),
                                pointCount = res.snapshot.path.size,
                            )
                        }
                        consecutiveErrors = 0
                        snapshot = res.snapshot
                        isExpiredOrMissing = false
                        errorMessage = null
                        isLoading = false
                        if (!hasRenderedLocationInitially && res.snapshot.lastLocation != null) {
                            hasRenderedLocationInitially = true
                            AnalyticsManager.trackLiveShareLocationRendered(
                                sessionId = sessionId,
                                pathPoints = res.snapshot.path.size,
                                hasHeading = res.snapshot.lastLocation.headingDeg != null,
                                isStopped = !res.snapshot.isActive,
                            )
                        }
                        val battery = LiveSessionViewerRepository.clampBatteryLevel(res.snapshot.lastLocation?.batteryLevel)
                        if (res.snapshot.isActive && battery != null && battery <= 15 && battery != lastTrackedLowBattery) {
                            lastTrackedLowBattery = battery
                            AnalyticsManager.trackLiveShareViewerLowBattery(sessionId, battery)
                        }

                        // §14.1: Dragging the map stops following until the next GPS tap (no auto-resume timer).

                        val throttle = LiveSessionViewerRepository.evaluateSpectatorThrottleState(
                            isTripEnded = !res.snapshot.isActive,
                            isBackground = false,
                            lastInteractionEpochMs = lastUserInteractionEpochMs,
                            nowEpochMs = nowEpochMillis,
                            riderPowerSave = res.snapshot.lastLocation?.powerSaveMode == true,
                            riderBatteryLevel = res.snapshot.lastLocation?.batteryLevel,
                            basePollMs = 5_000L,
                            inactivityThresholdMs = 300_000L
                        )

                        // CIE-046: Time-gated presence pinging using computeViewerPingDelay so throttled viewers stay < 40s TTL and ping failures back off.
                        // Joined riders are counted on the group roster and must stop pinging as spectators (TASK-467).
                        if (res.snapshot.isActive &&
                            !isJoinedRiderInSession &&
                            !isPingInFlight &&
                            !LiveSessionViewerRepository.shouldSkipPresencePing(consecutiveErrors, isOnline = !isOffline)
                        ) {
                            val pingNowMs = System.currentTimeMillis()
                            val requiredPingDelayMs = LiveSessionViewerRepository.computeViewerPingDelay(
                                consecutivePingFailures = consecutivePingErrors,
                                isLowDataMode = false,
                                isBackground = false,
                                isViewerIdle = throttle.isInactive,
                            )
                            if (lastPingSentEpochMs == 0L || pingNowMs - lastPingSentEpochMs >= requiredPingDelayMs) {
                                lastPingSentEpochMs = pingNowMs
                                isPingInFlight = true
                                launch {
                                    try {
                                        val ok = repository.sendViewerPing(sessionId, viewerId)
                                        consecutivePingErrors = if (ok) 0 else consecutivePingErrors + 1
                                    } finally {
                                        isPingInFlight = false
                                    }
                                }
                            }
                        }

                        if (!res.snapshot.isActive) {
                            onSessionEnded()
                            stopPolling = true
                            break
                        }
                        throttle.pollDelayMs
                    }
                    LiveSessionFetchResult.NotFoundOrExpired -> {
                        if (consecutiveErrors == 0) {
                            AnalyticsManager.trackLiveShareViewerErrorLogged(
                                sessionId = sessionId,
                                errorCode = "not_found_or_expired",
                                statusCode = 404
                            )
                        }
                        isExpiredOrMissing = true
                        // One state from here on: ended at the last update, never "Live now".
                        LiveSessionViewerRepository.endedWhenMissing(snapshot, System.currentTimeMillis())?.let { ended ->
                            snapshot = ended
                            LiveSessionViewerRepository.cacheSnapshot(sessionId, ended)
                        }
                        isLoading = false
                        onSessionEnded()
                        stopPolling = true
                        break
                    }
                    is LiveSessionFetchResult.Error -> {
                        if (consecutiveErrors == 0) {
                            val errCode = LiveSessionViewerRepository.classifyViewerError(null, res.message)
                            AnalyticsManager.trackLiveShareViewerErrorLogged(
                                sessionId = sessionId,
                                errorCode = errCode,
                                statusCode = 0
                            )
                        }
                        consecutiveErrors++
                        errorMessage = res.message
                        isLoading = false
                        LiveSessionViewerRepository.computeViewerBackoffDelay(consecutiveErrors)
                    }
                }
                delay(nextDelay)
            }
        }
    }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(LatLng(20.5937, 78.9629), 4f)
    }

    var lastCameraTarget by remember(sessionId) { mutableStateOf<LatLng?>(null) }

    LaunchedEffect(cameraPositionState.isMoving) {
        if (
            cameraPositionState.isMoving &&
            cameraPositionState.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE
        ) {
            isFollowingRider = false
            lastCameraTarget = null
            lastUserInteractionEpochMs = System.currentTimeMillis()
        }
    }

    val watcherPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            locationAccess = LiveWatchLocationAccess.ALLOWED
            watchView = LiveWatchView.YOU
            isFollowingRider = true
            showLocationDeniedNotice = false
            lastUserInteractionEpochMs = System.currentTimeMillis()
            locateTrigger++
            AnalyticsManager.trackLiveWatchLocate(LiveWatchView.YOU, LiveWatchLocationAccess.ALLOWED)
        } else {
            locationAccess = LiveWatchLocationAccess.DENIED
            watchView = LiveWatchView.HOST
            isFollowingRider = true
            showLocationDeniedNotice = true
            lastUserInteractionEpochMs = System.currentTimeMillis()
            locateTrigger++
            AnalyticsManager.trackLiveWatchLocate(LiveWatchView.HOST, LiveWatchLocationAccess.DENIED)
        }
    }

    LaunchedEffect(showLocationDeniedNotice) {
        if (showLocationDeniedNotice) {
            delay(5_000L)
            showLocationDeniedNotice = false
        }
    }

    // Keep watcher GPS strictly on-device while B or C is active and permission is granted.
    DisposableEffect(context, lifecycleOwner, locationAccess, watchView) {
        if (locationAccess != LiveWatchLocationAccess.ALLOWED || watchView == LiveWatchView.HOST) {
            return@DisposableEffect onDispose {}
        }
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            return@DisposableEffect onDispose {}
        }
        val fused = LocationServices.getFusedLocationProviderClient(context)
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                watcherLocation = LatLng(loc.latitude, loc.longitude)
            }
        }
        try {
            fused.lastLocation.addOnSuccessListener { loc ->
                if (loc != null && watcherLocation == null) {
                    watcherLocation = LatLng(loc.latitude, loc.longitude)
                }
            }
            val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 3_000L)
                .setMinUpdateIntervalMillis(2_000L)
                .build()
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (_: SecurityException) {
            locationAccess = LiveWatchLocationAccess.DENIED
            watchView = LiveWatchView.HOST
            showLocationDeniedNotice = true
        }
        onDispose {
            runCatching { fused.removeLocationUpdates(callback) }
        }
    }

    val currentLatLng = snapshot?.lastLocation?.let { LatLng(it.lat, it.lng) }
    LaunchedEffect(currentLatLng, watcherLocation, watchView, isFollowingRider, locateTrigger) {
        if (!isFollowingRider && hasCenteredInitially) return@LaunchedEffect
        val hostGeo = currentLatLng?.let { GeoPoint(it.latitude, it.longitude) }
        val youGeo = watcherLocation?.let { GeoPoint(it.latitude, it.longitude) }
        val boundsPoints = LiveWatchCamera.pointsForBounds(watchView, hostGeo, youGeo)
        if (boundsPoints.isEmpty()) return@LaunchedEffect

        val lastInteraction = lastUserInteractionEpochMs
        val isSpectatorIdle = lastInteraction != null &&
            (System.currentTimeMillis() - lastInteraction) >= 300_000L
        val shouldAnimate = !isReducedMotion && !isSpectatorIdle

        if (boundsPoints.size >= 2) {
            val boundsBuilder = LatLngBounds.Builder()
            boundsPoints.forEach { boundsBuilder.include(LatLng(it.lat, it.lng)) }
            val bounds = boundsBuilder.build()
            lastCameraTarget = null
            if (shouldAnimate) {
                cameraPositionState.animateSafely {
                    CameraUpdateFactory.newLatLngBounds(bounds, 120)
                }
            } else {
                cameraPositionState.moveSafely {
                    CameraUpdateFactory.newLatLngBounds(bounds, 120)
                }
            }
            hasCenteredInitially = true
        } else {
            val target = LatLng(boundsPoints.first().lat, boundsPoints.first().lng)
            val shouldMove = !hasCenteredInitially || locateTrigger > 0 || LiveSessionViewerRepository.shouldAnimateCamera(
                lastTargetLat = lastCameraTarget?.latitude,
                lastTargetLng = lastCameraTarget?.longitude,
                newTargetLat = target.latitude,
                newTargetLng = target.longitude,
            )
            if (shouldMove) {
                lastCameraTarget = target
                val zoom = cameraPositionState.position.zoom.coerceAtLeast(15.5f)
                if (shouldAnimate) {
                    cameraPositionState.animateSafely {
                        CameraUpdateFactory.newLatLngZoom(target, zoom)
                    }
                } else {
                    cameraPositionState.moveSafely {
                        CameraUpdateFactory.newLatLngZoom(target, zoom)
                    }
                }
                hasCenteredInitially = true
            }
        }
    }

    val startIcon = remember { runCatching { ExportMarkers.start(ExportMarkerStyle.StartFinish, 44) }.getOrNull() }
    val finishIcon = remember { runCatching { ExportMarkers.finish(ExportMarkerStyle.StartFinish, 44) }.getOrNull() }
    val headingIcon = remember { runCatching { createHeadingConeMarkerBitmap() }.getOrNull() }
    val stationaryDotIcon = remember { runCatching { createStationaryDotMarkerBitmap() }.getOrNull() }
    val pausedDotIcon = remember { runCatching { createPausedDotMarkerBitmap() }.getOrNull() }
    val watcherYouIcon = remember(strings.navYou) {
        runCatching { createWatcherYouMarkerBitmap(strings.navYou.ifBlank { "You" }) }.getOrNull()
    }

    val lastLoc = snapshot?.lastLocation
    val isRiderPaused = snapshot?.isRiderPaused == true
    val ageSeconds = remember(lastLoc?.timestampIso, nowEpochMillis) {
        LiveSessionViewerRepository.ageSeconds(lastLoc?.timestampIso, nowEpochMillis)
    }
    val isStaleSignal = remember(snapshot?.isActive, lastLoc?.timestampIso, nowEpochMillis) {
        snapshot?.isStaleSignal(nowEpochMillis) == true
    }
    val isDelayedUpdate = remember(snapshot?.isActive, isRiderPaused, lastLoc?.powerSaveMode, lastLoc?.timestampIso, isStaleSignal, nowEpochMillis) {
        snapshot?.isActive == true && !isRiderPaused && !isStaleSignal && LiveSessionViewerRepository.isDelayedUpdate(
            powerSaveMode = lastLoc?.powerSaveMode == true,
            timestampIso = lastLoc?.timestampIso,
            nowEpochMillis = nowEpochMillis,
        )
    }

    val lastLocEpochMs = remember(lastLoc?.timestampIso) {
        LiveSessionViewerRepository.parseTimestampMs(lastLoc?.timestampIso)
    }

    LaunchedEffect(lastLoc?.speedKmh, lastLocEpochMs) {
        stoppedSinceEpochMs = LiveSessionViewerRepository.computeStoppedSinceEpochMs(
            speedKmh = lastLoc?.speedKmh,
            previousStoppedSinceMs = stoppedSinceEpochMs,
            lastLocationTimestampEpochMs = lastLocEpochMs,
            nowEpochMillis = nowEpochMillis,
        )
    }

    val speedStatus = remember(lastLoc?.speedKmh, stoppedSinceEpochMs, nowEpochMillis, isImperial, strings) {
        LiveSessionViewerRepository.evaluateSpeedOrStopped(
            speedKmh = lastLoc?.speedKmh,
            stoppedSinceEpochMs = stoppedSinceEpochMs,
            nowEpochMillis = nowEpochMillis,
            useMiles = isImperial,
            strings = strings,
        )
    }

    val concludedSummary = remember(snapshot, isImperial, nowEpochMillis, strings) {
        val ended = snapshot?.takeIf { !it.isActive }
        // The server's time-limit reason is English; read the localized line instead.
        ended?.let { if (it.isTimeLimitReached) it.copy(stopReason = strings.liveViewerTimeLimitNotice) else it }
            ?.concludedSummary(useMiles = isImperial, nowEpochMillis = nowEpochMillis)
    }

    LaunchedEffect(snapshot?.lastLocation?.headingDeg, speedStatus.isStationary, isRiderPaused) {
        if (isRiderPaused) return@LaunchedEffect
        val target = snapshot?.lastLocation?.headingDeg ?: return@LaunchedEffect
        if (!hasInitializedBearing) {
            continuousBearing = target
            hasInitializedBearing = true
        } else if (LiveSessionViewerRepository.shouldUpdateBearing(continuousBearing, target, speedStatus.isStationary)) {
            continuousBearing = LiveSessionViewerRepository.computeContinuousBearing(continuousBearing, target)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        val titleText = snapshot?.username?.let { rider ->
                            String.format(Locale.getDefault(), strings.liveViewerTitle, rider)
                        } ?: strings.liveViewerLoading
                        Text(
                            text = titleText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = strings.close)
                        }
                    },
                    actions = {
                        val currentSnapshot = snapshot
                        IconButton(
                            onClick = {
                                val riderName = currentSnapshot?.username?.trim()?.takeIf { it.isNotBlank() }
                                val browserUrl = LiveSessionViewerRepository.buildShareUrl(AppConfig.LIVE_SHARE_BASE_URL, sessionId, riderName)
                                val shareMessage = LiveSessionViewerRepository.formatLiveShareMessage(
                                    username = riderName,
                                    shareUrl = browserUrl,
                                    nameTemplate = strings.liveViewerShareMessageWithName,
                                    fallbackTemplate = strings.liveViewerShareMessageFallback
                                )
                                AnalyticsManager.trackLiveShareViewerShareClicked(sessionId)
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, strings.liveViewerShareRideSubject)
                                    putExtra(Intent.EXTRA_TEXT, shareMessage)
                                }
                                runCatching {
                                    context.startActivity(Intent.createChooser(sendIntent, strings.liveViewerShareRide))
                                }
                            },
                            modifier = Modifier.semantics {
                                contentDescription = strings.liveViewerShareRideA11y
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        val currentUnitText = if (isImperial) "mph" else "km/h"
                        TextButton(
                            onClick = { isImperial = !isImperial },
                            modifier = Modifier.semantics {
                                role = Role.Button
                                contentDescription = String.format(Locale.getDefault(), strings.liveViewerToggleUnitsA11y, currentUnitText)
                            },
                        ) {
                            Text(
                                text = currentUnitText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    val pathLatLng = remember(snapshot?.path) {
                        snapshot?.path.orEmpty().map { LatLng(it.lat, it.lng) }
                    }
                    GoogleMap(
                        modifier = Modifier.fillMaxSize(),
                        cameraPositionState = cameraPositionState,
                        uiSettings = MapUiSettings(
                            zoomControlsEnabled = false,
                            compassEnabled = true,
                            myLocationButtonEnabled = false,
                        ),
                    ) {
                        if (pathLatLng.size >= 2) {
                            val renderPath = remember(pathLatLng) {
                                LiveSessionViewerRepository.decimateLatLngs(pathLatLng, epsilonMeters = 3.5, minPointsThreshold = 200)
                            }
                            Polyline(
                                points = renderPath,
                                color = Color(0xFF06B6D4),
                                width = 10f,
                                geodesic = true,
                            )
                        }
                        pathLatLng.firstOrNull()?.let { startPoint ->
                            Marker(
                                state = MarkerState(position = startPoint),
                                icon = startIcon,
                                anchor = Offset(0.5f, 0.5f),
                                title = snapshot?.username,
                            )
                        }
                        currentLatLng?.let { livePoint ->
                            val isEnded = snapshot?.isActive == false
                            val isPausedMarker = isRiderPaused && !isEnded
                            val isStationary = speedStatus.isStationary
                            val hasHeading = lastLoc?.headingDeg != null && !isEnded && !isStationary && !isPausedMarker
                            val markerIcon = when {
                                isEnded -> finishIcon ?: (stationaryDotIcon ?: headingIcon)
                                isPausedMarker -> pausedDotIcon ?: (stationaryDotIcon ?: headingIcon)
                                hasHeading -> headingIcon
                                else -> stationaryDotIcon ?: headingIcon
                            }
                            Marker(
                                state = MarkerState(position = livePoint),
                                icon = markerIcon,
                                rotation = if (hasHeading) animatedBearing else 0f,
                                flat = !isEnded,
                                anchor = Offset(0.5f, 0.5f),
                                title = if (isEnded) {
                                    snapshot?.destination?.takeIf { it.isNotBlank() } ?: snapshot?.username
                                } else {
                                    snapshot?.username
                                },
                            )
                        }
                        if (locationAccess == LiveWatchLocationAccess.ALLOWED && watchView != LiveWatchView.HOST) {
                            watcherLocation?.let { youPoint ->
                                Marker(
                                    state = MarkerState(position = youPoint),
                                    icon = watcherYouIcon,
                                    anchor = Offset(0.18f, 0.5f),
                                    title = strings.navYou,
                                )
                            }
                        }
                        if (liveRideEnabled && groupSession != null && groupSession.isActive) {
                            groupSession.positions.forEach { memberPos ->
                                Marker(
                                    state = MarkerState(position = LatLng(memberPos.lat, memberPos.lng)),
                                    title = memberPos.uid.take(6),
                                )
                            }
                        }
                    }

                    if (liveRideEnabled) {
                        val liveMeta = snapshot?.liveRide
                        val countsText = `in`.shvms.trackme.domain.live.LiveRideCopy.formatCounts(
                            activity = liveMeta?.activity ?: `in`.shvms.trackme.domain.live.LiveRideActivity.CYCLE,
                            riders = liveMeta?.counts?.riders ?: if (groupSession?.isActive == true) groupSession.roster.size else null,
                            watchers = liveMeta?.counts?.watchers,
                            strings = strings,
                        )
                        if (countsText != null && snapshot?.isActive != false) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(12.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
                                tonalElevation = 4.dp,
                            ) {
                                Text(
                                    text = countsText,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    if (isLoading && snapshot == null) {
                        Surface(
                            modifier = Modifier.align(Alignment.Center),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                Text(
                                    text = strings.liveViewerLoading,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    } else if (isExpiredOrMissing || (snapshot != null && !snapshot!!.isActive)) {
                        val noticeText = liveViewerEndedNotice(snapshot, isExpiredOrMissing, strings)
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(12.dp)
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    contentDescription = concludedSummary?.a11yText ?: noticeText
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 4.dp,
                        ) {
                            Text(
                                text = noticeText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    } else if (errorMessage != null && snapshot == null) {
                        val errorBannerA11y = "${errorMessage.orEmpty()}. ${strings.retry}"
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(12.dp)
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    contentDescription = errorBannerA11y
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            tonalElevation = 4.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = errorMessage.orEmpty(),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                FilledTonalButton(
                                    onClick = { refreshTrigger++ },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(30.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.onErrorContainer,
                                        contentColor = MaterialTheme.colorScheme.errorContainer,
                                    ),
                                ) {
                                    Text(
                                        text = strings.retry,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    } else if (snapshot?.isActive == true && currentLatLng == null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(12.dp),
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            tonalElevation = 4.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = strings.liveViewerWaitingFirstFix,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (isOffline && snapshot != null) {
                                val offlineA11y = strings.liveViewerNetworkOfflineToast
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                                    tonalElevation = 6.dp,
                                    shadowElevation = 4.dp,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                    ),
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = offlineA11y
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = strings.liveViewerNetworkOfflineToast,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else if (showReconnectedToast && snapshot != null) {
                                val reconnectedA11y = strings.liveViewerNetworkReconnectedToast
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                                    tonalElevation = 6.dp,
                                    shadowElevation = 4.dp,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                                    ),
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = reconnectedA11y
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudDone,
                                            contentDescription = null,
                                            tint = Color(0xFF10B981),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = strings.liveViewerNetworkReconnectedToast,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else if (isStaleSignal && currentLatLng != null) {
                                val staleA11y = "${strings.liveViewerSignalPausedBanner}. ${strings.retry}"
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                                    tonalElevation = 4.dp,
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = staleA11y
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Warning,
                                            contentDescription = null,
                                            tint = Color(0xFFEF4444),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = strings.liveViewerSignalPausedBanner,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        IconButton(
                                            onClick = { refreshTrigger++ },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = strings.retry,
                                                tint = Color(0xFFEF4444),
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            } else if (errorMessage != null) {
                                val reconnectingA11y = "${strings.liveViewerReconnecting}. ${strings.retry}"
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color(0xFFF59E0B).copy(alpha = 0.95f),
                                    tonalElevation = 4.dp,
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = reconnectingA11y
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = strings.liveViewerReconnecting,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF1F2937),
                                        )
                                        FilledTonalButton(
                                            onClick = { refreshTrigger++ },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.height(26.dp),
                                            colors = ButtonDefaults.filledTonalButtonColors(
                                                containerColor = Color.White.copy(alpha = 0.9f),
                                                contentColor = Color(0xFF1F2937),
                                            ),
                                        ) {
                                            Text(
                                                text = strings.retry,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
                            }

                            if (isRiderPaused && !isStaleSignal && currentLatLng != null) {
                                val isAutoPause = snapshot?.effectivePauseReason == "auto"
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                    border = BorderStroke(1.dp, Color(0xFF94A3B8).copy(alpha = 0.55f)),
                                    tonalElevation = 4.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics { liveRegion = LiveRegionMode.Polite },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PauseCircle,
                                            contentDescription = null,
                                            tint = Color(0xFF64748B),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = if (isAutoPause) {
                                                strings.liveViewerRiderAutoPausedBanner
                                            } else {
                                                strings.liveViewerRiderPausedBanner
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }

                            // CIE-022 / CIE-037: Low battery warning banner (<15%) with TalkBack liveRegion announcement
                            val battery = LiveSessionViewerRepository.clampBatteryLevel(lastLoc?.batteryLevel)
                            val isLowBattery = battery != null && battery <= 15 && snapshot?.isActive == true
                            if (isLowBattery && currentLatLng != null) {
                                val lowBatteryBannerText = String.format(Locale.getDefault(), strings.liveViewerLowBatteryBanner, battery)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                                    tonalElevation = 4.dp,
                                    modifier = Modifier.semantics {
                                        liveRegion = LiveRegionMode.Polite
                                        contentDescription = lowBatteryBannerText
                                    },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.BatteryAlert,
                                            contentDescription = null,
                                            tint = Color(0xFFEF4444),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = lowBatteryBannerText,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // TASK-474 (§14.1, Product 16:07): single round GPS button (A host -> B you -> C both).
                    // Fit route button removed. Privacy note shows in B and C; denied notice shows in A.
                    if (currentLatLng != null || pathLatLng.size >= 2 || watcherLocation != null) {
                        WatchMapControlsOverlay(
                            watchView = watchView,
                            locationAccess = locationAccess,
                            hostName = snapshot?.username,
                            showLocationDeniedNotice = showLocationDeniedNotice,
                            onLocateClick = {
                                if (LiveWatchCamera.needsPermissionPrompt(watchView, locationAccess)) {
                                    watcherPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                        ),
                                    )
                                } else {
                                    val nextView = LiveWatchCamera.next(watchView, locationAccess)
                                    watchView = nextView
                                    isFollowingRider = true
                                    lastUserInteractionEpochMs = System.currentTimeMillis()
                                    if (locationAccess == LiveWatchLocationAccess.DENIED) {
                                        showLocationDeniedNotice = true
                                    }
                                    locateTrigger++
                                    AnalyticsManager.trackLiveWatchLocate(nextView, locationAccess)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 3.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val currentSnapshot = snapshot
                        val active = currentSnapshot?.isActive == true
                        val destinationText = currentSnapshot?.destination?.takeIf { it.isNotBlank() }
                        val deadlineStatus = if (active) currentSnapshot?.deadlineStatus(nowEpochMillis) else null
                        val currentUnitText = if (isImperial) "mph" else "km/h"

                        // Row 1: Status pills (Live / Paused / Ended + Signal paused / Delayed) + Updated freshness
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val rowRiderPaused = active && currentSnapshot?.isRiderPaused == true && !isStaleSignal
                            val rowPauseReason = currentSnapshot?.effectivePauseReason
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                if (currentSnapshot != null || isExpiredOrMissing) {
                                    val primaryBg = when {
                                        rowRiderPaused -> Color(0xFF94A3B8).copy(alpha = 0.20f)
                                        active -> Color(0xFF06B6D4).copy(alpha = 0.16f)
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    }
                                    val primaryFg = when {
                                        rowRiderPaused -> MaterialTheme.colorScheme.onSurfaceVariant
                                        active -> Color(0xFF06B6D4)
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    val primaryIcon = if (rowRiderPaused) Icons.Default.PauseCircle else Icons.Default.Sensors
                                    val primaryLabel = when {
                                        rowRiderPaused && rowPauseReason == "auto" -> strings.liveViewerRiderAutoPausedBadge
                                        rowRiderPaused -> strings.liveViewerRiderPausedBadge
                                        active -> strings.liveViewerActiveBadge
                                        else -> strings.liveViewerEndedBadge
                                    }
                                    val primaryA11y = when {
                                        rowRiderPaused && rowPauseReason == "auto" -> strings.liveViewerRiderAutoPausedA11y
                                        rowRiderPaused -> strings.liveViewerRiderPausedA11y
                                        else -> ""
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = primaryBg,
                                        modifier = Modifier.semantics(mergeDescendants = true) {
                                            if (primaryA11y.isNotEmpty()) {
                                                contentDescription = primaryA11y
                                            }
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = primaryIcon,
                                                contentDescription = null,
                                                tint = primaryFg,
                                                modifier = Modifier.size(13.dp),
                                            )
                                            Text(
                                                text = primaryLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = primaryFg,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                if (isStaleSignal) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = Color(0xFFEF4444).copy(alpha = 0.16f),
                                        modifier = Modifier.semantics {
                                            contentDescription = strings.liveViewerSignalPausedA11y
                                        },
                                    ) {
                                        Text(
                                            text = strings.liveViewerSignalPausedBadge,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFFEF4444),
                                            maxLines = 1,
                                        )
                                    }
                                } else if (!rowRiderPaused && isDelayedUpdate) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                                        modifier = Modifier.semantics {
                                            contentDescription = strings.liveViewerDelayedBadgeA11y
                                        },
                                    ) {
                                        Text(
                                            text = strings.liveViewerDelayedBadge,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFFD97706),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            if (ageSeconds != null) {
                                val ageLabel = if (ageSeconds < 60) "${ageSeconds}s" else "${ageSeconds / 60}m"
                                Row(
                                    modifier = Modifier.semantics(mergeDescendants = true) {},
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Schedule,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = String.format(Locale.getDefault(), strings.liveViewerUpdatedAgo, ageLabel),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        // Optional Route Context Line: Destination + Deadline/ETA pill
                        if (destinationText != null || deadlineStatus != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (destinationText != null) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .semantics(mergeDescendants = true) {
                                                contentDescription = String.format(Locale.getDefault(), strings.liveViewerDestinationA11y, destinationText)
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Flag,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp),
                                            tint = Color(0xFF06B6D4),
                                        )
                                        Text(
                                            text = destinationText,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.width(1.dp))
                                }
                                deadlineStatus?.let { deadline ->
                                    val deadlineColor = if (deadline.isOverdue) Color(0xFFD97706) else Color(0xFF4338CA)
                                    val deadlineBg = if (deadline.isOverdue) Color(0xFFFEF3C7) else Color(0xFFEEF2FF)
                                    val deadlineLabel = if (deadline.isOverdue) {
                                        String.format(Locale.getDefault(), strings.liveViewerOverdueBy, deadline.timeFormatted)
                                    } else {
                                        String.format(Locale.getDefault(), strings.liveViewerExpectedBy, deadline.timeFormatted)
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = deadlineBg,
                                        modifier = Modifier.semantics(mergeDescendants = true) {
                                            contentDescription = deadlineLabel
                                        },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (deadline.isOverdue) Icons.Default.Warning else Icons.Default.Schedule,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp),
                                                tint = deadlineColor,
                                            )
                                            Text(
                                                text = deadlineLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = deadlineColor,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Row 2: Full-width unclipped telemetry metrics (no buttons competing in the same row)
                        val isEnded = currentSnapshot?.isActive == false
                        val isPausedRider = currentSnapshot?.isRiderPaused == true && !isEnded
                        val pauseReason = currentSnapshot?.effectivePauseReason
                        val avgSpeedStr = concludedSummary?.avgSpeedStr
                        val pausedSpeedLabel = if (pauseReason == "auto") {
                            strings.liveViewerRiderAutoPausedBadge
                        } else {
                            strings.liveViewerRiderPausedBadge
                        }
                        val pausedSpeedA11y = if (pauseReason == "auto") {
                            strings.liveViewerRiderAutoPausedA11y
                        } else {
                            strings.liveViewerRiderPausedA11y
                        }
                        val speedDisplay = when {
                            isEnded && avgSpeedStr != null -> "${strings.avgSpeed} $avgSpeedStr"
                            isPausedRider -> pausedSpeedLabel
                            else -> speedStatus.displayText
                        }
                        val speedA11y = when {
                            isEnded && avgSpeedStr != null ->
                                "${strings.avgSpeed}: $avgSpeedStr. ${String.format(Locale.getDefault(), strings.liveViewerToggleUnitsA11y, currentUnitText)}"
                            isPausedRider -> pausedSpeedA11y
                            else ->
                                "${speedStatus.a11yText}. ${String.format(Locale.getDefault(), strings.liveViewerToggleUnitsA11y, currentUnitText)}"
                        }
                        val speedIconTint = if (isPausedRider) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF06B6D4)
                        val durationText = currentSnapshot?.formatDuration(nowEpochMillis) ?: "0m"
                        val totalDistance = currentSnapshot?.totalDistanceMeters ?: 0.0
                        val distanceText = currentSnapshot?.formatDistance(useMiles = isImperial)
                            ?: UnitFormatter.rideDistance(totalDistance, isImperial)
                        val batteryLevelClamped = lastLoc?.batteryLevel?.let { LiveSessionViewerRepository.clampBatteryLevel(it) }
                        val cellBg = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)

                        val durationA11y = String.format(Locale.getDefault(), strings.liveViewerDurationLabel, durationText)
                        val distanceA11y = "${String.format(Locale.getDefault(), strings.liveViewerDistanceLabel, distanceText)}. ${String.format(Locale.getDefault(), strings.liveViewerToggleUnitsA11y, currentUnitText)}"
                        val toggleUnits = { isImperial = !isImperial }

                        if (batteryLevelClamped != null) {
                            val isLowBattery = batteryLevelClamped <= 15
                            val batteryColor = if (isLowBattery) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            val batteryA11y = if (isLowBattery) {
                                String.format(Locale.getDefault(), strings.liveViewerBatteryLowA11y, batteryLevelClamped)
                            } else {
                                String.format(Locale.getDefault(), strings.liveViewerBatteryA11y, batteryLevelClamped)
                            }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TelemetryMetricChip(
                                        icon = Icons.Default.Speed,
                                        label = speedDisplay,
                                        a11yDescription = speedA11y,
                                        cellColor = cellBg,
                                        iconTint = speedIconTint,
                                        fontWeight = FontWeight.Bold,
                                        onClick = toggleUnits,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TelemetryMetricChip(
                                        icon = Icons.Default.Timer,
                                        label = durationText,
                                        a11yDescription = durationA11y,
                                        cellColor = cellBg,
                                        iconTint = Color(0xFF06B6D4),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TelemetryMetricChip(
                                        icon = Icons.Default.Route,
                                        label = distanceText,
                                        a11yDescription = distanceA11y,
                                        cellColor = cellBg,
                                        iconTint = MaterialTheme.colorScheme.primary,
                                        onClick = toggleUnits,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TelemetryMetricChip(
                                        icon = if (isLowBattery) Icons.Default.BatteryAlert else Icons.Default.BatteryStd,
                                        label = "$batteryLevelClamped%",
                                        a11yDescription = batteryA11y,
                                        cellColor = cellBg,
                                        iconTint = if (isLowBattery) batteryColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                        textColor = batteryColor,
                                        fontWeight = if (isLowBattery) FontWeight.Bold else FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TelemetryMetricChip(
                                    icon = Icons.Default.Speed,
                                    label = speedDisplay,
                                    a11yDescription = speedA11y,
                                    cellColor = cellBg,
                                    iconTint = speedIconTint,
                                    fontWeight = FontWeight.Bold,
                                    onClick = toggleUnits,
                                    modifier = Modifier.weight(1.25f),
                                )
                                TelemetryMetricChip(
                                    icon = Icons.Default.Timer,
                                    label = durationText,
                                    a11yDescription = durationA11y,
                                    cellColor = cellBg,
                                    iconTint = Color(0xFF06B6D4),
                                    modifier = Modifier.weight(0.9f),
                                )
                                TelemetryMetricChip(
                                    icon = Icons.Default.Route,
                                    label = distanceText,
                                    a11yDescription = distanceA11y,
                                    cellColor = cellBg,
                                    iconTint = MaterialTheme.colorScheme.primary,
                                    onClick = toggleUnits,
                                    modifier = Modifier.weight(0.95f),
                                )
                            }
                        }

                        // Row 3: Full-width viewer actions (Directions + Open in browser; Share stays once in TopAppBar)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val currentLocation = currentSnapshot?.lastLocation
                            if (currentLocation != null) {
                                FilledTonalButton(
                                    onClick = {
                                        AnalyticsManager.trackLiveShareDirectionsClicked(sessionId, "google_maps")
                                        val directionsUrl = LiveSessionViewerRepository.buildDirectionsUrl(currentLocation.lat, currentLocation.lng, "google_maps")
                                        if (directionsUrl != null) {
                                            val gmmIntentUri = Uri.parse("google.navigation:q=${currentLocation.lat},${currentLocation.lng}")
                                            val mapIntent = Intent(Intent.ACTION_VIEW, gmmIntentUri).apply {
                                                setPackage("com.google.android.apps.maps")
                                            }
                                            runCatching {
                                                context.startActivity(mapIntent)
                                            }.onFailure {
                                                runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(directionsUrl)))
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = strings.liveViewerDirectionsA11y
                                        },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Navigation,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = strings.groupDirections,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    val riderName = currentSnapshot?.username?.trim()?.takeIf { it.isNotBlank() }
                                    val browserUrl = LiveSessionViewerRepository.buildShareUrl(AppConfig.LIVE_SHARE_BASE_URL, sessionId, riderName)
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(browserUrl)))
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = strings.liveViewerOpenInBrowserA11y
                                    },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = strings.liveViewerOpenInBrowser,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun createPausedDotMarkerBitmap(): BitmapDescriptor {
    val size = 72
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(72, 148, 163, 184)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 24f, haloPaint)

    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(71, 85, 105)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 17f, borderPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(148, 163, 184)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 13f, fillPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

private fun createHeadingConeMarkerBitmap(): BitmapDescriptor {
    val size = 96
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f

    // Forward translucent heading cone pointing UP (0 deg = North, Marker rotation rotates clockwise)
    val conePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(72, 6, 182, 212)
        style = Paint.Style.FILL
    }
    val conePath = Path().apply {
        moveTo(cx, cy)
        lineTo(cx - 26f, 6f)
        lineTo(cx + 26f, 6f)
        close()
    }
    canvas.drawPath(conePath, conePaint)

    // White halo ring
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 18f, haloPaint)

    // Cyan directional dot
    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(6, 182, 212)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 13f, dotPaint)

    // Crisp white directional triangle pointing forward
    val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    val arrowPath = Path().apply {
        moveTo(cx, cy - 9f)
        lineTo(cx - 6f, cy + 5f)
        lineTo(cx, cy + 2f)
        lineTo(cx + 6f, cy + 5f)
        close()
    }
    canvas.drawPath(arrowPath, arrowPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

private fun createStationaryDotMarkerBitmap(): BitmapDescriptor {
    val size = 64
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f

    // Outer subtle translucent pulse ring
    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(48, 6, 182, 212)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 22f, ringPaint)

    // White halo ring
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 15f, haloPaint)

    // Solid cyan center dot
    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(6, 182, 212)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(cx, cy, 11f, dotPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/**
 * Matches WatchYou.jpg / WatchAll.jpg: translucent halo + dark dot + white "You" pill to the right.
 */
private fun createWatcherYouMarkerBitmap(label: String): BitmapDescriptor {
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(15, 23, 42)
        textSize = 26f
        isFakeBoldText = true
    }
    val textWidth = textPaint.measureText(label)
    val dotCenterX = 28f
    val pillLeft = dotCenterX + 26f
    val pillWidth = textWidth + 28f
    val width = (pillLeft + pillWidth + 8f).toInt()
    val height = 56
    val cy = height / 2f
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    // Translucent outer halo around watcher dot
    canvas.drawCircle(dotCenterX, cy, 22f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(64, 100, 116, 139)
        style = Paint.Style.FILL
    })
    canvas.drawCircle(dotCenterX, cy, 11f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    })
    canvas.drawCircle(dotCenterX, cy, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(15, 23, 42)
        style = Paint.Style.FILL
    })

    // White pill label beside dot
    val pillRect = RectF(pillLeft, cy - 18f, pillLeft + pillWidth, cy + 18f)
    canvas.drawRoundRect(pillRect, 18f, 18f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.FILL
    })
    val fm = textPaint.fontMetrics
    val textY = cy - (fm.ascent + fm.descent) / 2f
    canvas.drawText(label, pillLeft + 14f, textY, textPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/**
 * TASK-474 (SCOPE_1.9.8 §14.1, WatchYou.jpg / WatchAll.jpg):
 * Single round bottom-right GPS button plus optional privacy note (B/C) or location-off notice (A).
 */
@Composable
internal fun WatchMapControlsOverlay(
    watchView: LiveWatchView,
    locationAccess: LiveWatchLocationAccess,
    hostName: String?,
    showLocationDeniedNotice: Boolean,
    onLocateClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val showPrivacy = LiveWatchCamera.showsPrivacyNote(watchView, locationAccess)
    val a11yLabel = LiveWatchCamera.accessibilityLabel(watchView, locationAccess, hostName, strings)
    val icon = if (watchView == LiveWatchView.BOTH) {
        Icons.Default.CenterFocusStrong
    } else {
        Icons.Default.MyLocation
    }
    val iconTint = when (watchView) {
        LiveWatchView.YOU, LiveWatchView.BOTH -> Color(0xFF046EB8)
        LiveWatchView.HOST -> MaterialTheme.colorScheme.onSurface
    }

    Box(modifier = modifier) {
        val noticeText = when {
            showLocationDeniedNotice -> strings.liveWatchLocationOff
            showPrivacy -> strings.liveWatchLocationNote
            else -> null
        }
        if (noticeText != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 14.dp, end = 76.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                tonalElevation = 2.dp,
                shadowElevation = 2.dp,
            ) {
                Text(
                    text = noticeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Surface(
            onClick = onLocateClick,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
                .size(48.dp)
                .semantics {
                    role = Role.Button
                    contentDescription = a11yLabel
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun TelemetryMetricChip(
    icon: ImageVector,
    label: String,
    a11yDescription: String,
    cellColor: Color,
    iconTint: Color,
    modifier: Modifier = Modifier,
    textColor: Color = Color.Unspecified,
    fontWeight: FontWeight = FontWeight.SemiBold,
    onClick: (() -> Unit)? = null,
) {
    val semanticModifier = if (onClick != null) {
        modifier
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = a11yDescription
            }
    } else {
        modifier.semantics(mergeDescendants = true) {
            contentDescription = a11yDescription
        }
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cellColor,
        modifier = semanticModifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = iconTint,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = fontWeight,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The notice over an ended or missing share. A time limit reads the localized line, not the
 * server's English; a share that went missing never claims the rider ended it.
 */
internal fun liveViewerEndedNotice(
    snapshot: LiveSessionSnapshot?,
    isExpiredOrMissing: Boolean,
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
): String = when {
    snapshot?.isTimeLimitReached == true -> strings.liveViewerTimeLimitNotice
    else -> snapshot?.stopReason?.takeIf { it.isNotBlank() }
        ?: snapshot?.endReason?.takeIf { it.isNotBlank() }
        ?: if (isExpiredOrMissing) strings.liveViewerExpiredNotice else strings.liveViewerRiderEndedNotice
}
