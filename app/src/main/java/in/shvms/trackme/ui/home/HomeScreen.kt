package `in`.shvms.trackme.ui.home

import androidx.compose.material3.SnackbarDuration
import `in`.shvms.trackme.ui.components.TrackMeMapAttribution
import `in`.shvms.trackme.ui.components.isLightExportBasemap
import `in`.shvms.trackme.ui.components.icon
import `in`.shvms.trackme.ui.components.rememberMessenger
import `in`.shvms.trackme.ui.components.rememberMapStyle
import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import java.util.Locale
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache
import `in`.shvms.trackme.theme.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.isActive
import androidx.core.content.ContextCompat
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.BuildConfig
import `in`.shvms.trackme.service.TrackingState
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.maps.android.compose.*
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.ContentCopy
import `in`.shvms.trackme.data.remote.LiveShareStatus
import `in`.shvms.trackme.domain.live.runLiveShareExpiryWatchdog
import android.os.SystemClock
import kotlinx.coroutines.delay
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import kotlinx.coroutines.launch
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.ui.home.components.ActiveRideHudPanel
import `in`.shvms.trackme.ui.home.components.ActiveRideMapStatusColumn
import `in`.shvms.trackme.ui.home.components.LiveShareBroadcastHudPanel
import `in`.shvms.trackme.ui.home.components.LiveShareSetupSheet
import `in`.shvms.trackme.ui.home.components.QuickActivityModeStrip
import `in`.shvms.trackme.ui.home.components.RadialStartRideButton
import `in`.shvms.trackme.ui.home.components.resolveQuickActivityModeTap
import `in`.shvms.trackme.ui.home.components.shouldAutoExpandQuickActivityModes
import `in`.shvms.trackme.domain.quickstart.QuickStartRequest
import `in`.shvms.trackme.ui.components.animateSafely
import `in`.shvms.trackme.ui.components.rememberIsOffline
import `in`.shvms.trackme.ui.components.visibleBoundsOrNull
import `in`.shvms.trackme.domain.group.GroupPresencePolicy
import `in`.shvms.trackme.domain.group.RiderStatusCodec
import `in`.shvms.trackme.ui.home.components.GroupPresenceHost
import `in`.shvms.trackme.ui.home.components.pauseDurationBucket
import `in`.shvms.trackme.ui.home.components.SeverityBadgeMarker
import `in`.shvms.trackme.ui.home.components.MarkerFreshness
import `in`.shvms.trackme.ui.home.components.RideCameraPolicy
import `in`.shvms.trackme.ui.home.components.MapLayerHorizontalDrawerButton
import `in`.shvms.trackme.ui.home.components.MapControlCircleButton
import `in`.shvms.trackme.ui.home.components.GroupMapButton
import `in`.shvms.trackme.ui.home.components.PiPModePolicy
import `in`.shvms.trackme.ui.home.components.toPiPRideState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import `in`.shvms.trackme.ui.home.components.MemberMarkerPolicy
import `in`.shvms.trackme.ui.home.components.rememberMemberAvatarCache
import `in`.shvms.trackme.ui.home.components.rememberHeadingTailBuffer
import `in`.shvms.trackme.domain.group.HeadingTail
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberMarkerState
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.domain.permissions.NotificationPermissionPolicy
import `in`.shvms.trackme.analytics.RideStartAbortMethod
import `in`.shvms.trackme.analytics.ActivityStartMethod
import `in`.shvms.trackme.domain.home.HomePresentationMode
import `in`.shvms.trackme.domain.home.HomePresentationModePolicy
import `in`.shvms.trackme.domain.map.CameraFollowPolicy
import `in`.shvms.trackme.domain.map.CameraMoveCause
import com.google.maps.android.compose.CameraMoveStartedReason

/**
 * Bridges the Maps SDK's reason enum onto the platform-neutral cause [CameraFollowPolicy] reasons
 * about (§7: iOS reads a different MapKit signal, but the observable rule is identical).
 *
 * `DEVELOPER_ANIMATION` is our own `animateSafely` — including the follow move itself — so it must
 * never read as a gesture, or follow would switch itself off on its first move.
 */
private fun CameraMoveStartedReason.toMoveCause(): CameraMoveCause = when (this) {
    CameraMoveStartedReason.GESTURE -> CameraMoveCause.USER_GESTURE
    CameraMoveStartedReason.DEVELOPER_ANIMATION, CameraMoveStartedReason.API_ANIMATION ->
        CameraMoveCause.APP_ANIMATION
    else -> CameraMoveCause.OTHER
}

private const val LAST_CAMERA_LAT_KEY = "last_camera_lat"
private const val LAST_CAMERA_LNG_KEY = "last_camera_lng"
private const val LAST_CAMERA_ZOOM_KEY = "last_camera_zoom"
internal const val RIDE_START_UNDO_MIN_GRACE_MILLIS = 1_500L
internal const val RIDE_START_UNDO_WINDOW_MILLIS = 10_000L

internal fun shouldShowRideStartUndo(
    elapsedDurationMillis: Long,
    distanceMeters: Float
): Boolean = elapsedDurationMillis in RIDE_START_UNDO_MIN_GRACE_MILLIS until RIDE_START_UNDO_WINDOW_MILLIS &&
    distanceMeters < `in`.shvms.trackme.service.TrackingService.JUNK_RIDE_DISTANCE_METERS

// Country-level fallback used before a location fix has ever been persisted (center
// of India); anything is better than the (0,0) world view.
private val DEFAULT_HOME_CAMERA_TARGET = com.google.android.gms.maps.model.LatLng(22.5937, 78.9629)

private fun lastKnownHomeCamera(prefs: android.content.SharedPreferences): CameraPosition {
    val lat = prefs.getFloat(LAST_CAMERA_LAT_KEY, Float.NaN)
    val lng = prefs.getFloat(LAST_CAMERA_LNG_KEY, Float.NaN)
    if (lat.isNaN() || lng.isNaN()) {
        return CameraPosition.fromLatLngZoom(DEFAULT_HOME_CAMERA_TARGET, 4.5f)
    }
    val zoom = prefs.getFloat(LAST_CAMERA_ZOOM_KEY, 15f)
    return CameraPosition.fromLatLngZoom(
        com.google.android.gms.maps.model.LatLng(lat.toDouble(), lng.toDouble()),
        zoom
    )
}

/** Unwrap the hosting Activity from a (possibly wrapped) Compose Context — for the B4 review flow. */
private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openAppSettings(context: android.content.Context) {
    val intent = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    intent.data = android.net.Uri.fromParts("package", context.packageName, null)
    context.startActivity(intent)
}

/**
 * TASK-446 (Product, 23 Dec, option A): the idle Home backdrop.
 *
 * TASK-244/249 faded the map itself to 10% and blurred it. Google's logo is drawn inside the map, so
 * it was faded and blurred with it, and the logo must stay legible (Maps Platform attribution). The
 * look is kept by drawing the map at full strength under the app background at 90%, which composes
 * to the same ~10% map, and clearing that scrim over a strip at the bottom of the map, where the logo
 * and the TrackMe mark sit. The dashboard stops above the strip, so no card covers it. The blur is
 * gone: it can't spare a logo that is drawn inside the map.
 */
internal object HomeIdleBackdrop {
    /** The app background's share over the map: 90%, so the map shows at ~10%, as it did. */
    const val SCRIM_ALPHA = 0.9f

    /** The clear strip at the map's bottom: Google's 20 dp mark on its 8 dp margin, plus 4 dp. */
    const val ATTRIBUTION_STRIP_DP = 32f

    /** The scrim fades out over this height just above the strip, instead of ending in a hard edge. */
    const val FADE_DP = 24f

    /** Gradient stops, top to bottom, as (fraction, scrim alpha) for a map [heightPx] tall. */
    fun scrimStops(heightPx: Float, density: Float): List<Pair<Float, Float>> {
        if (heightPx <= 0f || density <= 0f) return listOf(0f to SCRIM_ALPHA, 1f to SCRIM_ALPHA)
        val strip = (ATTRIBUTION_STRIP_DP * density / heightPx).coerceIn(0f, 1f)
        val clearFrom = 1f - strip
        val fade = (FADE_DP * density / heightPx).coerceIn(0f, clearFrom)
        return listOf(0f to SCRIM_ALPHA, (clearFrom - fade) to SCRIM_ALPHA, clearFrom to 0f, 1f to 0f)
    }
}

@Composable
fun HomeScreen(
    worldEnabled: Boolean = false,
    onSelectWorld: ((Boolean) -> Unit)? = null,
    onHomeShown: (Boolean) -> Unit = {},
    showWorldHint: Boolean = false,
    dismissWorldHint: () -> Unit = {},
    onOpenSettingsTab: () -> Unit = {},
    onOpenCommunity: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenProgress: () -> Unit = {},
    onOpenRideDetail: (Long) -> Unit = {},
    onOpenRideDetailWithExport: (Long) -> Unit = onOpenRideDetail,
    scrollToTopRequest: Int = 0,
    classicLayoutOn: Boolean = false,
    recapStats: `in`.shvms.trackme.domain.home.HomeRecapStats? = null,
    classicRecapReady: Boolean = false,
    onOpenRecap: (() -> Unit)? = null,
    onCloseRecap: (() -> Unit)? = null,
    viewModel: HomeViewModel = viewModel(
        factory = HomeViewModelFactory(
            (LocalContext.current.applicationContext as TrackMeApp).trackingManager,
            (LocalContext.current.applicationContext as TrackMeApp).authManager,
            (LocalContext.current.applicationContext as TrackMeApp).liveShareManager,
            (LocalContext.current.applicationContext as TrackMeApp).preferencesManager,
            (LocalContext.current.applicationContext as TrackMeApp).homeDashboardRepository,
            (LocalContext.current.applicationContext as TrackMeApp).firestoreSyncManager,
            (LocalContext.current.applicationContext as TrackMeApp).trustedWatchersRepository,
        )
    )
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    var showHomeSharing by rememberSaveable { mutableStateOf(false) }
    var pendingDirectLiveShareDuration by remember { mutableStateOf<Int?>(null) }
    var pendingDirectLiveShareNotifyOnEnd by remember { mutableStateOf(true) }
    var showFullRideHudForPrimaryShare by rememberSaveable { mutableStateOf(false) }
    var openSharesheetOnLiveShareReady by remember { mutableStateOf(false) }
    var pendingWatchOnlyNotice by rememberSaveable { mutableStateOf(false) }
    val messenger = rememberMessenger()
    val mapStyle = rememberMapStyle()
    val app = context.applicationContext as TrackMeApp
    val classicWeekGoal by remember(context) {
        `in`.shvms.trackme.domain.home.ClassicHomeLayout.observeWeeklyGoal(context)
    }.collectAsState(
        initial = `in`.shvms.trackme.domain.home.ClassicHomeLayout.readWeeklyGoal(context),
    )
    val imperialUnits by app.preferencesManager.unitSystem.collectAsState()
    val pipDashboardEnabled by app.preferencesManager.pipDashboardEnabled.collectAsState()
    val uiPreferences = remember {
        context.getSharedPreferences("ui_prefs", android.content.Context.MODE_PRIVATE)
    }
    var showDiscardRideDialog by remember { mutableStateOf(false) }
    var showDashboardPersonaPicker by rememberSaveable { mutableStateOf(false) }
    var dashboardSelectionCameFromPicker by rememberSaveable { mutableStateOf(false) }
    var hasRequestedStartRideUndo by remember { mutableStateOf(false) }
    var showV2MotionPermissionPrimer by rememberSaveable { mutableStateOf(false) }
    var showPreciseLocationDialog by remember { mutableStateOf(false) }
    var awaitingLocationDialog by remember { mutableStateOf(false) }
    var awaitingNotificationDialog by remember { mutableStateOf(false) }
    val showStandbyOneTapNotice by app.preferencesManager.showStandbyOneTapNotice.collectAsState()
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        )
    }
    fun hasCoarseLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val uiState by viewModel.uiState.collectAsState()
    val dashboardRoute by viewModel.dashboardRoute.collectAsState()
    val groupSession by app.groupSessionManager.state.collectAsState()
    val featureFlags by app.featureFlagsManager.flags.collectAsState()
    val rxLiveRide = featureFlags[`in`.shvms.trackme.data.remote.FeatureFlag.RX_LIVE_RIDE] == true
    val liveRideState by app.liveRideManager.state.collectAsState()
    val isOffline = rememberIsOffline()
    var explicitGroupMap by rememberSaveable { mutableStateOf(false) }
    val presentationMode = HomePresentationModePolicy.resolve(
        isTrackingIdle = uiState.trackingState == TrackingState.IDLE,
        explicitGroupMap = explicitGroupMap,
    )
    val locationPermissionRevokedNotice by app.locationPermissionRevokedNotice.collectAsState()
    var inviteClockMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(uiState.watcherInboxInvite) {
        val expiresAt = uiState.watcherInboxInvite?.expiresAt ?: return@LaunchedEffect
        val waitMs = (expiresAt.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0L)
        if (waitMs > 0L) delay(waitMs + 250L)
        inviteClockMillis = System.currentTimeMillis()
        viewModel.refreshWatcherInbox()
    }
    val activeWatcherInvite = uiState.watcherInboxInvite?.takeIf { invite ->
        invite.expiresAt == null || invite.expiresAt.toEpochMilli() > inviteClockMillis
    }
    // Keep the existing dashboard whenever it owns an actionable notice or a live session.
    val canSwitchHome = presentationMode == HomePresentationMode.IDLE_DASHBOARD &&
        !showDiscardRideDialog && !showStandbyOneTapNotice && !locationPermissionRevokedNotice &&
        !uiState.isStandbyActive && (rxLiveRide || activeWatcherInvite == null) &&
        uiState.liveShareState.status != LiveShareStatus.ACTIVE &&
        uiState.liveShareState.status != LiveShareStatus.STARTING
    val showWorld = worldEnabled && canSwitchHome
    val worldLanguage by app.preferencesManager.appLanguage.collectAsState()
    if (canSwitchHome && onSelectWorld != null) {
        `in`.shvms.trackme.ui.world.TrackHomeView(worldEnabled, onHomeShown)
    }
    val isInteractiveMap = presentationMode != HomePresentationMode.IDLE_DASHBOARD
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var isLifecycleVisible by remember { mutableStateOf(true) }
    var thermalLevel by remember { mutableStateOf(`in`.shvms.trackme.domain.tracking.ThermalLevel.NOMINAL) }
    val isInteractiveMapState = rememberUpdatedState(isInteractiveMap)
    val watchOnlyNoticeState = rememberUpdatedState(strings.liveRideWatchOnlyNotice)
    DisposableEffect(lifecycleOwner, context) {
        val powerManager = context.getSystemService(android.os.PowerManager::class.java)
        val thermalListener = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && powerManager != null) {
            android.os.PowerManager.OnThermalStatusChangedListener { status ->
                thermalLevel = `in`.shvms.trackme.domain.tracking.ThermalLevel.fromAndroidStatus(status)
            }.also { listener ->
                thermalLevel = `in`.shvms.trackme.domain.tracking.ThermalLevel.fromAndroidStatus(powerManager.currentThermalStatus)
                powerManager.addThermalStatusListener(listener)
            }
        } else {
            null
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            val nextVisible = when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START,
                androidx.lifecycle.Lifecycle.Event.ON_RESUME,
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE,
                -> true
                androidx.lifecycle.Lifecycle.Event.ON_STOP,
                -> false
                else -> isLifecycleVisible
            }
            isLifecycleVisible = nextVisible
            app.trackingManager.setMapVisible(isInteractiveMapState.value && nextVisible)
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (pendingWatchOnlyNotice) {
                    pendingWatchOnlyNotice = false
                    messenger.show(watchOnlyNoticeState.value, duration = SnackbarDuration.Long)
                }
                val fineNow = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                val coarseNow = hasCoarseLocationPermission()
                hasLocationPermission = fineNow
                if (fineNow) {
                    showPreciseLocationDialog = false
                }
                if (!awaitingLocationDialog) {
                    val prefs = app.preferencesManager
                    val prev = prefs.getLastReportedLocationPermission()
                    val activity = context.findActivity()
                    val shouldShowRationale = activity?.let {
                        androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
                            it,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                        )
                    } ?: false
                    val current = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.classifyLocationPermission(
                        fineGranted = fineNow,
                        coarseGranted = coarseNow,
                        hasAskedBefore = prefs.hasAskedLocationPermission(),
                        shouldShowRationale = shouldShowRationale,
                    )
                    if (prev != null && prev != current.wire) {
                        prefs.setLastReportedLocationPermission(current.wire)
                        AnalyticsManager.trackLocationPermissionResult(
                            result = current,
                            background = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.BackgroundLocationState.NOT_ASKED,
                            surface = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.PermissionSurface.SETTINGS_RETURN,
                        )
                    } else if (prev == null) {
                        prefs.setLastReportedLocationPermission(current.wire)
                    }
                }
                if (!awaitingNotificationDialog && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val prefs = app.preferencesManager
                    val prevNotif = prefs.getLastReportedNotificationPermission()
                    val notifGranted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    val currentNotif = if (notifGranted) {
                        `in`.shvms.trackme.analytics.Week1FunnelTelemetry.NotificationPermissionResult.GRANTED
                    } else {
                        `in`.shvms.trackme.analytics.Week1FunnelTelemetry.NotificationPermissionResult.DENIED
                    }
                    if (prevNotif != null && prevNotif != currentNotif.wire) {
                        prefs.setLastReportedNotificationPermission(currentNotif.wire)
                        AnalyticsManager.trackNotificationPermissionResult(
                            result = currentNotif,
                            surface = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.PermissionSurface.SETTINGS_RETURN,
                        )
                    } else if (prevNotif == null) {
                        prefs.setLastReportedNotificationPermission(currentNotif.wire)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            app.trackingManager.setMapVisible(false)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && thermalListener != null) {
                powerManager?.removeThermalStatusListener(thermalListener)
            }
        }
    }
    val mapGeometryGate = remember {
        `in`.shvms.trackme.domain.tracking.VisibleMapGeometryGate<com.google.android.gms.maps.model.LatLng>()
    }
    var wasMapVisible by remember { mutableStateOf(false) }
    val isMapVisibleNow = isInteractiveMap && isLifecycleVisible
    SideEffect {
        app.trackingManager.setMapVisible(isMapVisibleNow)
    }
    val renderBudget = remember(isMapVisibleNow, thermalLevel) {
        `in`.shvms.trackme.domain.tracking.MapPresentationPolicy.budget(isMapVisibleNow, thermalLevel)
    }
    val displayedPathPoints = remember(uiState.pathPoints, isMapVisibleNow, thermalLevel) {
        val forceReturn = isMapVisibleNow && !wasMapVisible
        wasMapVisible = isMapVisibleNow
        mapGeometryGate.update(
            source = uiState.pathPoints,
            isMapVisible = isMapVisibleNow,
            thermalLevel = thermalLevel,
            nowMillis = android.os.SystemClock.elapsedRealtime(),
            forceReturnFrame = forceReturn,
        )
    }
    val systemAnimationsEnabled = remember(context.contentResolver) {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) != 0f
    }
    val animationsEnabled = systemAnimationsEnabled && renderBudget.allowHeavyAnimations
    BackHandler(enabled = presentationMode == HomePresentationMode.EXPLICIT_GROUP_MAP) {
        explicitGroupMap = false
    }
    val recoveryNotice by app.recoveryNotice.collectAsState()
    // B1: durable one-shot post-ride reveal (null unless a good ride was just saved).
    val pendingReveal by app.pendingRevealStore.pending.collectAsState()
    // B2: weekly recap for a completed week (null unless one is pending on foreground).
    val weeklyRecap by app.weeklyRecap.collectAsState()
    // TASK-357: one-tap start request from a launcher shortcut or Quick Settings tile.
    val pendingQuickStart by app.pendingQuickStart.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = `in`.shvms.trackme.LocalSnackbarHostState.current
    var previousTrackingState by remember { mutableStateOf(uiState.trackingState) }

    LaunchedEffect(uiState.trackingState, pipDashboardEnabled) {
        if (previousTrackingState != TrackingState.IDLE && uiState.trackingState == TrackingState.IDLE) {
            explicitGroupMap = false
        }
        val justStarted = previousTrackingState == TrackingState.IDLE &&
            PiPModePolicy.isEligible(uiState.trackingState.toPiPRideState(), pipDashboardEnabled)
        if (justStarted && !uiPreferences.getBoolean("pip_ride_start_hint_seen", false)) {
            uiPreferences.edit().putBoolean("pip_ride_start_hint_seen", true).apply()
            snackbarHostState.showSnackbar(
                message = strings.pipRideStartHint,
                duration = SnackbarDuration.Long,
            )
        }
        if (uiState.trackingState == TrackingState.IDLE) {
            hasRequestedStartRideUndo = false
            showFullRideHudForPrimaryShare = false
        }
        previousTrackingState = uiState.trackingState
    }

    LaunchedEffect(uiState.liveShareState.status) {
        if (uiState.liveShareState.status == LiveShareStatus.IDLE) {
            showFullRideHudForPrimaryShare = false
        }
    }

    LaunchedEffect(groupSession.isActive) {
        if (!groupSession.isActive) explicitGroupMap = false
    }

    fun copyLiveShareLink(showToast: Boolean = true) {
        val shareLink = uiState.liveShareState.shareLink ?: return
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("Live Share Link", shareLink)
        clipboard.setPrimaryClip(clip)
        if (showToast) messenger.show(strings.linkCopied)
    }

    fun shareLiveShareLink() {
        val shareLink = uiState.liveShareState.shareLink ?: return
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, strings.liveShareButton)
            val message = String.format(Locale.getDefault(), strings.liveShareShareMessage, shareLink)
            putExtra(Intent.EXTRA_TEXT, message)
        }
        context.startActivity(Intent.createChooser(sendIntent, strings.liveShareButton))
    }

    fun copyLiveRideLink(
        showToast: Boolean = true,
        state: `in`.shvms.trackme.data.remote.LiveRideState = liveRideState,
        urlOverride: String? = null,
    ) {
        val shareLink = urlOverride ?: `in`.shvms.trackme.ui.live.effectiveShareUrl(
            shareLink = state.shareLink,
            sessionId = state.sessionId,
            allowJoin = state.allowsJoining,
        ) ?: return
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = android.content.ClipData.newPlainText("Live Ride Link", shareLink)
        clipboard.setPrimaryClip(clip)
        AnalyticsManager.trackLiveRideLinkShared(
            target = `in`.shvms.trackme.domain.live.LiveRideLinkShareTarget.COPY,
            ridersCount = state.ridersCount,
            watchersCount = state.watchersCount,
        )
        if (showToast) messenger.show(strings.linkCopied)
    }

    fun shareLiveRideLink(
        state: `in`.shvms.trackme.data.remote.LiveRideState = liveRideState,
        urlOverride: String? = null,
    ): Boolean {
        val shareLink = urlOverride ?: `in`.shvms.trackme.ui.live.effectiveShareUrl(
            shareLink = state.shareLink,
            sessionId = state.sessionId,
            allowJoin = state.allowsJoining,
        ) ?: return false
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, strings.liveRideTitle)
            val message = `in`.shvms.trackme.ui.live.formatLiveRideShareMessage(
                activity = state.activity,
                shareLink = shareLink,
                strings = strings,
            )
            putExtra(Intent.EXTRA_TEXT, message)
        }
        AnalyticsManager.trackLiveRideLinkShared(
            target = `in`.shvms.trackme.domain.live.LiveRideLinkShareTarget.SYSTEM_SHEET,
            ridersCount = state.ridersCount,
            watchersCount = state.watchersCount,
        )
        context.startActivity(Intent.createChooser(sendIntent, strings.liveRideTitle))
        return true
    }

    // §8's "clear notice", on Home as well as in the Community tab.
    //
    // Home is where a rider is actually looking, and it is where the loss is most confusing: the
    // group markers vanish and the group control disappears with them, so the one affordance that
    // could have explained it is the thing that just went away. Without this, the map simply goes
    // blank mid-ride.
    val groupEndNotice by app.groupSessionManager.endNotice.collectAsState()
    LaunchedEffect(groupEndNotice) {
        val notice = groupEndNotice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(
            message = `in`.shvms.trackme.ui.community.groupEndNoticeText(notice, strings),
            duration = SnackbarDuration.Long,
        )
        app.groupSessionManager.acknowledgeEndNotice()
    }

    LaunchedEffect(recoveryNotice) {
        val summary = recoveryNotice ?: return@LaunchedEffect
        val message = when {
            summary.recoveredCount > 0 && summary.discardedCount > 0 ->
                String.format(
                    java.util.Locale.getDefault(),
                    strings.rideRecoveryMixedNotice,
                    summary.recoveredCount,
                    summary.discardedCount
                )
            summary.recoveredCount > 0 ->
                String.format(
                    java.util.Locale.getDefault(),
                    strings.rideRecoveryNotice,
                    summary.recoveredCount
                )
            else ->
                String.format(
                    java.util.Locale.getDefault(),
                    strings.rideRecoveryDiscardNotice,
                    summary.discardedCount
                )
        }
        val offerBatterySettings = `in`.shvms.trackme.domain.notifications.RecoveryNotice.shouldOfferBatterySettings(
            recoveredCount = summary.recoveredCount,
            isIgnoringBatteryOptimizations = `in`.shvms.trackme.utils.BatteryOptimizationSettings.isIgnoringBatteryOptimizations(context),
        )
        if (offerBatterySettings) {
            AnalyticsManager.trackRecoveryBatteryGuardShown("snackbar")
        }
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = if (offerBatterySettings) strings.helpOpenBatterySettings else null,
            duration = SnackbarDuration.Long,
        )
        if (offerBatterySettings && result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
            AnalyticsManager.trackRecoveryBatterySettingsOpened("snackbar")
            `in`.shvms.trackme.utils.BatteryOptimizationSettings.open(context)
        }
        app.consumeRecoveryNotice()
    }

    // HomeViewModel is Context-free; it emits WHAT happened (service commands, live-share
    // outcomes) and this screen decides how to present it (Intent/Toast), since only the
    // screen legitimately holds a Context.
    LaunchedEffect(Unit) {
        viewModel.uiEvent.collect { event ->
            when (event) {
                is HomeViewModel.UiEvent.SendServiceCommand -> {
                    val intent = android.content.Intent(context, `in`.shvms.trackme.service.TrackingService::class.java).apply {
                        action = event.action
                    }
                    context.startService(intent)
                }
                HomeViewModel.UiEvent.LiveShareAuthRequired -> {
                    openSharesheetOnLiveShareReady = false
                    messenger.show(strings.liveShareAuthRequired, duration = SnackbarDuration.Long)
                }
                is HomeViewModel.UiEvent.LiveShareStarted -> {
                    copyLiveShareLink(showToast = false)
                    val msg = when {
                        event.notifiedWatchersCount > 0 -> String.format(
                            java.util.Locale.getDefault(),
                            strings.liveShareReadyAutoNotified,
                            event.notifiedWatchersCount,
                        )
                        event.isTrackingActive -> strings.liveShareReadyActive
                        else -> strings.liveShareReadyIdle
                    }
                    messenger.show(msg, duration = SnackbarDuration.Long)
                    if (openSharesheetOnLiveShareReady) {
                        openSharesheetOnLiveShareReady = false
                        shareLiveShareLink()
                    }
                }
                HomeViewModel.UiEvent.LiveShareAuthExpired -> {
                    openSharesheetOnLiveShareReady = false
                    messenger.show(strings.liveShareAuthExpired, duration = SnackbarDuration.Long)
                }
                is HomeViewModel.UiEvent.LiveShareRateLimited -> {
                    openSharesheetOnLiveShareReady = false
                    messenger.show(
                        `in`.shvms.trackme.data.remote.LiveShareManager.formatRateLimitedMessage(
                            strings = strings,
                            retryAfterSeconds = event.retryAfterSeconds,
                        ),
                        duration = SnackbarDuration.Long,
                    )
                }
                is HomeViewModel.UiEvent.LiveShareGracefulError -> {
                    openSharesheetOnLiveShareReady = false
                    messenger.show(event.message, duration = SnackbarDuration.Long)
                }
                HomeViewModel.UiEvent.LiveShareStopped ->
                    messenger.show(strings.liveShareStoppedToast)
            }
        }
    }

    val receiver = remember {
        object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                // B1: a good ride shows the reveal dialog instead of this toast. Keep the toast
                // only as the fallback confirmation for rides that earn no reveal (e.g. a
                // sub-threshold "junk" ride the user chose to save anyway).
                if (app.pendingRevealStore.pending.value == null) {
                    messenger.show(strings.rideSaved)
                }
            }
        }
    }

    // The single, truthful ride-end announcement. The service reports what actually happened;
    // this says it once, through the same messenger, so it replaces rather than stacks.
    LaunchedEffect(Unit) {
        app.trackingManager.rideEndOutcome.collect { outcome ->
            when (outcome) {
                `in`.shvms.trackme.service.RideEndOutcome.DISCARDED_NO_GPS ->
                    messenger.show(strings.rideDiscardedNoGps, duration = SnackbarDuration.Long)
                `in`.shvms.trackme.service.RideEndOutcome.DISCARDED_BY_USER ->
                    messenger.show(strings.rideDiscarded)
                `in`.shvms.trackme.service.RideEndOutcome.SAVE_FAILED ->
                    messenger.show(strings.rideSaveFailed, duration = SnackbarDuration.Long)
            }
        }
    }

    DisposableEffect(context) {
        val filter = android.content.IntentFilter("in.shvms.trackme.RIDE_SAVED")
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            context.unregisterReceiver(receiver)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            awaitingNotificationDialog = false
            val notifResult = if (granted) {
                `in`.shvms.trackme.analytics.Week1FunnelTelemetry.NotificationPermissionResult.GRANTED
            } else {
                `in`.shvms.trackme.analytics.Week1FunnelTelemetry.NotificationPermissionResult.DENIED
            }
            (context.applicationContext as? TrackMeApp)?.preferencesManager
                ?.setLastReportedNotificationPermission(notifResult.wire)
            AnalyticsManager.trackNotificationPermissionResult(
                result = notifResult,
                surface = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.PermissionSurface.START,
            )
            // Notification access is optional; ride tracking still proceeds. A grant in this
            // running process must subscribe immediately, not wait for another cold launch.
            if (granted) {
                (context.applicationContext as? TrackMeApp)?.let { app ->
                    `in`.shvms.trackme.service.notifications.BroadcastSubscription.sync(
                        app,
                        app.errorLogger,
                    )
                }
            }
        }
    )

    val activityRecognitionPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* V2 remains usable with GPS + motion when pedometer access is declined. */ },
    )

    LaunchedEffect(uiState.trackingState, uiState.selectedPersona) {
        if (!BuildConfig.DEBUG || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@LaunchedEffect
        val pedestrianRide = uiState.selectedPersona == RidePersona.WALK ||
            uiState.selectedPersona == RidePersona.RUN
        val alreadyAsked = uiPreferences.getBoolean("debug_v2_activity_recognition_asked", false)
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACTIVITY_RECOGNITION,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (uiState.trackingState == TrackingState.TRACKING && pedestrianRide &&
            !alreadyAsked && !granted
        ) {
            showV2MotionPermissionPrimer = true
        }
    }

    // TASK-284. Both ride-start paths used to ask whenever the permission was not granted, i.e.
    // on every single ride. Android 13+ makes the second denial permanent, so that nagged a rider
    // twice and then silently stopped working. One decision function, consulted by both paths, and
    // the ask is recorded the moment it is made — before the result comes back, because the rider
    // has been interrupted either way and a dismissed dialog is still an ask they had to deal with.
    //
    // Ride start never waits on this: the caller launches and proceeds, exactly as before.
    fun requestNotificationPermissionIfNeeded(): Boolean {
        val prefs = (context.applicationContext as? TrackMeApp)?.preferencesManager
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            if (prefs != null && !prefs.hasReportedNotificationNotRequired()) {
                prefs.markNotificationNotRequiredReported()
                AnalyticsManager.trackNotificationPermissionResult(
                    result = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.NotificationPermissionResult.NOT_REQUIRED,
                    surface = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.PermissionSurface.START,
                )
            }
            return false
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val should = NotificationPermissionPolicy.shouldRequest(
            sdkInt = Build.VERSION.SDK_INT,
            isGranted = granted,
            hasAskedBefore = prefs?.hasAskedNotificationPermission() ?: false,
        )
        if (should) {
            prefs?.markNotificationPermissionAsked()
            awaitingNotificationDialog = true
        }
        return should
    }

    var pendingStartPersona by remember { mutableStateOf<RidePersona?>(null) }

    fun launchDirectLiveShare(
        durationMinutes: Int,
        notifyWatchersOnEnd: Boolean = true,
    ) {
        if (groupSession.isActive) {
            messenger.show(strings.groupLiveShareBlocked, duration = SnackbarDuration.Long)
            return
        }
        if (!uiState.isAuthenticated) {
            messenger.show(strings.liveShareAuthRequired, duration = SnackbarDuration.Long)
            return
        }
        if (!hasLocationPermission) {
            pendingDirectLiveShareDuration = durationMinutes
            pendingDirectLiveShareNotifyOnEnd = notifyWatchersOnEnd
            pendingStartPersona = RidePersona.AUTO
            if (hasCoarseLocationPermission()) {
                showPreciseLocationDialog = true
            }
            return
        }
        if (requestNotificationPermissionIfNeeded()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        showFullRideHudForPrimaryShare = false
        val autoWatchers = uiState.trustedWatchers.filter { it.autoNotify }.take(5)
        openSharesheetOnLiveShareReady = autoWatchers.isEmpty()
        if (uiState.trackingState == TrackingState.IDLE) {
            viewModel.startTracking(RidePersona.AUTO)
        }
        viewModel.startLiveShare(
            durationMinutes = durationMinutes,
            stopOnRideEnd = true,
            watcherUids = autoWatchers.map { it.uid },
            isLiveSharePrimary = true,
            sharedWatcherNames = autoWatchers.map { it.displayName },
            notifyWatchersOnEnd = notifyWatchersOnEnd,
        )
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
        onResult = { permissions ->
            awaitingLocationDialog = false
            val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val hasCoarse = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                hasCoarseLocationPermission()
            val prefs = (context.applicationContext as? TrackMeApp)?.preferencesManager
            prefs?.markLocationPermissionAsked()
            val activity = context.findActivity()
            val shouldShowRationale = activity?.let {
                androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
                    it,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                )
            } ?: false
            val classified = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.classifyLocationPermission(
                fineGranted = granted,
                coarseGranted = hasCoarse,
                hasAskedBefore = true,
                shouldShowRationale = shouldShowRationale,
            )
            prefs?.setLastReportedLocationPermission(classified.wire)
            AnalyticsManager.trackLocationPermissionResult(
                result = classified,
                background = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.BackgroundLocationState.NOT_ASKED,
                surface = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.PermissionSurface.START,
            )
            hasLocationPermission = granted
            val persona = pendingStartPersona
            val directShareDuration = pendingDirectLiveShareDuration
            val directShareNotifyOnEnd = pendingDirectLiveShareNotifyOnEnd
            if (granted && directShareDuration != null) {
                pendingStartPersona = null
                pendingDirectLiveShareDuration = null
                showPreciseLocationDialog = false
                launchDirectLiveShare(directShareDuration, directShareNotifyOnEnd)
            } else if (granted && persona != null) {
                pendingStartPersona = null
                pendingDirectLiveShareDuration = null
                showPreciseLocationDialog = false
                if (requestNotificationPermissionIfNeeded()) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.startTracking(persona)
            } else if (!granted && hasCoarse && (persona != null || directShareDuration != null)) {
                // TASK-393: never fail silently on approximate-only location.
                showPreciseLocationDialog = true
            } else if (!granted && (persona != null || directShareDuration != null)) {
                pendingStartPersona = null
                pendingDirectLiveShareDuration = null
                showPreciseLocationDialog = false
                AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.PRE_COMMIT)
            }
        }
    )

    // The location AlertDialog below is the primer and sole trigger for the native
    // location prompt. Do not request permissions from a cold composition.

    // Seeded from the last persisted camera (country-level default before the first
    // fix) so the map never composes at the world view; rememberCameraPositionState
    // is saveable, so tab switches and rotation restore the live position instead.
    val cameraPositionState = rememberCameraPositionState {
        position = lastKnownHomeCamera(uiPreferences)
    }
    DisposableEffect(Unit) {
        onDispose {
            val position = cameraPositionState.position
            uiPreferences.edit()
                .putFloat(LAST_CAMERA_LAT_KEY, position.target.latitude.toFloat())
                .putFloat(LAST_CAMERA_LNG_KEY, position.target.longitude.toFloat())
                .putFloat(LAST_CAMERA_ZOOM_KEY, position.zoom)
                .apply()
        }
    }
    val fusedLocationClient = remember { LocationServices.getFusedLocationProviderClient(context) }

    // SCOPE_1.8.7 §6.1.6 #28 — sunset, from the coarse location the map already asked for.
    //
    // No network, no new permission and no new party receiving location: it follows from a date
    // and a position the app already has. That is the whole reason it ships while weather and AQI
    // (#29, #30) are deferred — those need a third-party call and a Data Safety change.
    //
    // Reuses the fix the camera already fetched rather than starting its own request. A second
    // location subscription for a line of text would be exactly the kind of thing a privacy-first
    // app should not do quietly.
    var minutesUntilSunset by remember { mutableStateOf<Int?>(null) }

    // §6.1.2 #10b — "This one takes you past Explorer."
    //
    // Recomputed when the chosen persona changes, because the answer depends on how long this rider
    // typically rides *this* activity. Purely local: a Room read and two pure functions, no network
    // and no new permission.
    //
    // In-app only, and that is a design constraint rather than an implementation detail. Scenario 10
    // — the same sentence as a scheduled notification — was cut for implying "go exert yourself now,
    // because the app is counting". The moment this line can reach someone who has not opened the
    // app, it becomes that.
    var startProximity by remember {
        mutableStateOf<`in`.shvms.trackme.domain.notifications.StartButtonProximity.Line?>(null)
    }
    LaunchedEffect(
        uiState.selectedDashboardPersona,
        uiState.trackingState,
        uiState.dashboardSummary.gamificationActiveDurationMillis,
    ) {
        startProximity = runCatching {
            val app = context.applicationContext as TrackMeApp
            val samples = `in`.shvms.trackme.data.local.RideHistoryProfileSource.samples(
                app.database.rideDao()
            )
            // The *gamification* pair, not the dashboard pair — the same distinction
            // `toGamificationFacts` makes. Imported rides appear everywhere else in the app and
            // earn nothing here, so counting them would promise a level this ride cannot reach.
            val snapshot = `in`.shvms.trackme.domain.gamification.GamificationEngine.deriveSnapshot(
                `in`.shvms.trackme.domain.gamification.GamificationFacts(
                    lifetimeActivityCount = uiState.dashboardSummary.gamificationActivityCount,
                    lifetimeActiveDurationMillis = uiState.dashboardSummary.gamificationActiveDurationMillis,
                )
            )
            `in`.shvms.trackme.domain.notifications.StartButtonProximity.line(
                minutesToNextLevel = snapshot.nextThresholdMinutes?.minus(snapshot.currentMinutes),
                nextLevelName = snapshot.nextLevelNameKey,
                typicalActiveMinutes = `in`.shvms.trackme.domain.notifications.RideHistoryProfile
                    .typicalActiveMinutes(samples, uiState.selectedDashboardPersona.name),
            )
        }.getOrNull()
    }

    var hasCenteredOnLocation by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(hasLocationPermission, isInteractiveMap) {
        if (isInteractiveMap && hasLocationPermission && !hasCenteredOnLocation && uiState.pathPoints.isEmpty()) {
            try {
                fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
                    if (loc != null) {
                        val now = java.util.Calendar.getInstance()
                        minutesUntilSunset = `in`.shvms.trackme.domain.notifications.SunsetCalculator
                            .minutesUntilSunset(
                                latitude = loc.latitude,
                                longitude = loc.longitude,
                                dayOfYear = now.get(java.util.Calendar.DAY_OF_YEAR),
                                minutesAfterLocalMidnightNow =
                                    now.get(java.util.Calendar.HOUR_OF_DAY) * 60 +
                                        now.get(java.util.Calendar.MINUTE),
                                utcOffsetMinutes = `in`.shvms.trackme.domain.notifications.SunsetCalculator
                                    .utcOffsetMinutes(java.util.TimeZone.getDefault(), System.currentTimeMillis()),
                            )
                        hasCenteredOnLocation = true
                        coroutineScope.launch {
                            cameraPositionState.animateSafely {
                                CameraUpdateFactory.newLatLngZoom(com.google.android.gms.maps.model.LatLng(loc.latitude, loc.longitude), 17f)
                            }
                        }
                    }
                }
            } catch (_: SecurityException) {}
        }
    }

    // --- Camera follow (§1, §0 contract 1) ----------------------------------------------------
    //
    // Follow is a MODE, not a behaviour. Before this, a LaunchedEffect re-fired on every GPS fix
    // and animated to the newest point at zoom 17 unconditionally, so it overrode both a pan and a
    // zoom within a second or two — worst precisely in a group, where zooming out to see everyone
    // got yanked back before the screen could be read.
    //
    // The 1.8 branch had independently grown its own `followCamera` flag with the same intent. It
    // is gone: this policy is the better of the two — extracted, unit-tested, and stated in terms
    // iOS can implement — and it also handles the roster-focus case below, which the inline
    // version did not. The 1.8 ride camera (tilt and heading) now layers on top of it rather than
    // competing with it.
    //
    // rememberSaveable, not remember: Q1.2 decides follow SURVIVES backgrounding, because the
    // rider's last explicit intent is the best guess at their next one.
    var isFollowingRider by rememberSaveable { mutableStateOf(true) }
    val isRecording = uiState.trackingState != TrackingState.IDLE
    // TASK-474 (SCOPE_1.9.8 §14.1): Group ride camera switches A (you) / B (group within 3 km)
    // every 5 s while following. Solo rides and groups with no rider within 3 km stay on A.
    val riderGeoPoint = uiState.pathPoints.lastOrNull()?.let {
        `in`.shvms.trackme.domain.live.GeoPoint(it.latitude, it.longitude)
    }
    val otherRiderGeoPoints = remember(groupSession.positions) {
        groupSession.positions.map { `in`.shvms.trackme.domain.live.GeoPoint(it.lat, it.lng) }
    }
    val hasNearbyGroup = isRecording &&
        groupSession.isActive &&
        `in`.shvms.trackme.domain.live.LiveRideGroupCamera.hasGroupView(riderGeoPoint, otherRiderGeoPoints)
    var groupCameraView by rememberSaveable {
        mutableStateOf(`in`.shvms.trackme.domain.live.LiveRideGroupView.YOU)
    }
    var groupCameraResetToken by remember { mutableIntStateOf(0) }
    val resolvedGroupCameraView = `in`.shvms.trackme.domain.live.LiveRideGroupCamera.resolved(
        groupCameraView,
        riderGeoPoint,
        otherRiderGeoPoints,
    )
    LaunchedEffect(isRecording, groupSession.isActive) {
        if (!isRecording || !groupSession.isActive) {
            groupCameraView = `in`.shvms.trackme.domain.live.LiveRideGroupView.YOU
        }
    }
    LaunchedEffect(hasNearbyGroup, isFollowingRider, isInteractiveMap, groupCameraResetToken) {
        if (!isInteractiveMap || !hasNearbyGroup || !isFollowingRider) return@LaunchedEffect
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            kotlinx.coroutines.delay(`in`.shvms.trackme.domain.live.LiveRideGroupCamera.SWITCH_INTERVAL_MS)
            groupCameraView = groupCameraView.other()
        }
    }

    // Arm on the way INTO a ride, edge-triggered. A level-triggered "recording implies following"
    // would re-arm on the next recomposition and reproduce the original defect with extra steps.
    var wasRecording by rememberSaveable { mutableStateOf(isRecording) }
    LaunchedEffect(isRecording) {
        if (CameraFollowPolicy.armsOnRecordingStart(wasRecording, isRecording)) {
            isFollowingRider = true
        }
        wasRecording = isRecording
    }

    // Any user gesture drops into free-look. Maps Compose already reports why the camera moved, so
    // this needs no touch interception — and our own animateSafely calls report
    // DEVELOPER_ANIMATION, so follow cannot switch itself off on its first move.
    LaunchedEffect(cameraPositionState.isMoving, cameraPositionState.cameraMoveStartedReason, isInteractiveMap) {
        if (isInteractiveMap && cameraPositionState.isMoving &&
            CameraFollowPolicy.releasesFollow(cameraPositionState.cameraMoveStartedReason.toMoveCause())
        ) {
            isFollowingRider = false
        }
    }

    // --- Roster tap → focus that member (§4) ---------------------------------------------------
    //
    // A one-shot, consumed as it is applied: §4 is explicit that it must clear, or coming back to
    // Home later would re-focus a member the rider has moved on from.
    //
    // focusedMemberUid outlives the consumption on purpose — it is what tells the marker below to
    // open its info window, and that has to survive the recomposition the camera move causes.
    val pendingMemberFocus by app.pendingMemberFocus.collectAsState()
    var focusedMemberUid by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingMemberFocus) {
        val focus = pendingMemberFocus ?: return@LaunchedEffect
        if (!`in`.shvms.trackme.domain.group.MemberFocusPolicy.shouldApply(focus)) return@LaunchedEffect
        if (!isInteractiveMap) {
            explicitGroupMap = true
            // Let the explicit-map state commit before the one-shot is consumed. Camera state is
            // hoisted, so the move can be prepared on this frame and the map receives it on mount.
            withFrameNanos { }
        }
        // §4: "focusing a member is a camera move that must NOT be immediately undone by follow-me.
        // It should put the camera into free-look, exactly as a manual pan would." Without this the
        // next GPS fix drags the camera straight back to the rider — §1's defect, wearing a hat.
        isFollowingRider = CameraFollowPolicy.onFocusedElsewhere()
        focusedMemberUid = focus.uid
        cameraPositionState.animateSafely {
            CameraUpdateFactory.newLatLngZoom(
                com.google.android.gms.maps.model.LatLng(focus.lat, focus.lng),
                CameraFollowPolicy.RECENTRE_ZOOM,
            )
        }
        app.consumePendingMemberFocus()
    }

    // Ride over: put the map back the way it was found.
    //
    // The 1.8 ride camera pitches and turns the map while recording, so without this the map keeps
    // a 45° pitch and the last leg's bearing after the ride ends, and the only way back is the
    // compass — the app appears to have permanently changed its map. IDLE only: GPS_LOST,
    // GPS_DISABLED and STORAGE_LOW are interrupted rides, not finished ones.
    //
    // Deliberately does NOT re-arm follow. §1 Q1.1 is "button only", and the next ride re-arms
    // through armsOnRecordingStart anyway, so touching the flag here would only weaken that rule.
    LaunchedEffect(uiState.trackingState, isInteractiveMap) {
        if (!isInteractiveMap) return@LaunchedEffect
        if (uiState.trackingState != TrackingState.IDLE) return@LaunchedEffect
        if (cameraPositionState.position.tilt <= 0.5f) return@LaunchedEffect
        cameraPositionState.animateSafely {
            CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder(cameraPositionState.position)
                    .tilt(0f)
                    .bearing(0f)
                    .build()
            )
        }
    }

    LaunchedEffect(uiState.pathPoints, isFollowingRider, isRecording, resolvedGroupCameraView, hasNearbyGroup) {
        if (!isInteractiveMap) return@LaunchedEffect
        if (hasNearbyGroup && resolvedGroupCameraView == `in`.shvms.trackme.domain.live.LiveRideGroupView.GROUP) {
            return@LaunchedEffect
        }
        val move = CameraFollowPolicy.moveFor(
            following = isFollowingRider,
            isRecording = uiState.trackingState == TrackingState.TRACKING,
            hasTarget = uiState.pathPoints.isNotEmpty(),
        )
        if (move == CameraFollowPolicy.FollowMove.KeepZoom) {
            val lastPoint = uiState.pathPoints.last()
            // Built FROM the current position, so zoom is carried over untouched. §1 is explicit
            // that a rider who zoomed out to 14 to see the group and is still following stays at
            // 14; the 1.8 branch's version forced zoom 17 here and reintroduced exactly that
            // defect. Only tilt and bearing are set, which is the ride camera's whole contribution.
            val tilt = when (uiState.trackingState) {
                TrackingState.TRACKING -> RideCameraPolicy.RIDING_TILT
                TrackingState.PAUSED -> RideCameraPolicy.PAUSED_TILT
                else -> cameraPositionState.position.tilt
            }
            val bearing = if (uiState.trackingState == TrackingState.TRACKING) {
                RideCameraPolicy.headingOf(uiState.pathPoints)
            } else {
                cameraPositionState.position.bearing
            }
            cameraPositionState.animateSafely {
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder(cameraPositionState.position)
                        .target(lastPoint)
                        .tilt(tilt)
                        .bearing(bearing)
                        .build()
                )
            }
        }
    }

    LaunchedEffect(resolvedGroupCameraView, hasNearbyGroup, isFollowingRider, isInteractiveMap, riderGeoPoint, otherRiderGeoPoints, groupCameraResetToken) {
        if (!isInteractiveMap || !isFollowingRider || !hasNearbyGroup) return@LaunchedEffect
        val you = riderGeoPoint ?: return@LaunchedEffect
        if (resolvedGroupCameraView == `in`.shvms.trackme.domain.live.LiveRideGroupView.GROUP) {
            val pts = `in`.shvms.trackme.domain.live.LiveRideGroupCamera.groupPoints(you, otherRiderGeoPoints)
            if (pts.size < 2) return@LaunchedEffect
            val builder = com.google.android.gms.maps.model.LatLngBounds.Builder()
            pts.forEach { builder.include(com.google.android.gms.maps.model.LatLng(it.lat, it.lng)) }
            cameraPositionState.animateSafely {
                CameraUpdateFactory.newLatLngBounds(builder.build(), 140)
            }
        } else {
            val target = com.google.android.gms.maps.model.LatLng(you.lat, you.lng)
            val tilt = when (uiState.trackingState) {
                TrackingState.TRACKING -> RideCameraPolicy.RIDING_TILT
                TrackingState.PAUSED -> RideCameraPolicy.PAUSED_TILT
                else -> cameraPositionState.position.tilt
            }
            val bearing = if (uiState.trackingState == TrackingState.TRACKING) {
                RideCameraPolicy.headingOf(uiState.pathPoints)
            } else {
                cameraPositionState.position.bearing
            }
            cameraPositionState.animateSafely {
                CameraUpdateFactory.newCameraPosition(
                    CameraPosition.Builder()
                        .target(target)
                        .zoom(CameraFollowPolicy.RECENTRE_ZOOM)
                        .tilt(tilt)
                        .bearing(bearing)
                        .build()
                )
            }
        }
    }

    // Expiry watchdog: a share is capped at 24h, so stop it once the window closes even if the
    // ride is still running. (The ride-end teardown lives in TrackingService; this is the other
    // trigger.) There is no countdown UI to feed any more — the share drawer on the ride HUD owns
    // live-share presentation now.
    val liveShare = uiState.liveShareState
    LaunchedEffect(liveShare.status, liveShare.sessionId, liveShare.expiresAt) {
        runLiveShareExpiryWatchdog(
            initialState = liveShare,
            currentStateProvider = { uiState.liveShareState },
            onExpired = {
                viewModel.stopLiveShare(
                    reason = "Max ride duration reached, stopping.",
                    stopKind = `in`.shvms.trackme.data.remote.LiveShareStopKind.EXPIRED,
                )
            },
        )
    }

    // B1: surface the post-ride reveal once, when Home is composed after a good ride. Telemetry
    // fires only when the reveal is actually shown (keyed on ride ID → exactly once per reveal).
    var worldReplayRide by remember { mutableStateOf<Long?>(null) }
    pendingReveal?.let { reveal ->
        LaunchedEffect(reveal.rideId) {
            `in`.shvms.trackme.analytics.AnalyticsManager.trackPostRideRevealShown(reveal.revealType)
        }
        PostRideRevealDialog(
            reveal = reveal,
            imperial = imperialUnits == "imperial",
            autoTripChainingEnabled = uiState.autoTripChainingEnabled,
            onEnableHandsFree = viewModel::enableHandsFreeFromPostRideReveal,
            onDismiss = {
                if (worldEnabled) worldReplayRide = reveal.rideId
                app.pendingRevealStore.consume(reveal.rideId)
                // B4: dismissing a good-ride reveal is a peak moment — ask an eligible, happy
                // user for a review (self-gated by ReviewPromptPolicy; OS throttles on top).
                (context.findActivity())?.let { activity ->
                    coroutineScope.launch {
                        `in`.shvms.trackme.ui.review.ReviewPrompter.maybeRequest(
                            activity, app.rideStatsStore.stats.value.totalRides
                        )
                    }
                }
            },
            onShareCard = {
                app.pendingRevealStore.consume(reveal.rideId)
                onOpenRideDetailWithExport(reveal.rideId)
            },
            onViewDetails = {
                app.pendingRevealStore.consume(reveal.rideId)
                onOpenRideDetail(reveal.rideId)
            }
        )
    }

    // B2/B3: weekly recap (with the streak line). Emitted once when actually shown, then acked.
    // TASK-119: shown only while the app is calmly idle — never over a live/paused ride, a
    // GPS-lost/storage-low state, or a post-ride reveal (prompt 09, "Trigger"). This is the
    // render-time half of the gate; `TrackMeApp.checkWeeklyRecap()` is the check-time half. It has
    // to be re-evaluated here because the user can leave idle *after* a recap was queued. Skipping
    // never consumes the recap — it is acked only in `onDismiss` — so it returns on the next calm
    // frame, still within its week.
    weeklyRecap?.let { recap ->
        val isCalmMoment = `in`.shvms.trackme.domain.stats.CalmMomentGate.isCalm(
            `in`.shvms.trackme.domain.stats.CalmMomentGate.AppMoment(
                isTrackingIdle = uiState.trackingState == TrackingState.IDLE,
                hasPendingReveal = pendingReveal != null
            )
        )
        if (isCalmMoment) {
            LaunchedEffect(recap.weekStartEpochDay) {
                val openSource = app.consumeRecapOpenSource()
                `in`.shvms.trackme.analytics.AnalyticsManager.trackWeeklyRecapShown(
                    weekKey = recap.weekKey,
                    rideCount = recap.rideCount,
                    distanceKm = recap.distanceMeters / 1000.0
                )
                `in`.shvms.trackme.analytics.AnalyticsManager.trackRecapOpened(
                    source = openSource,
                    weekKey = recap.weekKey,
                    rideCount = recap.rideCount,
                    distanceKm = recap.distanceMeters / 1000.0
                )
            }
            WeeklyRecapDialog(
                recap = recap,
                imperial = imperialUnits == "imperial",
                onDismiss = { app.consumeWeeklyRecap() },
                onShareCard = {
                    coroutineScope.launch {
                        runCatching {
                            val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val bitmap = WeeklyRecapCardRenderer.render(
                                    context = context,
                                    recap = recap,
                                    strings = strings,
                                    imperial = imperialUnits == "imperial",
                                )
                                try {
                                    WeeklyRecapCardRenderer.writePng(context, bitmap, recap.weekKey)
                                } finally {
                                    bitmap.recycle()
                                }
                            }
                            `in`.shvms.trackme.ui.history.shareExportedArtifact(
                                context = context,
                                file = file,
                                kind = `in`.shvms.trackme.analytics.ExportArtifactKind.IMAGE,
                                chooserTitle = strings.weeklyRecapTitle,
                            )
                            `in`.shvms.trackme.analytics.AnalyticsManager.trackRecapShared(
                                weekKey = recap.weekKey,
                                rideCount = recap.rideCount,
                                distanceKm = recap.distanceMeters / 1000.0
                            )
                        }.onFailure {
                            messenger.show(strings.exportFailed)
                        }
                    }
                }
            )
        }
    }

    var dashboardEntryTracked by remember { mutableStateOf(false) }
    var dashboardInsightTracked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        presentationMode, showWorld,
        uiState.dashboardSummaryResolved,
        uiState.isDashboardReconciling,
        uiState.dashboardSummary.historyBucket,
        uiState.dashboardSummary.insight,
    ) {
        if (showWorld || presentationMode != HomePresentationMode.IDLE_DASHBOARD) {
            dashboardEntryTracked = false
            dashboardInsightTracked = null
        } else if (uiState.dashboardSummaryResolved &&
            !uiState.isDashboardReconciling
        ) {
            if (!dashboardEntryTracked) {
                AnalyticsManager.trackHomeDashboardViewed(uiState.dashboardSummary.historyBucket)
                dashboardEntryTracked = true
            }
            val insightType = uiState.dashboardSummary.insight?.analyticsValue
            if (insightType != null && dashboardInsightTracked != insightType) {
                AnalyticsManager.trackHomeInsightShown(insightType)
                dashboardInsightTracked = insightType
            }
        }
    }
    LaunchedEffect(presentationMode, showWorld, uiState.dashboardSummary.latestActivity?.localId) {
        if (presentationMode == HomePresentationMode.IDLE_DASHBOARD) {
            uiState.dashboardSummary.latestActivity?.localId?.let(viewModel::loadDashboardRoute)
        }
    }

    fun beginDashboardStart(persona: RidePersona, method: ActivityStartMethod) {
        AnalyticsManager.trackActivityStartCtaTapped(persona, method)
        if (!hasLocationPermission) {
            pendingStartPersona = persona
            if (hasCoarseLocationPermission()) {
                showPreciseLocationDialog = true
            }
            return
        }
        if (requestNotificationPermissionIfNeeded()) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.startTracking(persona)
    }

    LaunchedEffect(pendingQuickStart, uiState.trackingState) {
        val req = pendingQuickStart ?: return@LaunchedEffect
        val isIdle = uiState.trackingState == TrackingState.IDLE
        if (QuickStartRequest.shouldStart(req, System.currentTimeMillis(), isIdle)) {
            val method = when (req.source) {
                QuickStartRequest.Source.SHORTCUT -> ActivityStartMethod.SHORTCUT
                QuickStartRequest.Source.TILE -> ActivityStartMethod.TILE
                QuickStartRequest.Source.LIVE_INVITE -> ActivityStartMethod.LIVE_INVITE
            }
            beginDashboardStart(req.persona, method)
        }
        app.consumePendingQuickStart()
    }

    if (showPreciseLocationDialog && !hasLocationPermission) {
        AlertDialog(
            onDismissRequest = {
                showPreciseLocationDialog = false
                pendingStartPersona = null
                pendingDirectLiveShareDuration = null
                AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.PRE_COMMIT)
            },
            title = { Text(strings.preciseLocationNeededTitle) },
            text = { Text(strings.preciseLocationNeededBody) },
            confirmButton = {
                Button(onClick = {
                    showPreciseLocationDialog = false
                    awaitingLocationDialog = true
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                        )
                    )
                }) { Text(strings.allowPreciseLocation) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        showPreciseLocationDialog = false
                        openAppSettings(context)
                    }) { Text(strings.openSettings) }
                    TextButton(onClick = {
                        showPreciseLocationDialog = false
                        pendingStartPersona = null
                        pendingDirectLiveShareDuration = null
                        AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.PRE_COMMIT)
                    }) { Text(strings.cancel) }
                }
            },
        )
    }

    if (pendingStartPersona != null && !hasLocationPermission && !showPreciseLocationDialog) {
        AlertDialog(
            onDismissRequest = {
                pendingStartPersona = null
                pendingDirectLiveShareDuration = null
                AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.PRE_COMMIT)
            },
            title = { Text(strings.locationPermissionRequired) },
            text = { Text(strings.locationPermissionDesc) },
            confirmButton = {
                Button(onClick = {
                    awaitingLocationDialog = true
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                        )
                    )
                }) { Text(strings.grantPermission) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingStartPersona = null
                    pendingDirectLiveShareDuration = null
                    AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.PRE_COMMIT)
                }) { Text(strings.cancel) }
            },
        )
    }

    if (BuildConfig.DEBUG && showV2MotionPermissionPrimer) {
        AlertDialog(
            onDismissRequest = {
                uiPreferences.edit().putBoolean("debug_v2_activity_recognition_asked", true).apply()
                showV2MotionPermissionPrimer = false
            },
            title = { Text("Tracking V2 walking evidence") },
            text = {
                Text(
                    "Allow physical-activity access so the debug-only V2 comparison can use " +
                        "step evidence for walking/running. V1 is unchanged if you decline."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    uiPreferences.edit().putBoolean("debug_v2_activity_recognition_asked", true).apply()
                    showV2MotionPermissionPrimer = false
                    activityRecognitionPermissionLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = {
                    uiPreferences.edit().putBoolean("debug_v2_activity_recognition_asked", true).apply()
                    showV2MotionPermissionPrimer = false
                }) { Text("Not now") }
            },
        )
    }



    if (showDashboardPersonaPicker) {
        AlertDialog(
            onDismissRequest = { showDashboardPersonaPicker = false },
            title = { Text(strings.dashboardChangeActivity) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RidePersona.entries.forEach { persona ->
                        TextButton(
                            onClick = {
                                viewModel.selectDashboardPersona(persona)
                                dashboardSelectionCameFromPicker = true
                                showDashboardPersonaPicker = false
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Icon(persona.icon(), contentDescription = null)
                            Spacer(Modifier.width(12.dp))
                            Text(strings.personaLabel(persona), modifier = Modifier.weight(1f))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDashboardPersonaPicker = false
                    if (!rxLiveRide && groupSession.isActive) {
                        messenger.show(strings.groupLiveShareBlocked, duration = SnackbarDuration.Long)
                    } else {
                        showHomeSharing = true
                    }
                }) {
                    Text(if (rxLiveRide) strings.liveRideShareLiveSwitch else strings.liveShareButton)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDashboardPersonaPicker = false }) {
                    Text(strings.cancel)
                }
            },
        )
    }

    var isCreatingWatcherInvite by remember { mutableStateOf(false) }

    if (showHomeSharing) {
        if (rxLiveRide) {
            val activePersona = if (uiState.trackingState == TrackingState.IDLE) {
                uiState.selectedDashboardPersona
            } else {
                uiState.selectedPersona
            }
            val liveRideActivity = `in`.shvms.trackme.domain.live.LiveRideActivity.fromPersona(activePersona)
            `in`.shvms.trackme.ui.live.LiveRideShareSheet(
                liveRideState = liveRideState,
                activity = liveRideActivity,
                isAuthenticated = uiState.isAuthenticated,
                isRecordingActive = uiState.trackingState != TrackingState.IDLE,
                trustedWatchers = uiState.trustedWatchers,
                notifyWatchersOnEnd = uiState.liveShareState.notifyWatchersOnEnd,
                notifiedWatchersCount = uiState.liveShareState.notifiedWatchersCount,
                allowJoin = liveRideState.allowsJoining,
                onToggleAllowJoin = { enabled ->
                    app.liveRideManager.setAllowsJoining(enabled)
                },
                onToggleNotifyWatchersOnEnd = { enabled ->
                    app.liveRideManager.setNotifyWatchersOnEnd(enabled)
                },
                onDismiss = { showHomeSharing = false },
                onStartLiveRide = { durationMinutes, notifyWatchersOnEnd ->
                    if (!uiState.isAuthenticated) {
                        messenger.show(strings.liveShareAuthRequired, duration = SnackbarDuration.Long)
                    } else if (!hasLocationPermission) {
                        pendingStartPersona = activePersona
                        if (hasCoarseLocationPermission()) {
                            showPreciseLocationDialog = true
                        }
                    } else {
                        if (uiState.trackingState == TrackingState.IDLE) {
                            beginDashboardStart(activePersona, ActivityStartMethod.PRIMARY)
                        }
                        val autoWatchers = uiState.trustedWatchers.filter { it.autoNotify }.take(5)
                        val source = if (uiState.trackingState == TrackingState.IDLE) {
                            `in`.shvms.trackme.domain.live.LiveRideStartSource.START_SHEET
                        } else {
                            `in`.shvms.trackme.domain.live.LiveRideStartSource.RIDE_SCREEN
                        }
                        val currentUser = app.authManager.currentUser.value
                        coroutineScope.launch {
                            val result = app.liveRideManager.startAsHost(
                                activity = liveRideActivity,
                                durationMinutes = durationMinutes,
                                source = source,
                                username = currentUser?.displayName,
                                photoUrl = currentUser?.photoUrl?.toString(),
                                watcherUids = autoWatchers.map { it.uid },
                                sharedWatcherNames = autoWatchers.map { it.displayName },
                                notifyWatchersOnEnd = notifyWatchersOnEnd,
                                isLiveSharePrimary = false,
                            )
                            result.onSuccess { started ->
                                copyLiveRideLink(showToast = false, state = started)
                                val openedChooser = if (autoWatchers.isEmpty()) {
                                    shareLiveRideLink(state = started)
                                } else {
                                    false
                                }
                                if (started.groupId == null) {
                                    if (openedChooser) {
                                        pendingWatchOnlyNotice = true
                                    } else {
                                        messenger.show(strings.liveRideWatchOnlyNotice, duration = SnackbarDuration.Long)
                                    }
                                }
                            }.onFailure { err ->
                                messenger.show(
                                    `in`.shvms.trackme.data.remote.formatLiveRideErrorMessage(
                                        error = err,
                                        fallback = strings.liveRideStartFailed,
                                        strings = strings,
                                    ),
                                    duration = SnackbarDuration.Long,
                                )
                            }
                        }
                    }
                },
                onStartRideWithoutLive = if (uiState.trackingState == TrackingState.IDLE) {
                    { beginDashboardStart(activePersona, ActivityStartMethod.PRIMARY) }
                } else null,
                onStopOrLeave = {
                    coroutineScope.launch {
                        app.liveRideManager.stopOrLeave(
                            reason = `in`.shvms.trackme.domain.live.LiveRideLeaveReason.RIDER_STOPPED,
                        )
                    }
                },
                onShareLink = { url -> shareLiveRideLink(urlOverride = url) },
                onCopyLink = { url -> copyLiveRideLink(urlOverride = url) },
                onInviteWatcher = {
                    if (!uiState.isAuthenticated) {
                        messenger.show(strings.liveShareAuthRequired, duration = SnackbarDuration.Long)
                    } else if (!isCreatingWatcherInvite) {
                        isCreatingWatcherInvite = true
                        coroutineScope.launch {
                            try {
                                val result = viewModel.createWatcherInviteLink()
                                val inviteUrl = result.getOrNull()
                                if (inviteUrl != null) {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, strings.trustedWatchersTitle)
                                        val message = String.format(Locale.getDefault(), strings.trustedWatcherInviteShareMessage, inviteUrl)
                                        putExtra(Intent.EXTRA_TEXT, message)
                                    }
                                    context.startActivity(Intent.createChooser(sendIntent, strings.trustedWatchersAddCta))
                                } else {
                                    val err = result.exceptionOrNull()
                                    val msg = if (`in`.shvms.trackme.data.remote.LiveShareManager.isAuthenticationError(err)) {
                                        strings.liveShareAuthRequired
                                    } else {
                                        err?.message?.takeIf { it.isNotBlank() } ?: strings.unknown
                                    }
                                    messenger.show(msg, duration = SnackbarDuration.Long)
                                }
                            } finally {
                                isCreatingWatcherInvite = false
                            }
                        }
                    }
                },
                onToggleWatcherAutoNotify = viewModel::toggleWatcherAutoNotify,
                onRemoveWatcher = viewModel::removeTrustedWatcher,
            )
        } else {
            LiveShareSetupSheet(
            liveShareState = uiState.liveShareState,
            isAuthenticated = uiState.isAuthenticated,
            groupActive = groupSession.isActive,
            trustedWatchers = uiState.trustedWatchers,
            onDismiss = { showHomeSharing = false },
            onStartDirectShare = { durationMinutes ->
                AnalyticsManager.trackLiveShareTappedHome()
                launchDirectLiveShare(durationMinutes)
            },
            onStartDirectShareWithAssurance = { durationMinutes, notifyWatchersOnEnd ->
                AnalyticsManager.trackLiveShareTappedHome()
                launchDirectLiveShare(durationMinutes, notifyWatchersOnEnd)
            },
            onStopShare = { viewModel.stopLiveShare() },
            onShareLink = { shareLiveShareLink() },
            onCopyLink = { copyLiveShareLink() },
            onInviteWatcher = {
                if (!uiState.isAuthenticated) {
                    messenger.show(strings.liveShareAuthRequired, duration = SnackbarDuration.Long)
                } else if (!isCreatingWatcherInvite) {
                    isCreatingWatcherInvite = true
                    coroutineScope.launch {
                        try {
                            val result = viewModel.createWatcherInviteLink()
                            val inviteUrl = result.getOrNull()
                            if (inviteUrl != null) {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, strings.trustedWatchersTitle)
                                    val message = String.format(Locale.getDefault(), strings.trustedWatcherInviteShareMessage, inviteUrl)
                                    putExtra(Intent.EXTRA_TEXT, message)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, strings.trustedWatchersAddCta))
                            } else {
                                val err = result.exceptionOrNull()
                                val msg = if (`in`.shvms.trackme.data.remote.LiveShareManager.isAuthenticationError(err)) {
                                    strings.liveShareAuthRequired
                                } else {
                                    err?.message?.takeIf { it.isNotBlank() } ?: strings.unknown
                                }
                                messenger.show(msg, duration = SnackbarDuration.Long)
                            }
                        } finally {
                            isCreatingWatcherInvite = false
                        }
                    }
                }
            },
                onToggleWatcherAutoNotify = viewModel::toggleWatcherAutoNotify,
                onRemoveWatcher = viewModel::removeTrustedWatcher,
            )
        }
    }

    if (showWorld) {
        `in`.shvms.trackme.ui.world.WorldHomeScreen(
            summary = uiState.dashboardSummary,
            routePoints = dashboardRoute,
            recapStats = recapStats,
            onRecap = onOpenRecap.takeIf { classicRecapReady },
            onRecapClose = onCloseRecap.takeIf { classicRecapReady },
            replayMinutes = uiState.dashboardSummary.latestActivity
                ?.takeIf { it.localId == worldReplayRide }?.activeDurationMillis?.div(60_000.0),
            onReplayConsumed = { worldReplayRide = null },
            resolved = uiState.dashboardSummaryResolved && !uiState.isDashboardReconciling,
            language = worldLanguage,
            motion = systemAnimationsEnabled,
            mode = strings.personaLabel(uiState.selectedDashboardPersona),
            onStart = {
                val method = if (dashboardSelectionCameFromPicker) ActivityStartMethod.PERSONA_PICKER
                    else ActivityStartMethod.PRIMARY
                dashboardSelectionCameFromPicker = false
                beginDashboardStart(uiState.selectedDashboardPersona, method)
            },
            onMode = { showDashboardPersonaPicker = true },
            onHistory = onOpenHistory,
            onSelectWorld = onSelectWorld,
            imperial = imperialUnits == "imperial",
            onSettings = onOpenSettingsTab,
            onProgress = onOpenProgress,
            watcherInboxInvite = activeWatcherInvite,
            rxLiveRide = rxLiveRide,
            onWatchLiveInvite = { invite ->
                AnalyticsManager.trackWatcherPushOpened()
                app.openLiveSessionViewer(invite.sessionId)
            },
        )
        return
    }

    // The floating tab bar covers this much of the bottom; zero when nothing floats (SCOPE 1.9.9 B2).
    val tabBarSpace = `in`.shvms.trackme.ui.navigation.LocalTabBarSpace.current
    val tabBarFloats = tabBarSpace > 0.dp
    var startDockHeight by remember { mutableStateOf(0.dp) }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp)
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            var mapType by remember { mutableStateOf(MapType.NORMAL) }
            var isTrafficEnabled by remember { mutableStateOf(false) }

            // Box scope, not map scope: the map draws member markers and the control stack draws
            // the group button, and both need the same session.
            val avatarCache = rememberMemberAvatarCache()
            // Keyed by groupId for the same reason the avatar cache is: a uid from a previous group
            // is never valid in the next one, and a tail that outlived its group would be exactly
            // the retained position history §5.1.4 forbids.
            val headingTailBuffer = rememberHeadingTailBuffer(groupSession.groupId)

            val hudDensity = LocalDensity.current
            var activeStatusHeightDp by remember { mutableStateOf(0.dp) }
            var activeHudHeightDp by remember { mutableStateOf(240.dp) }

            run {
                val groupSyncIntervalSec = groupSession.syncIntervalSec

                // Staleness is a function of wall-clock time, not of new data — a member who stops
                // syncing produces no recomposition, so without a tick their marker would stay
                // bright forever. One second is cheap and makes "2m ago" honest.
                var groupClockTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(groupSession.isActive, isInteractiveMap) {
                    while (groupSession.isActive && isInteractiveMap) {
                        groupClockTick = System.currentTimeMillis()
                        delay(1_000L)
                    }
                }
                // §3.3: the bitmaps are per-session. A uid from a previous group is never valid in
                // the next one, and the cache would otherwise outlive its group.
                LaunchedEffect(groupSession.groupId) { avatarCache.clear() }

                // Hoisted, because the TrackMe wordmark has to sit on the same baseline as
                // Google's mark and Google's mark is drawn inside this padding. Two independent
                // expressions of the same number is how they drifted apart.
                val isIdleDashboard = presentationMode == HomePresentationMode.IDLE_DASHBOARD
                val isActiveTrackingMap = presentationMode == HomePresentationMode.ACTIVE_TRACKING_MAP
                val hideIdleClassicMap = classicLayoutOn && isIdleDashboard
                val mapContentPadding = PaddingValues(
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
                        if (isActiveTrackingMap && activeStatusHeightDp > 0.dp) {
                            12.dp + activeStatusHeightDp + 6.dp
                        } else {
                            16.dp
                        },
                    // TASK-446: on idle Home the marks sit in the clear strip at the map's bottom.
                    // Home already ends above the bottom bar, so the navigation-bar inset below
                    // would lift them out of the strip and under the dashboard's last card.
                    bottom = if (isIdleDashboard) {
                        0.dp
                    } else if (isActiveTrackingMap) {
                        // The map runs behind a floating tab bar, and the ride card sits above it.
                        rideMapBottomPadding(activeHudHeightDp, tabBarSpace)
                    } else {
                        (if (tabBarFloats) tabBarSpace + 8.dp
                            else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()) +
                            if (uiState.trackingState != TrackingState.IDLE) 88.dp else 0.dp
                    }
                )

                if (hideIdleClassicMap) {
                    // `#artboard-Main` (shvm 26 Dec 06:28): Classic Home uses a plain theme
                    // background with no map and no Google/TrackMe logo band above the tabs.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    )
                } else {
                GoogleMap(
                    // TASK-446: always at full strength. Idle Home fades it with a scrim drawn
                    // above it instead (HomeIdleBackdrop), so Google's logo is never faded.
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = cameraPositionState,
                    properties = MapProperties(
                        // Idle Home owns a real map view but never owns location. The location
                        // layer and all controls switch on only after an explicit interactive mode.
                        isMyLocationEnabled = isInteractiveMap && hasLocationPermission,
                        mapType = mapType,
                        isTrafficEnabled = isTrafficEnabled,
                        // Null in light theme — Google's default basemap is already the light one.
                        mapStyleOptions = mapStyle,
                    ),
                    uiSettings = MapUiSettings(
                        zoomControlsEnabled = false,
                        myLocationButtonEnabled = false,
                        compassEnabled = isInteractiveMap,
                        mapToolbarEnabled = isInteractiveMap,
                        rotationGesturesEnabled = isInteractiveMap,
                        scrollGesturesEnabled = isInteractiveMap,
                        scrollGesturesEnabledDuringRotateOrZoom = isInteractiveMap,
                        tiltGesturesEnabled = isInteractiveMap,
                        zoomGesturesEnabled = isInteractiveMap,
                    ),
                    contentPadding = mapContentPadding
                ) {
                    if (isInteractiveMap) {
                    if (displayedPathPoints.isNotEmpty()) {
                        Polyline(
                            points = displayedPathPoints,
                            // Now that the basemap follows the theme, the route can too: the
                            // lighter dark-theme primary reads on the night map, the darker
                            // light-theme one reads on the day map. Pinned to TrackMeBlue this
                            // was only ever correct on the light basemap.
                            color = MaterialTheme.colorScheme.primary,
                            width = 10f
                        )
                    }


                    // --- Destination pin (§2.9) ---
                    //
                    // Shown unconditionally, unlike everything else group-related on this map: a
                    // pin is a FACT, not an estimate. §2.9 keeps it while holding ETA and arrival
                    // back precisely because it is accurate and costs nothing. It is deliberately
                    // NOT viewport-culled — the whole point of "we're going here" is that you can
                    // find it, and unlike a member it does not move.
                    val destLat = groupSession.destinationLat
                    val destLng = groupSession.destinationLng
                    if (groupSession.isActive && destLat != null && destLng != null) {
                        Marker(
                            state = rememberMarkerState(
                                key = "group-destination",
                                position = com.google.android.gms.maps.model.LatLng(destLat, destLng),
                            ),
                            title = strings.groupDestination,
                            snippet = `in`.shvms.trackme.domain.group.GroupDestinationLinks
                                .formatCoordinates(destLat, destLng),
                            // Monochrome flag, not another cyan pin: cyan already means "a person
                            // in this group", and a place must not read as the same kind of thing.
                            icon = `in`.shvms.trackme.ui.home.components.destinationFlagDescriptor(
                                LocalDensity.current.density,
                            ),
                            anchor = androidx.compose.ui.geometry.Offset(0.22f, 0.94f),
                        )
                    }

                    // --- Group members (§3.3, A19) ---
                    //
                    // A19: the camera stays on the rider. Members are drawn only where they
                    // already are — inside the viewport being looked at — and the map never moves
                    // itself to find someone. Anyone off-screen or stale is in the roster, which
                    // A18 makes the complete list.
                    //
                    // Own position is never drawn: the system blue dot is already there and §2.6
                    // is explicit that we never draw ourselves twice.
                    val bounds = cameraPositionState.visibleBoundsOrNull()
                    val nowMs = groupClockTick

                    // --- Heading tails (§3, §0 contract 7) ---------------------------------
                    //
                    // In a group you have NO route line for anyone else, only their current dot.
                    // This answers the question the map cannot: which way are they coming from?
                    //
                    // In-memory and per-session by construction — see HeadingTailBuffer for why
                    // rememberSaveable would quietly breach §5.1.4 by writing other people's
                    // positions to disk.
                    val tails = headingTailBuffer.update(groupSession.positions, nowMs)
                    groupSession.positions.forEach { member ->
                        val samples = tails[member.uid].orEmpty()
                        val freshness = MemberMarkerPolicy.freshnessFor(
                            serverTsMillis = member.serverTsMillis,
                            nowMillis = nowMs,
                            syncIntervalSec = groupSyncIntervalSec,
                        )
                        if (!HeadingTail.shouldDraw(
                                // GroupWire already routes your own position to `ownPosition` and
                                // never into `positions`, so self is structurally absent here.
                                // Q3.2 is still satisfied, just one layer further up.
                                isSelf = false,
                                moving = member.moving,
                                // Auto-pause is not on the wire, and deliberately: the relay learns
                                // `riding`, not how the ride is going. `moving` is the transmitted
                                // signal, and it already reads false for a stationary rider — which
                                // is the observable case §3 asks to hide.
                                autoPaused = false,
                                isStale = freshness != MarkerFreshness.FRESH,
                                sampleCount = samples.size,
                            )
                        ) return@forEach

                        // Q3.1: a tapering POLYLINE, not 10 markers each. 10 dots x 12 members is
                        // 120 extra map objects on top of avatars and badges, and 1.7.0 §7.5 already
                        // names ~12 members as where the map degrades. One polyline per segment
                        // costs a fraction of that and reads as a trail rather than as samples.
                        val tint = `in`.shvms.trackme.ui.components.GroupMemberTint.colorFor(member.uid)
                        for (i in 0 until samples.size - 1) {
                            Polyline(
                                points = listOf(
                                    com.google.android.gms.maps.model.LatLng(samples[i].lat, samples[i].lng),
                                    com.google.android.gms.maps.model.LatLng(samples[i + 1].lat, samples[i + 1].lng),
                                ),
                                color = tint.copy(alpha = HeadingTail.alphaAt(i, samples.size)),
                                width = HeadingTail.widthAt(i, samples.size),
                            )
                        }
                    }

                    groupSession.positions.forEach { member ->
                        val point = com.google.android.gms.maps.model.LatLng(member.lat, member.lng)
                        val freshness = MemberMarkerPolicy.renderFor(
                            position = point,
                            serverTsMillis = member.serverTsMillis,
                            nowMillis = nowMs,
                            syncIntervalSec = groupSyncIntervalSec,
                            bounds = bounds,
                        ) ?: return@forEach

                        val roster = groupSession.roster.firstOrNull { it.uid == member.uid }
                        val name = roster?.displayName ?: strings.groupStatusRiding
                        val age = MemberMarkerPolicy.ageMinutes(member.serverTsMillis, nowMs)
                        // §3.5, A37: the badge is a SEPARATE marker, never part of the avatar
                        // bitmap. §3.3 of 1.7.0 builds that bitmap once per member per session and
                        // is emphatic about why; tinting it by status would make it
                        // status-dependent and reintroduce exactly the per-change rebuild that rule
                        // exists to prevent. Badge bitmaps are cached by SEVERITY alone, so three
                        // serve the whole session however large the group.
                        val memberStatus = groupSession.statuses
                            .firstOrNull { it.uid == member.uid }
                            ?.let { RiderStatusCodec.parse(it.code) }

                        memberStatus?.let { parsed ->
                            SeverityBadgeMarker(
                                uid = member.uid,
                                position = point,
                                severity = parsed.severity,
                                dimmed = freshness == MarkerFreshness.STALE,
                            )
                        }

                        val markerState = rememberMarkerState(key = member.uid, position = point)

                        // §4/Q4.1: "focus the map and open that same sheet, so there is one detail
                        // surface rather than two." On Android that surface is this marker's info
                        // window — name and age, the same thing a marker tap already gives — so a
                        // roster tap lands on it rather than inventing a second one.
                        if (focusedMemberUid == member.uid) {
                            LaunchedEffect(member.uid, point) { markerState.showInfoWindow() }
                        }

                        Marker(
                            state = markerState,
                            // §3.3: tap gives name, distance from you, last-update age. Nothing
                            // else — no history, no profile, no follow.
                            title = name,
                            snippet = if (age > 0) {
                                String.format(java.util.Locale.getDefault(), strings.groupTimeLeft, "${age}m")
                            } else null,
                            icon = avatarCache.descriptorFor(member.uid, roster?.initials, freshness),
                            anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f),
                        )
                    }
                    }
                }
                // After the map, so it draws on top of it rather than under. Beside Google's own
                // mark and never over it — see MapAttribution.
                TrackMeMapAttribution(
                    modifier = Modifier.align(Alignment.BottomStart),
                    bottomOffset = mapContentPadding.calculateBottomPadding(),
                    onLightMap = isLightExportBasemap(mapType, darkTheme = mapStyle != null),
                )
                }
            }

            val hideIdleClassicChrome = classicLayoutOn && presentationMode == HomePresentationMode.IDLE_DASHBOARD
            val scrimTopAlpha by animateFloatAsState(
                targetValue = when {
                    // The background scrim already fades the map to ~10%, so this only has to give the
                    // deck a little depth. Without blur it keeps a touch more, because unblurred
                    // street labels still read faintly even at low alpha.
                    presentationMode == HomePresentationMode.IDLE_DASHBOARD -> 0.30f
                    else -> 0.28f
                },
                animationSpec = if (animationsEnabled) tween(420, easing = LinearEasing) else snap(),
                label = "home_scrim_top",
            )
            val scrimBottomAlpha by animateFloatAsState(
                targetValue = when {
                    presentationMode == HomePresentationMode.IDLE_DASHBOARD -> 0.12f
                    else -> 0f
                },
                animationSpec = if (animationsEnabled) tween(420, easing = LinearEasing) else snap(),
                label = "home_scrim_bottom",
            )
            // TASK-446: the idle fade, as the app background over a full-strength map. Clear over
            // the attribution strip at the bottom, where Google's logo and the TrackMe mark sit.
            val idleScrimStrength by animateFloatAsState(
                targetValue = if (presentationMode == HomePresentationMode.IDLE_DASHBOARD) 1f else 0f,
                animationSpec = if (animationsEnabled) tween(420, easing = LinearEasing) else snap(),
                label = "home_idle_scrim",
            )
            val idleScrimColor = MaterialTheme.colorScheme.background
            if (!hideIdleClassicChrome) {
            Box(
                Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val stops = HomeIdleBackdrop.scrimStops(size.height, density)
                            .map { (at, alpha) -> at to idleScrimColor.copy(alpha = alpha * idleScrimStrength) }
                            .toTypedArray()
                        val brush = Brush.verticalGradient(colorStops = stops)
                        onDrawBehind { drawRect(brush) }
                    }
            )
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = scrimTopAlpha),
                                Color.Black.copy(alpha = scrimBottomAlpha),
                            )
                        )
                    )
            )
            }

            val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

            // **A29**: renders whenever the session is active, independent of `ActiveRideHudPanel`
            // — which only exists when tracking is not IDLE. A rider who stopped their ride but is
            // still in the group had no pill row at all before this, and §2.6 of 1.7.0 is explicit
            // that the person who got a flat tyre is the one the group most needs to see.
            var groupPresencePillShown by remember { mutableStateOf(false) }
            var activeGroupPresencePill: GroupPresencePolicy.Pill? = null
            var pauseStartedElapsed by remember { mutableLongStateOf(0L) }
            var pauseCause by remember { mutableStateOf("") }
            if (groupSession.isActive && isInteractiveMap) {
                // A 1 Hz tick, because `elapsedRealtime()` is not observable state: without it the
                // pill would never appear when the threshold is crossed, and "Last shared 2m ago"
                // would freeze until some unrelated recomposition happened to occur. The map's
                // markers already tick at this rate for the same reason (HomeScreen.kt:408), so the
                // pill's age and the markers' ages advance together rather than drifting apart.
                var presenceTick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
                LaunchedEffect(groupSession.isActive) {
                    while (groupSession.isActive) {
                        presenceTick = SystemClock.elapsedRealtime()
                        delay(1_000L)
                    }
                }
                val presencePill = GroupPresencePolicy.evaluate(
                    GroupPresencePolicy.Input(
                        sessionActive = true,
                        sessionStartedElapsed = groupSession.sessionStartedElapsed,
                        lastSuccessfulSyncElapsed = groupSession.lastSuccessfulSyncElapsed,
                        lastOwnPositionAckElapsed = if (groupSession.isDemandSyncSuspended) {
                            uiState.liveShareState.lastSuccessfulLocationElapsed
                        } else {
                            groupSession.lastOwnPositionAckElapsed
                        },
                        lastFailureKind = groupSession.lastSyncFailureKind,
                        isSharingPosition = groupSession.isSharingPosition,
                        isRideRecording = uiState.trackingState != TrackingState.IDLE,
                        selfStatus = groupSession.selfStatusCode?.let { RiderStatusCodec.parse(it) },
                        selfStatusAcknowledged = groupSession.selfStatusAcknowledged,
                        syncIntervalSec = groupSession.syncIntervalSec,
                        nowElapsed = presenceTick,
                        demandSyncSuspended = groupSession.isDemandSyncSuspended,
                        lastSuccessfulLocationElapsed = uiState.liveShareState.lastSuccessfulLocationElapsed,
                        locationDegradedSinceElapsed = uiState.liveShareState.locationDegradedSinceElapsed,
                        lastLocationFailureKind = uiState.liveShareState.lastLocationFailureKind,
                    ),
                )
                // The shield is suppressed only for the states that contradict it — a status
                // reminder says nothing about connectivity and must not silence it.
                groupPresencePillShown = presencePill is GroupPresencePolicy.Pill.Paused ||
                    presencePill is GroupPresencePolicy.Pill.PausedWithUnsentAlert ||
                    presencePill is GroupPresencePolicy.Pill.NotSharing

                // §7: this is the event that finally distinguishes OUR outages from riders' dead
                // zones — today we cannot tell them apart at all. Emitted on the way OUT of a pause
                // rather than into one, because the duration is the interesting half and it does
                // not exist until the pause ends.
                val pausedCause = when (presencePill) {
                    is GroupPresencePolicy.Pill.Paused -> presencePill.cause
                    is GroupPresencePolicy.Pill.PausedWithUnsentAlert -> presencePill.cause
                    else -> null
                }
                LaunchedEffect(pausedCause) {
                    if (pausedCause != null) {
                        pauseStartedElapsed = SystemClock.elapsedRealtime()
                        pauseCause = pausedCause.name.lowercase()
                    } else if (pauseStartedElapsed > 0L) {
                        AnalyticsManager.trackGroupPresencePaused(
                            cause = pauseCause,
                            durationBucket = pauseDurationBucket(
                                SystemClock.elapsedRealtime() - pauseStartedElapsed,
                            ),
                        )
                        pauseStartedElapsed = 0L
                    }
                }

                activeGroupPresencePill = presencePill
                if (presentationMode != HomePresentationMode.ACTIVE_TRACKING_MAP) {
                    GroupPresenceHost(
                        pill = presencePill,
                        strings = strings,
                        onOpenCommunity = if (rxLiveRide) { { showHomeSharing = true } } else onOpenCommunity,
                        onClearStatus = { app.groupSessionManager.clearStatus() },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = topPadding + 16.dp),
                    )
                }
            }

            if (isInteractiveMap) {
            Column(

                modifier = Modifier.align(Alignment.TopEnd).padding(top = topPadding + 80.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.End
            ) {
                MapLayerHorizontalDrawerButton(
                    currentMapType = mapType,
                    onMapTypeSelected = { mapType = it },
                    isTrafficEnabled = isTrafficEnabled,
                    onTrafficToggle = { isTrafficEnabled = !isTrafficEnabled }
                )

                val locateIsGroupView = hasNearbyGroup &&
                    resolvedGroupCameraView == `in`.shvms.trackme.domain.live.LiveRideGroupView.GROUP
                MapControlCircleButton(
                    icon = if (locateIsGroupView) {
                        Icons.Default.CenterFocusStrong
                    } else {
                        Icons.Default.MyLocation
                    },
                    iconTint = if (locateIsGroupView) {
                        Color(0xFF0EA5E9)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    contentDescription = if (hasNearbyGroup) {
                        `in`.shvms.trackme.domain.live.LiveRideGroupCamera.accessibilityLabel(
                            resolvedGroupCameraView,
                            strings,
                        )
                    } else {
                        strings.recenterMap
                    },
                    enabled = hasLocationPermission,
                    onClick = {
                        if (hasNearbyGroup) {
                            isFollowingRider = CameraFollowPolicy.onRecentrePressed()
                            groupCameraView = resolvedGroupCameraView.other()
                            groupCameraResetToken++
                            return@MapControlCircleButton
                        }
                        // §1: this is the ONLY thing that re-arms follow (Q1.1 — button only,
                        // never a timer). It also gives the control a real job rather than a
                        // redundant one, since the camera no longer chases the rider by itself.
                        isFollowingRider = CameraFollowPolicy.onRecentrePressed()
                        val target = uiState.pathPoints.lastOrNull()
                        if (target != null) {
                            coroutineScope.launch {
                                // Recentring is the one move that DOES set zoom — §1 says zoom is
                                // forced only on re-arm. Tilt and bearing come from the ride state
                                // so the camera lands in its final pose in one move; recentring
                                // flat and letting the follow effect pitch it a frame later reads
                                // as two separate moves.
                                val tilt = when (uiState.trackingState) {
                                    TrackingState.TRACKING -> RideCameraPolicy.RIDING_TILT
                                    TrackingState.PAUSED -> RideCameraPolicy.PAUSED_TILT
                                    else -> cameraPositionState.position.tilt
                                }
                                val bearing = if (uiState.trackingState == TrackingState.TRACKING) {
                                    RideCameraPolicy.headingOf(uiState.pathPoints)
                                } else {
                                    cameraPositionState.position.bearing
                                }
                                cameraPositionState.animateSafely {
                                    CameraUpdateFactory.newCameraPosition(
                                        CameraPosition.Builder()
                                            .target(target)
                                            .zoom(CameraFollowPolicy.RECENTRE_ZOOM)
                                            .tilt(tilt)
                                            .bearing(bearing)
                                            .build()
                                    )
                                }
                            }
                        } else if (hasLocationPermission) {
                            try {
                                fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                                    .addOnSuccessListener { loc ->
                                        if (loc != null) {
                                            coroutineScope.launch {
                                                cameraPositionState.animateSafely {
                                                    CameraUpdateFactory.newLatLngZoom(
                                                        com.google.android.gms.maps.model.LatLng(loc.latitude, loc.longitude),
                                                        17f
                                                    )
                                                }
                                            }
                                        } else {
                                            fusedLocationClient.lastLocation.addOnSuccessListener { lastLoc ->
                                                if (lastLoc != null) {
                                                    coroutineScope.launch {
                                                        cameraPositionState.animateSafely {
                                                            CameraUpdateFactory.newLatLngZoom(
                                                                com.google.android.gms.maps.model.LatLng(lastLoc.latitude, lastLoc.longitude),
                                                                17f
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                            } catch (_: SecurityException) {}
                        }
                    }
                )

                // Third slot, and last in the stack on purpose. It used to sit on top, so the
                // moment a group went live the other two controls jumped down under the user's
                // thumb. Placed last, its appearance moves nothing. It renders only while a group
                // is active — GroupMapButton returns early otherwise.
                if (!rxLiveRide) {
                    GroupMapButton(
                        session = groupSession,
                        // The badge counts EVERYONE in the group, you included. It was showing
                        // others-only, so a group of two read "1" — which looks like a bug rather than
                        // a definition. The accessibility sentence still says "visible to N people",
                        // where N deliberately excludes you, because audience and headcount are
                        // genuinely different numbers.
                        memberCount = groupSession.roster.size.coerceAtLeast(0),
                        audienceCount = (groupSession.roster.size - 1).coerceAtLeast(0),
                        onClick = onOpenCommunity,
                    )
                }

                // No compass control here.
                //
                // Google's own compass is already enabled on this map (`compassEnabled` in
                // MapUiSettings) and is visible whenever the map is turned, which during a ride is
                // always — the ride camera sets both a heading bearing and a tilt. So this button
                // was a second compass in the one slot next to layers and recentre, shown exactly
                // when it duplicated the platform's. Removed on shvm's call 2026-08-27.
            }
            }

            if (presentationMode == HomePresentationMode.EXPLICIT_GROUP_MAP) {
                MapControlCircleButton(
                    icon = Icons.Default.Close,
                    contentDescription = strings.close,
                    onClick = { explicitGroupMap = false },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = topPadding + 16.dp, start = 12.dp),
                )
            } else if (presentationMode == HomePresentationMode.ACTIVE_TRACKING_MAP) {
                // Active Recording / Non-Ideal State HUD Panel
                val showRideStartUndo = !hasRequestedStartRideUndo && shouldShowRideStartUndo(
                    elapsedDurationMillis = uiState.elapsedDurationMillis,
                    distanceMeters = uiState.distanceMeters
                )
                val showBroadcastHud = uiState.liveShareState.isLiveSharePrimary &&
                    (uiState.liveShareState.status == LiveShareStatus.ACTIVE ||
                        uiState.liveShareState.status == LiveShareStatus.STARTING) &&
                    !showFullRideHudForPrimaryShare

                if (!showBroadcastHud) {
                    DisposableEffect(Unit) {
                        onDispose { activeStatusHeightDp = 0.dp }
                    }
                    ActiveRideMapStatusColumn(
                        trackingState = uiState.trackingState,
                        gpsAccuracyMeters = uiState.gpsAccuracyMeters,
                        imperialUnits = uiState.imperialUnits,
                        timeSinceLastGps = uiState.timeSinceLastGps,
                        isAutoPaused = uiState.isAutoPaused,
                        autoPauseEnabled = uiState.autoPauseEnabled,
                        autoTripChainingEnabled = uiState.autoTripChainingEnabled,
                        isCurrentRideAutoStarted = uiState.isCurrentRideAutoStarted,
                        isOffline = isOffline,
                        groupPresencePillShown = groupPresencePillShown,
                        pipEligible = PiPModePolicy.isEligible(uiState.trackingState.toPiPRideState(), pipDashboardEnabled),
                        onEnterPiP = {
                            (context.findActivity() as? `in`.shvms.trackme.MainActivity)?.enterPiPFromHud()
                        },
                        liveRideEnabled = rxLiveRide,
                        liveRideState = liveRideState,
                        liveShareState = uiState.liveShareState,
                        showBackToBroadcastPill = uiState.liveShareState.isLiveSharePrimary &&
                            uiState.liveShareState.status == LiveShareStatus.ACTIVE,
                        onOpenLiveRideSheet = { showHomeSharing = true },
                        onSendShare = { shareLiveShareLink() },
                        onBackToBroadcastHud = { showFullRideHudForPrimaryShare = false },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(top = topPadding + 12.dp, start = 12.dp, end = 76.dp)
                            .onSizeChanged { activeStatusHeightDp = with(hudDensity) { it.height.toDp() } },
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        // Same as the idle branch: the ride HUD and its pause/stop controls sit
                        // over a full-bleed map, so they must clear the navigation bar. The
                        // floating tab bar's space already includes it.
                        .then(if (tabBarFloats) Modifier.padding(bottom = tabBarSpace) else Modifier.navigationBarsPadding())
                        .fillMaxWidth()
                        .onSizeChanged { activeHudHeightDp = with(hudDensity) { it.height.toDp() } },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    activeGroupPresencePill?.let { presencePill ->
                        GroupPresenceHost(
                            pill = presencePill,
                            strings = strings,
                            onOpenCommunity = if (rxLiveRide) { { showHomeSharing = true } } else onOpenCommunity,
                            onClearStatus = { app.groupSessionManager.clearStatus() },
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    AnimatedVisibility(visible = showRideStartUndo) {
                        OutlinedButton(
                            onClick = {
                                if (!hasRequestedStartRideUndo && shouldShowRideStartUndo(
                                        elapsedDurationMillis = uiState.elapsedDurationMillis,
                                        distanceMeters = uiState.distanceMeters
                                    )
                                ) {
                                    hasRequestedStartRideUndo = true
                                    AnalyticsManager.trackRideStartAborted(
                                        RideStartAbortMethod.POST_COMMIT_UNDO
                                    )
                                    if (uiState.isCurrentRideAutoStarted) {
                                        AnalyticsManager.trackHandsFreeFalseStartAborted(
                                            elapsedSeconds = (uiState.elapsedDurationMillis / 1000L).toInt(),
                                            distanceMeters = uiState.distanceMeters.toInt(),
                                        )
                                    }
                                    viewModel.stopTracking(discardNearEmptyRide = true)
                                }
                            },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = TrackMeRed
                            ),
                            border = BorderStroke(1.dp, TrackMeRed),
                            modifier = Modifier.padding(bottom = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(strings.discardRide)
                        }
                    }

                    if (showBroadcastHud) {
                        LiveShareBroadcastHudPanel(
                            trackingState = uiState.trackingState,
                            distanceText = uiState.distanceText,
                            elapsedDurationText = uiState.elapsedDurationText,
                            timeSinceLastGps = uiState.timeSinceLastGps,
                            liveShareState = uiState.liveShareState,
                            isOffline = isOffline,
                            onExpandRideTelemetry = { showFullRideHudForPrimaryShare = true },
                            onCopyShare = { copyLiveShareLink() },
                            onSendShare = { shareLiveShareLink() },
                            onStopShareAndRide = {
                                AnalyticsManager.trackLiveShareStoppedRide()
                                if (`in`.shvms.trackme.domain.tracking.HandsFreeReliabilityPolicy.isShortIndoorTest(
                                        elapsedDurationMillis = uiState.elapsedDurationMillis,
                                        movingDurationMillis = uiState.durationMillis,
                                        distanceMeters = uiState.distanceMeters.toDouble(),
                                        maxDistanceMeters = `in`.shvms.trackme.service.TrackingService.SHORT_TEST_DISTANCE_METERS,
                                        maxDurationMillis = `in`.shvms.trackme.service.TrackingService.SHORT_TEST_DURATION_MILLIS,
                                    )
                                ) {
                                    showDiscardRideDialog = true
                                } else {
                                    viewModel.stopTracking()
                                }
                            },
                            onKeepRecordingRide = {
                                showFullRideHudForPrimaryShare = false
                                viewModel.keepRecordingAfterLiveShare()
                            },
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    } else {
                        ActiveRideHudPanel(
                            trackingState = uiState.trackingState,
                            distanceText = uiState.distanceText,
                            durationText = uiState.durationText,
                            elapsedDurationText = uiState.elapsedDurationText,
                            elapsedDurationMillis = uiState.elapsedDurationMillis,
                            speedText = uiState.speedText,
                            avgSpeedText = uiState.avgSpeedText,
                            paceText = uiState.paceText,
                            avgPaceText = uiState.avgPaceText,
                            rideStartTimeMillis = uiState.rideStartTimeMillis,
                            v1DistanceMeters = uiState.distanceMeters,
                            v1SpeedMetersPerSecond = uiState.speedMetersPerSecond,
                            selectedPersona = uiState.selectedPersona,
                            isAutoPaused = uiState.isAutoPaused,
                            timeSinceLastGps = uiState.timeSinceLastGps,
                            liveShareState = uiState.liveShareState,
                            isAuthenticated = uiState.isAuthenticated,
                            liveShareAuthRequired = strings.liveShareAuthRequired,
                            isOffline = isOffline,
                            pipEligible = PiPModePolicy.isEligible(uiState.trackingState.toPiPRideState(), pipDashboardEnabled),
                            onEnterPiP = {
                                (context.findActivity() as? `in`.shvms.trackme.MainActivity)?.enterPiPFromHud()
                            },
                            groupPresencePillShown = groupPresencePillShown,
                            onPauseToggle = {
                                if (uiState.trackingState == TrackingState.TRACKING && !uiState.isAutoPaused) {
                                    viewModel.pauseTracking()
                                } else {
                                    viewModel.startTracking(uiState.selectedPersona)
                                }
                            },
                            onStopRide = {
                                if (`in`.shvms.trackme.domain.tracking.HandsFreeReliabilityPolicy.isShortIndoorTest(
                                        elapsedDurationMillis = uiState.elapsedDurationMillis,
                                        movingDurationMillis = uiState.durationMillis,
                                        distanceMeters = uiState.distanceMeters.toDouble(),
                                        maxDistanceMeters = `in`.shvms.trackme.service.TrackingService.SHORT_TEST_DISTANCE_METERS,
                                        maxDurationMillis = `in`.shvms.trackme.service.TrackingService.SHORT_TEST_DURATION_MILLIS,
                                    )
                                ) {
                                    showDiscardRideDialog = true
                                } else {
                                    // No optimistic "Saving ride…" here. Only the service knows whether the
                                    // ride survives, and announcing an intent that the outcome then
                                    // contradicts is what produced two stacked, opposing messages.
                                    viewModel.stopTracking()
                                }
                            },
                            onStartShare = {
                                if (groupSession.isActive) {
                                    messenger.show(
                                        strings.groupLiveShareBlocked,
                                        duration = SnackbarDuration.Long,
                                    )
                                } else {
                                    AnalyticsManager.trackLiveShare1TapMidRide()
                                    openSharesheetOnLiveShareReady = true
                                    val autoWatchers = uiState.trustedWatchers.filter { it.autoNotify }.take(5)
                                    viewModel.startLiveShare(
                                        durationMinutes = `in`.shvms.trackme.domain.live.LiveShareDurations.PLAIN_SHARE_UNTIL_RIDE_STOPS_MINUTES,
                                        stopOnRideEnd = true,
                                        watcherUids = autoWatchers.map { it.uid },
                                        isLiveSharePrimary = false,
                                        sharedWatcherNames = autoWatchers.map { it.displayName },
                                    )
                                }
                            },
                            onStopShare = {
                                viewModel.stopLiveShare()
                                messenger.show(strings.liveShareStoppedToast)
                            },
                            onSendShare = { shareLiveShareLink() },
                            onCopyShare = { copyLiveShareLink() },
                            modifier = Modifier.padding(bottom = 8.dp),
                            showBackToBroadcastPill = uiState.liveShareState.isLiveSharePrimary &&
                                uiState.liveShareState.status == LiveShareStatus.ACTIVE,
                            onBackToBroadcastHud = { showFullRideHudForPrimaryShare = false },
                            liveRideEnabled = rxLiveRide,
                            liveRideState = liveRideState,
                            onOpenLiveRideSheet = { showHomeSharing = true },
                        )
                    }
                }
            }

            val storedBroadcasts by app.broadcastStore.broadcasts.collectAsState()
            val lastSeenBroadcast by app.broadcastStore.lastSeenCreatedAt.collectAsState()
            val hasUnreadBroadcast = storedBroadcasts.any {
                it.isUnread(lastSeenBroadcast) && it.appliesTo(`in`.shvms.trackme.BuildConfig.VERSION_NAME)
            }
            val showHandsFreeTip = `in`.shvms.trackme.domain.tracking.HandsFreeReliabilityPolicy.shouldShowHomeHandsFreeTip(
                isStandbyActive = uiState.isStandbyActive,
                autoTripChainingEnabled = uiState.autoTripChainingEnabled,
                tipDismissed = uiState.autoTripChainingTipDismissed,
                hasUnreadBroadcast = hasUnreadBroadcast,
            )

            val dashboardVisible = presentationMode == HomePresentationMode.IDLE_DASHBOARD
            AnimatedVisibility(
                visible = dashboardVisible,
                // TASK-446: the legacy deck ends above the attribution strip, so no card covers
                // Google's logo. Classic Home has no map or logo band (`#artboard-Main`), so it
                // reserves only space for the floating Start button.
                modifier = Modifier
                    .matchParentSize()
                    .padding(
                        bottom = when {
                            // The deck scrolls behind Start and the floating bar, and ends clear of both.
                            classicLayoutOn && tabBarFloats -> 0.dp
                            classicLayoutOn -> 96.dp
                            else -> HomeIdleBackdrop.ATTRIBUTION_STRIP_DP.dp
                        },
                    ),
                enter = if (animationsEnabled) {
                    slideInVertically(
                        animationSpec = tween(420, delayMillis = 320, easing = FastOutSlowInEasing),
                        initialOffsetY = { -it },
                    ) + fadeIn(tween(300, delayMillis = 320))
                } else EnterTransition.None,
                exit = if (animationsEnabled) {
                    slideOutVertically(
                        animationSpec = tween(420, easing = FastOutSlowInEasing),
                        targetOffsetY = { -it },
                    ) + fadeOut(tween(300, easing = FastOutLinearInEasing))
                } else ExitTransition.None,
            ) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    if (canSwitchHome && onSelectWorld != null) {
                        `in`.shvms.trackme.ui.world.ClassicSwitch(worldLanguage, showWorldHint, dismissWorldHint, onSelectWorld)
                    }
                HomeDashboardScreen(
                    summary = uiState.dashboardSummary,
                    routePoints = dashboardRoute,
                    isSummaryResolved = uiState.dashboardSummaryResolved,
                    isReconciling = uiState.isDashboardReconciling,
                    groupActive = groupSession.isActive,
                    groupMemberCount = groupSession.roster.size,
                    syncNeedsAction = uiState.dashboardSyncNeedsAction,
                    isOffline = isOffline,
                    locationPermissionRevoked = locationPermissionRevokedNotice,
                    imperial = imperialUnits == "imperial",
                    onOpenRecent = { localId, persona ->
                        AnalyticsManager.trackHomeRecentActivityOpened(persona)
                        onOpenRideDetail(localId)
                    },
                    onShareEarlyRoute = onOpenRideDetailWithExport,
                    onOpenHistory = onOpenHistory,
                    onOpenCommunity = onOpenCommunity,
                    onOpenProgress = onOpenProgress,
                    onOpenGroupMap = {
                        AnalyticsManager.trackHomeGroupMapOpened()
                        explicitGroupMap = true
                    },
                    // TASK-254: record which sheet the rider asked for, then switch to the tab
                    // that owns it. The sheets are deliberately not rebuilt here -- two
                    // implementations of a consent-bearing sheet is how the two drift apart.
                    onCreateGroup = {
                        app.requestGroupAction(TrackMeApp.GroupEntryAction.CREATE)
                        onOpenCommunity()
                    },
                    onJoinGroup = {
                        app.requestGroupAction(TrackMeApp.GroupEntryAction.JOIN)
                        onOpenCommunity()
                    },
                    onOpenSettings = { openAppSettings(context) },
                    onDismissPermissionNotice = app::dismissLocationPermissionRevokedNoticeForSession,
                    scrollToTopRequest = scrollToTopRequest,
                    onOpenLiveSharing = {
                        if (rxLiveRide) {
                            showHomeSharing = true
                        } else {
                            when (
                                resolveHomeLiveSharingTapAction(
                                    liveSharingActive = uiState.liveShareState.status == LiveShareStatus.ACTIVE,
                                    groupActive = groupSession.isActive,
                                    isAuthenticated = uiState.isAuthenticated,
                                )
                            ) {
                                HomeLiveSharingTapAction.SHOW_GROUP_ACTIVE_BLOCKED ->
                                    messenger.show(strings.groupLiveShareBlocked, duration = SnackbarDuration.Long)
                                HomeLiveSharingTapAction.OPEN_SETUP_SHEET ->
                                    showHomeSharing = true
                            }
                        }
                    },
                    liveSharingActive = uiState.liveShareState.status == LiveShareStatus.ACTIVE,
                    rxLiveRide = rxLiveRide,
                    liveRideState = liveRideState,
                    watcherInboxInvite = activeWatcherInvite,
                    applyStatusBarsPadding = false,
                    floatingBottomSpace = if (classicLayoutOn && tabBarFloats) {
                        maxOf(startDockHeight, tabBarSpace + CLASSIC_START_DOCK_HEIGHT) + 12.dp
                    } else null,
                    onWatchLiveInvite = { invite ->
                        AnalyticsManager.trackWatcherPushOpened()
                        app.openLiveSessionViewer(invite.sessionId)
                    },
                    trustedWatcherCount = uiState.trustedWatchers.size,
                    onManageWatchers = { showHomeSharing = true },
                    isStandbyActive = uiState.isStandbyActive,
                    onStopStandby = viewModel::stopStandby,
                    showHandsFreeTip = showHandsFreeTip,
                    onEnableHandsFree = {
                        val canArm = hasLocationPermission &&
                            uiState.trackingState == TrackingState.IDLE &&
                            uiState.liveShareState.status != LiveShareStatus.ACTIVE &&
                            uiState.liveShareState.status != LiveShareStatus.STARTING
                        viewModel.enableHandsFreeFromHome(canArmStandbyNow = canArm)
                        if (!canArm) {
                            messenger.show(strings.handsFreeEnabledConfirmation)
                        }
                    },
                    onDismissHandsFreeTip = viewModel::dismissHandsFreeTip,
                    classicLayoutOn = classicLayoutOn,
                    classicWeekGoal = classicWeekGoal,
                    classicRecapReady = classicRecapReady,
                    recapStats = recapStats,
                    onOpenRecap = onOpenRecap,
                    onCloseRecap = onCloseRecap,
                    onSelectWeekGoal = { nextGoal ->
                        `in`.shvms.trackme.domain.home.ClassicHomeLayout.saveWeeklyGoal(context, nextGoal)
                    },
                )
                }
            }

            // TASK-393: one-time notice for riders who had idle hands-free standby enabled pre-1.9.6.
            if (showStandbyOneTapNotice && uiState.trackingState == TrackingState.IDLE) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = strings.standbyOneTapNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = app.preferencesManager::dismissStandbyOneTapNotice) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = strings.cancel,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            var radialInteractionActive by remember { mutableStateOf(false) }
            var modeStripExpanded by remember { mutableStateOf(false) }
            var modeStripInteractedThisSession by remember { mutableStateOf(false) }
            LaunchedEffect(
                dashboardVisible,
                uiState.dashboardSummaryResolved,
                uiState.dashboardSummary.lifetimeActivityCount,
                uiState.selectedDashboardPersona,
                modeStripInteractedThisSession,
            ) {
                if (!dashboardVisible) {
                    modeStripExpanded = false
                    radialInteractionActive = false
                } else if (shouldAutoExpandQuickActivityModes(
                        isSummaryResolved = uiState.dashboardSummaryResolved,
                        lifetimeActivityCount = uiState.dashboardSummary.lifetimeActivityCount,
                        selectedPersona = uiState.selectedDashboardPersona,
                        hasInteractedThisSession = modeStripInteractedThisSession,
                    )
                ) {
                    modeStripExpanded = true
                }
            }

            AnimatedVisibility(
                visible = dashboardVisible,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = if (animationsEnabled) fadeIn(tween(300, delayMillis = 320)) else EnterTransition.None,
                exit = if (animationsEnabled) fadeOut(tween(300)) else ExitTransition.None,
            ) {
                if (classicLayoutOn) {
                    Column(
                        // NavHost already consumes Scaffold's bottomBar + system navigationBars
                        // inset via innerPadding; do not add navigationBarsPadding() here or
                        // 3-button nav bars push the dock upward over the last card.
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { startDockHeight = with(hudDensity) { it.height.toDp() } }
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 16.dp + tabBarSpace),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        minutesUntilSunset?.let { minutes ->
                            ClassicDockLine(
                                text = String.format(java.util.Locale.getDefault(), strings.sunsetSoon, minutes),
                                overCards = tabBarFloats,
                            )
                        }
                        startProximity?.let { proximity ->
                            ClassicDockLine(
                                text = String.format(
                                    java.util.Locale.getDefault(),
                                    strings.startProximityLine,
                                    proximity.levelName,
                                ),
                                overCards = tabBarFloats,
                            )
                        }
                        ClassicStartDock(
                            selectedPersona = uiState.selectedDashboardPersona,
                            personaLabel = strings.personaLabel(uiState.selectedDashboardPersona),
                            changeActivityLabel = strings.dashboardChangeActivity,
                            startLabel = strings.notifReadyForNextTripStartAction,
                            onOpenStartSheet = { showDashboardPersonaPicker = true },
                            onStartImmediately = {
                                val method = if (dashboardSelectionCameFromPicker) {
                                    ActivityStartMethod.PERSONA_PICKER
                                } else ActivityStartMethod.PRIMARY
                                dashboardSelectionCameFromPicker = false
                                beginDashboardStart(uiState.selectedDashboardPersona, method)
                            },
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        RadialStartRideButton(
                            onOpenAllPersonas = { showDashboardPersonaPicker = true },
                            onStartRide = { persona ->
                                val method = if (dashboardSelectionCameFromPicker ||
                                    persona != uiState.selectedDashboardPersona
                                ) {
                                    ActivityStartMethod.PERSONA_PICKER
                                } else ActivityStartMethod.PRIMARY
                                dashboardSelectionCameFromPicker = false
                                viewModel.selectDashboardPersona(persona)
                                beginDashboardStart(persona, method)
                            },
                            onAbortRideStart = { method ->
                                AnalyticsManager.trackRideStartAborted(method)
                            },
                            preselectedPersona = uiState.selectedDashboardPersona,
                            showEmbeddedPersonaButton = false,
                            onInteractionActiveChange = { active ->
                                radialInteractionActive = active
                                if (active) {
                                    modeStripExpanded = false
                                    modeStripInteractedThisSession = true
                                }
                            },
                            modifier = Modifier
                                .navigationBarsPadding()
                                .padding(bottom = 8.dp),
                        )
                        AnimatedVisibility(
                            visible = !radialInteractionActive,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 102.dp),
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                // §6.1.6 #28 — the one moment the fact is actionable: the rider has not set off
                                // yet and is deciding. A fact and a number, no advice — whether that is enough
                                // daylight is their call, and an app that adds "be careful" is saying something
                                // it cannot know. Absent entirely when sunset is far away or already past.
                                minutesUntilSunset?.let { minutes ->
                                    Text(
                                        text = String.format(java.util.Locale.getDefault(), strings.sunsetSoon, minutes),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 8.dp),
                                    )
                                }
                                // §6.1.2 #10b. Sits with the sunset line because both are the same kind of
                                // thing: a fact that is only worth stating in the seconds before someone sets
                                // off, stated once and never chased.
                                startProximity?.let { proximity ->
                                    Text(
                                        text = String.format(
                                            java.util.Locale.getDefault(),
                                            strings.startProximityLine,
                                            proximity.levelName,
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(bottom = 8.dp),
                                    )
                                }
                                QuickActivityModeStrip(
                                    selectedPersona = uiState.selectedDashboardPersona,
                                    expanded = modeStripExpanded,
                                    onToggleExpanded = {
                                        modeStripInteractedThisSession = true
                                        modeStripExpanded = !modeStripExpanded
                                    },
                                    onSelectPersona = { persona ->
                                        resolveQuickActivityModeTap(uiState.selectedDashboardPersona, persona)?.let { next ->
                                            AnalyticsManager.trackActivityModeChipSelected(
                                                persona = next,
                                                previousPersona = uiState.selectedDashboardPersona,
                                            )
                                            viewModel.selectDashboardPersona(next)
                                            dashboardSelectionCameFromPicker = true
                                        }
                                        modeStripInteractedThisSession = true
                                        modeStripExpanded = false
                                    },
                                )
                                if (rxLiveRide) {
                                    Spacer(Modifier.height(6.dp))
                                    AssistChip(
                                        onClick = { showHomeSharing = true },
                                        label = { Text(strings.liveRideShareLiveSwitch) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = androidx.compose.material.icons.Icons.Default.Sensors,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showDiscardRideDialog) {
                val offerHandsFreeInDiscard = !uiState.autoTripChainingEnabled
                LaunchedEffect(offerHandsFreeInDiscard) {
                    if (offerHandsFreeInDiscard) {
                        AnalyticsManager.trackHandsFreeOfferShown("discard_dialog")
                    }
                }
                AlertDialog(
                    // Blocking dialog: an outside tap or back press must not silently close this
                    // without picking a side. Neither stopTracking() branch would run, leaving the
                    // stop action frozen mid-flight since the ride was never actually stopped.
                    onDismissRequest = { /* Blocking dialog, do nothing */ },
                    title = { Text(strings.discardRideTitle) },
                    text = {
                        Text(
                            if (offerHandsFreeInDiscard) strings.discardRideHandsFreeMessage
                            else strings.discardRideMessage
                        )
                    },
                    confirmButton = {
                        if (offerHandsFreeInDiscard) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalAlignment = Alignment.End,
                            ) {
                                Button(
                                    onClick = {
                                        showDiscardRideDialog = false
                                        AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.SHORT_INDOOR_TEST)
                                        if (uiState.isCurrentRideAutoStarted) {
                                            AnalyticsManager.trackHandsFreeFalseStartAborted(
                                                elapsedSeconds = (uiState.elapsedDurationMillis / 1000L).toInt(),
                                                distanceMeters = uiState.distanceMeters.toInt(),
                                            )
                                        }
                                        viewModel.discardAndArmStandby()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp),
                                ) {
                                    Text(strings.discardAndAutoStartNextTrip)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    TextButton(
                                        onClick = {
                                            showDiscardRideDialog = false
                                            viewModel.stopTracking()
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(strings.saveAnyway)
                                    }
                                    TextButton(
                                        onClick = {
                                            showDiscardRideDialog = false
                                            AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.SHORT_INDOOR_TEST)
                                            if (uiState.isCurrentRideAutoStarted) {
                                                AnalyticsManager.trackHandsFreeFalseStartAborted(
                                                    elapsedSeconds = (uiState.elapsedDurationMillis / 1000L).toInt(),
                                                    distanceMeters = uiState.distanceMeters.toInt(),
                                                )
                                            }
                                            viewModel.stopTracking(discardNearEmptyRide = true)
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text(strings.justDiscard)
                                    }
                                }
                            }
                        } else {
                            TextButton(
                                onClick = {
                                    showDiscardRideDialog = false
                                    AnalyticsManager.trackRideStartAborted(RideStartAbortMethod.SHORT_INDOOR_TEST)
                                    if (uiState.isCurrentRideAutoStarted) {
                                        AnalyticsManager.trackHandsFreeFalseStartAborted(
                                            elapsedSeconds = (uiState.elapsedDurationMillis / 1000L).toInt(),
                                            distanceMeters = uiState.distanceMeters.toInt(),
                                        )
                                    }
                                    viewModel.stopTracking(discardNearEmptyRide = true)
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(strings.discardRide)
                            }
                        }
                    },
                    dismissButton = if (offerHandsFreeInDiscard) null else {
                        {
                            TextButton(
                                onClick = {
                                    showDiscardRideDialog = false
                                    // No optimistic "Saving ride…" here. Only the service knows whether the
                                    // ride survives, and announcing an intent that the outcome then
                                    // contradicts is what produced two stacked, opposing messages.
                                    viewModel.stopTracking()
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(strings.saveAnyway)
                            }
                        }
                    }
                )
            }
        }
    }
}

/** Keeps Google's logo and ours visible above the ride card while riding. */
internal fun rideMapBottomPadding(rideCardHeight: Dp, tabBarSpace: Dp): Dp = rideCardHeight + 14.dp + tabBarSpace

/** Start (68 dp) and its 16 dp gap to the tab bar. */
private val CLASSIC_START_DOCK_HEIGHT = 84.dp

/** A line above Start. Cards scroll behind it now, so it carries its own background there. */
@Composable
private fun ClassicDockLine(text: String, overCards: Boolean) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(bottom = 6.dp)
            .then(
                if (overCards) {
                    Modifier
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                } else Modifier
            ),
    )
}

@Composable
internal fun ClassicStartDock(
    selectedPersona: RidePersona,
    personaLabel: String,
    changeActivityLabel: String,
    startLabel: String,
    onOpenStartSheet: () -> Unit,
    onStartImmediately: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // `#artboard-Main` (shvm 15:24): round 68dp blue Play button dead-centered in a 3-part row
    // with the activity chip right-aligned in the left column, exact 12dp gap (34 + 12 = 46dp).
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 46.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    onClick = onOpenStartSheet,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("classic_activity_chip"),
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = selectedPersona.icon(),
                            contentDescription = changeActivityLabel,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = personaLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
        Surface(
            onClick = onStartImmediately,
            modifier = Modifier
                .size(68.dp)
                .testTag("classic_start_button"),
            shape = androidx.compose.foundation.shape.CircleShape,
            color = androidx.compose.ui.graphics.Color(0xFF0077B6),
            shadowElevation = 8.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = startLabel,
                    tint = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.size(34.dp),
                )
            }
        }
    }
}
