package `in`.shvms.trackme.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import `in`.shvms.trackme.service.TrackingManager
import `in`.shvms.trackme.service.TrackingService
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.auth.AuthManager
import `in`.shvms.trackme.data.local.AppPreferencesManager
import `in`.shvms.trackme.data.local.HomeDashboardRepository
import `in`.shvms.trackme.data.local.dao.HomeDashboardRoutePoint
import `in`.shvms.trackme.data.remote.FirestoreSyncManager
import `in`.shvms.trackme.data.remote.SyncResult
import `in`.shvms.trackme.data.remote.TrustedWatcher
import `in`.shvms.trackme.data.remote.TrustedWatchersRepository
import `in`.shvms.trackme.data.remote.WatcherInboxInvite
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.domain.processor.TrackingV2Snapshot
import `in`.shvms.trackme.data.remote.LiveShareManager
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.data.remote.LiveShareStatus
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import java.util.concurrent.TimeUnit
import java.util.Locale

/** Shared live-HUD formatting so the foreground HUD and PiP can never drift. */
internal object LiveRideMetricFormatter {
    fun distance(distanceMeters: Float, imperial: Boolean): String =
        `in`.shvms.trackme.domain.UnitFormatter.distance(distanceMeters.toDouble(), imperial)

    fun speed(speedMps: Float, imperial: Boolean): String =
        `in`.shvms.trackme.domain.UnitFormatter.speed(speedMps.toDouble(), imperial)

    /** The shipped active HUD is kilometre-pace in both unit modes; PiP deliberately matches it. */
    fun pace(speedMps: Float): String = `in`.shvms.trackme.domain.UnitFormatter.pace(
        mps = speedMps.toDouble(),
        imperial = false,
    )

    fun averageSpeedMps(distanceMeters: Float, durationMillis: Long): Float {
        if (durationMillis <= 0L || !distanceMeters.isFinite() || distanceMeters <= 0f) return 0f
        return distanceMeters / (durationMillis / 1000f)
    }

    fun averageSpeedText(distanceMeters: Float, durationMillis: Long, imperial: Boolean): String =
        speed(averageSpeedMps(distanceMeters, durationMillis), imperial)

    fun averagePaceText(distanceMeters: Float, durationMillis: Long): String =
        pace(averageSpeedMps(distanceMeters, durationMillis))

    fun gpsAccuracyLabel(accuracyMeters: Float?, imperial: Boolean): String {
        if (accuracyMeters == null || !accuracyMeters.isFinite() || accuracyMeters < 0f) return "GPS"
        val rounded = `in`.shvms.trackme.domain.UnitFormatter.elevation(accuracyMeters.toDouble(), imperial)
        return "GPS ±$rounded"
    }
}

data class HomeUiState(
    val trackingState: TrackingState = TrackingState.IDLE,
    val pathPoints: List<LatLng> = emptyList(),
    val distanceText: String = "0.00 km",
    val durationText: String = "00:00:00",
    /** Total wall-clock time since start, including paused segments — see [formatElapsedDuration]. */
    /** Bare elapsed figure. The "Total" label is added by the HUD, which has the strings. */
    val elapsedDurationText: String = "00:00:00",
    val elapsedDurationMillis: Long = 0L,
    val distanceMeters: Float = 0f,
    val speedMetersPerSecond: Float = 0f,
    val durationMillis: Long = 0L,
    val speedText: String = "0.0 km/h",
    val avgSpeedText: String = "0.0 km/h",
    /** Meaningful only for personas where `usesPace` holds — walk and run. See [formatPace]. */
    val paceText: String = "--:-- /km",
    val avgPaceText: String = "--:-- /km",
    val timeSinceLastGps: Long = 0L,
    val gpsAccuracyMeters: Float? = null,
    val rideStartTimeMillis: Long? = null,
    val autoPauseEnabled: Boolean = true,
    val imperialUnits: Boolean = false,
    val liveShareState: LiveShareState = LiveShareState(),
    val isAutoPaused: Boolean = false,
    val inferredActivityType: `in`.shvms.trackme.domain.processor.InferredActivityType = `in`.shvms.trackme.domain.processor.InferredActivityType.RUN_OR_TREK,
    val selectedPersona: `in`.shvms.trackme.domain.model.RidePersona = `in`.shvms.trackme.domain.model.RidePersona.AUTO,
    /** TASK-274 process-local debug shadow. Null in release builds and before the first V2 fix. */
    val debugTrackingV2: TrackingV2Snapshot? = null,
    val selectedDashboardPersona: `in`.shvms.trackme.domain.model.RidePersona = `in`.shvms.trackme.domain.model.RidePersona.AUTO,
    val dashboardSummary: HomeDashboardSummary = HomeDashboardSummary.empty(0L),
    /** False until Room has emitted at least one authoritative dashboard projection. */
    val dashboardSummaryResolved: Boolean = false,
    val isDashboardReconciling: Boolean = true,
    val dashboardSyncNeedsAction: Boolean = false,
    val isAuthenticated: Boolean = false,
    val userName: String? = null,
    val trustedWatchers: List<TrustedWatcher> = emptyList(),
    val watcherInboxInvite: WatcherInboxInvite? = null,
    val isStandbyActive: Boolean = false,
    val isCurrentRideAutoStarted: Boolean = false,
    val autoTripChainingEnabled: Boolean = false,
    val autoEndDwellMinutes: Int = 10,
    val autoTripChainingTipDismissed: Boolean = false,
)

class HomeViewModel(
    private val trackingManager: TrackingManager,
    private val authManager: AuthManager,
    private val liveShareManager: LiveShareManager,
    private val preferencesManager: AppPreferencesManager,
    private val dashboardRepository: HomeDashboardRepository,
    private val firestoreSyncManager: FirestoreSyncManager,
    private val trustedWatchersRepository: TrustedWatchersRepository,
) : ViewModel() {

    private val selectedDashboardPersona = MutableStateFlow(preferencesManager.lastStartedPersona.value)
    private val _dashboardRoute = MutableStateFlow<List<HomeDashboardRoutePoint>>(emptyList())
    val dashboardRoute: StateFlow<List<HomeDashboardRoutePoint>> = _dashboardRoute.asStateFlow()
    private var loadedDashboardRouteId: Long? = null

    private data class DashboardState(
        val summary: HomeDashboardSummary,
        val persona: `in`.shvms.trackme.domain.model.RidePersona,
        val resolved: Boolean,
        val reconciling: Boolean,
        val syncNeedsAction: Boolean,
    )

    private val dashboardSummary = dashboardRepository.summary
        .map<HomeDashboardSummary, HomeDashboardSummary?> { it }
        .onStart { emit(null) }

    private val dashboardState = combine(
        dashboardSummary,
        selectedDashboardPersona,
        dashboardRepository.isReconciling,
        firestoreSyncManager.syncResult,
    ) { summary, persona, reconciling, syncResult ->
        DashboardState(
            summary = summary ?: HomeDashboardSummary.empty(0L),
            persona = persona,
            resolved = summary != null,
            reconciling = reconciling,
            syncNeedsAction = syncResult is SyncResult.Error,
        )
    }

    init {
        viewModelScope.launch {
            preferencesManager.lastStartedPersona.collect { committed ->
                selectedDashboardPersona.value = committed
            }
        }
    }

    // One-shot, Context-free UI events (service commands + toast-worthy outcomes). The
    // ViewModel must not hold a Context, so it emits data describing WHAT happened; HomeScreen
    // (which has a real Context/LocalAppStrings) decides how to present it.
    sealed class UiEvent {
        data class SendServiceCommand(val action: String) : UiEvent()
        object LiveShareAuthRequired : UiEvent()
        data class LiveShareStarted(
            val isTrackingActive: Boolean,
            val notifiedWatchersCount: Int = 0,
        ) : UiEvent()
        object LiveShareAuthExpired : UiEvent()
        data class LiveShareRateLimited(val retryAfterSeconds: Int?) : UiEvent()
        data class LiveShareGracefulError(val message: String) : UiEvent()
        object LiveShareStopped : UiEvent()
    }

    private val _uiEvent = MutableSharedFlow<UiEvent>()
    val uiEvent: SharedFlow<UiEvent> = _uiEvent

    private data class TrackingPositionTuple(
        val state: TrackingState,
        val points: List<LatLng>,
        val distanceMeters: Float,
        val debugV2: TrackingV2Snapshot?,
        val isStandbyActive: Boolean,
    )

    private val trackingStatsGroup1 = combine(
        trackingManager.trackingState,
        trackingManager.pathPoints,
        trackingManager.totalDistance,
        trackingManager.trackingV2Snapshot,
        trackingManager.isStandbyActive,
    ) { state, points, distance, debugV2, isStandby ->
        TrackingPositionTuple(state, points, distance, debugV2, isStandby)
    }

    /** [Triple] can't hold 4 values, so duration/speed/GPS-age/elapsed share one small tuple. */
    private data class DurationSpeedTuple(
        val durationMillis: Long,
        val speedMps: Float,
        val timeSinceLastGps: Long,
        val elapsedMillis: Long
    )

    private val trackingStatsGroup2 = combine(
        trackingManager.rideDurationInMillis,
        trackingManager.currentSpeed,
        trackingManager.timeSinceLastGps,
        trackingManager.elapsedDurationInMillis
    ) { duration, speed, timeSinceLastGps, elapsed ->
        DurationSpeedTuple(duration, speed, timeSinceLastGps, elapsed)
    }

    private data class PersonaAutoStartTuple(
        val isAutoPaused: Boolean,
        val inferredActivityType: `in`.shvms.trackme.domain.processor.InferredActivityType,
        val selectedPersona: `in`.shvms.trackme.domain.model.RidePersona,
        val isCurrentRideAutoStarted: Boolean,
        val gpsAccuracyMeters: Float?,
        val rideStartTimeMillis: Long?,
        val autoPauseEnabled: Boolean,
    )

    private val trackingStatsGroup3 = combine(
        trackingManager.isAutoPaused,
        trackingManager.inferredActivityType,
        trackingManager.selectedPersona,
        trackingManager.isCurrentRideAutoStarted,
        combine(
            trackingManager.gpsAccuracyMeters,
            trackingManager.rideStartTimeMillis,
            trackingManager.autoPauseEnabled,
        ) { accuracy, startTime, autoPauseEnabled -> Triple(accuracy, startTime, autoPauseEnabled) },
    ) { isAutoPaused, inferredActivityType, selectedPersona, isAutoStarted, meta ->
        PersonaAutoStartTuple(
            isAutoPaused = isAutoPaused,
            inferredActivityType = inferredActivityType,
            selectedPersona = selectedPersona,
            isCurrentRideAutoStarted = isAutoStarted,
            gpsAccuracyMeters = meta.first,
            rideStartTimeMillis = meta.second,
            autoPauseEnabled = meta.third,
        )
    }

    private data class HandsFreePrefTuple(
        val unitSystem: String,
        val autoTripChainingEnabled: Boolean,
        val autoEndDwellMinutes: Int,
        val autoTripChainingTipDismissed: Boolean,
    )

    private val handsFreePrefs = combine(
        preferencesManager.unitSystem,
        preferencesManager.autoTripChainingEnabled,
        preferencesManager.autoEndDwellMinutes,
        preferencesManager.autoTripChainingTipDismissed,
    ) { unitSystem, chainingEnabled, dwellMins, tipDismissed ->
        HandsFreePrefTuple(unitSystem, chainingEnabled, dwellMins, tipDismissed)
    }

    private val trackingStats = combine(
        trackingStatsGroup1,
        trackingStatsGroup2,
        trackingStatsGroup3,
        handsFreePrefs,
    ) { g1, g2, g3, prefsTuple ->
        val imperial = prefsTuple.unitSystem == "imperial"
        HomeUiState(
            trackingState = g1.state,
            pathPoints = g1.points,
            distanceText = formatDistance(g1.distanceMeters, imperial),
            durationText = formatDuration(g2.durationMillis),
            elapsedDurationText = formatElapsedDuration(g2.elapsedMillis),
            elapsedDurationMillis = g2.elapsedMillis,
            distanceMeters = g1.distanceMeters,
            speedMetersPerSecond = g2.speedMps,
            durationMillis = g2.durationMillis,
            speedText = formatSpeed(g2.speedMps, imperial),
            avgSpeedText = LiveRideMetricFormatter.averageSpeedText(g1.distanceMeters, g2.durationMillis, imperial),
            paceText = formatPace(g2.speedMps),
            avgPaceText = LiveRideMetricFormatter.averagePaceText(g1.distanceMeters, g2.durationMillis),
            timeSinceLastGps = g2.timeSinceLastGps,
            gpsAccuracyMeters = g3.gpsAccuracyMeters,
            rideStartTimeMillis = g3.rideStartTimeMillis,
            autoPauseEnabled = g3.autoPauseEnabled,
            imperialUnits = imperial,
            isAutoPaused = g3.isAutoPaused,
            inferredActivityType = g3.inferredActivityType,
            selectedPersona = g3.selectedPersona,
            debugTrackingV2 = g1.debugV2,
            isStandbyActive = g1.isStandbyActive,
            isCurrentRideAutoStarted = g3.isCurrentRideAutoStarted,
            autoTripChainingEnabled = prefsTuple.autoTripChainingEnabled,
            autoEndDwellMinutes = prefsTuple.autoEndDwellMinutes,
            autoTripChainingTipDismissed = prefsTuple.autoTripChainingTipDismissed,
        )
    }

    val trackingV2LastComparison = trackingManager.trackingV2LastComparison

    private val watcherState = combine(
        trustedWatchersRepository.watchers,
        trustedWatchersRepository.inboxInvite,
    ) { watchers, inboxInvite -> watchers to inboxInvite }

    val uiState = combine(
        trackingStats,
        liveShareManager.state,
        authManager.currentUser,
        dashboardState,
        watcherState,
    ) { stats, liveShare, user, dashboard, watchersPair ->
        stats.copy(
            liveShareState = liveShare,
            isAuthenticated = user != null,
            userName = user?.displayName,
            selectedDashboardPersona = dashboard.persona,
            dashboardSummary = dashboard.summary,
            dashboardSummaryResolved = dashboard.resolved,
            isDashboardReconciling = dashboard.reconciling,
            dashboardSyncNeedsAction = dashboard.syncNeedsAction,
            trustedWatchers = watchersPair.first,
            watcherInboxInvite = watchersPair.second,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    private fun formatDistance(distanceMeters: Float, imperial: Boolean): String {
        return LiveRideMetricFormatter.distance(distanceMeters, imperial)
    }

    private fun formatDuration(millis: Long): String {
        var milliseconds = millis
        val hours = TimeUnit.MILLISECONDS.toHours(milliseconds)
        milliseconds -= TimeUnit.HOURS.toMillis(hours)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(milliseconds)
        milliseconds -= TimeUnit.MINUTES.toMillis(minutes)
        val seconds = TimeUnit.MILLISECONDS.toSeconds(milliseconds)
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun formatSpeed(speedMps: Float, imperial: Boolean): String {
        return LiveRideMetricFormatter.speed(speedMps, imperial)
    }

    /**
     * Total wall-clock time since the ride started, including paused segments — shown as a
     * smaller caption under the (active, paused-excluded) headline DURATION stat, for every
     * persona. Reuses [formatDuration]'s HH:MM:SS formatting so the two stay visually aligned.
     */
    private fun formatElapsedDuration(millis: Long): String {
        return formatDuration(millis)
    }

    /**
     * Walking pace (minutes:seconds per km) computed from the same live GPS speed that feeds
     * [formatSpeed] — a real-time pace, matching how fitness apps show "current pace" (not an
     * average over the whole ride). Shown instead of [formatSpeed] only for
     * [in.shvms.trackme.domain.model.RidePersona.WALK]; cycling/motorbike/car keep live speed,
     * where km/h is the natural unit.
     */
    private fun formatPace(speedMps: Float): String {
        return LiveRideMetricFormatter.pace(speedMps)
    }

    fun startTracking(persona: `in`.shvms.trackme.domain.model.RidePersona = `in`.shvms.trackme.domain.model.RidePersona.AUTO) {
        trackingManager.setSelectedPersona(persona)
        sendCommandToService(TrackingService.ACTION_START_OR_RESUME_SERVICE)
    }

    fun selectDashboardPersona(persona: `in`.shvms.trackme.domain.model.RidePersona) {
        selectedDashboardPersona.value = persona
    }

    fun loadDashboardRoute(localId: Long) {
        if (loadedDashboardRouteId == localId) return
        loadedDashboardRouteId = localId
        _dashboardRoute.value = emptyList()
        viewModelScope.launch {
            _dashboardRoute.value = dashboardRepository.routePreview(localId)
        }
    }

    fun pauseTracking() {
        sendCommandToService(TrackingService.ACTION_PAUSE_SERVICE)
    }

    fun stopTracking(discardNearEmptyRide: Boolean = false) {
        sendCommandToService(
            if (discardNearEmptyRide) TrackingService.ACTION_DISCARD_NEAR_EMPTY_RIDE
            else TrackingService.ACTION_STOP_SERVICE
        )
    }

    fun discardAndArmStandby() {
        preferencesManager.setAutoTripChainingEnabled(true)
        AnalyticsManager.trackHandsFreeEnabled(
            surface = "discard_dialog",
            dwellMinutes = preferencesManager.autoEndDwellMinutes.value,
        )
        sendCommandToService(TrackingService.ACTION_DISCARD_AND_ARM_STANDBY)
    }

    fun enableHandsFreeFromHome(canArmStandbyNow: Boolean) {
        preferencesManager.setAutoTripChainingEnabled(true)
        AnalyticsManager.trackHandsFreeEnabled(
            surface = "home_top_slot",
            dwellMinutes = preferencesManager.autoEndDwellMinutes.value,
        )
        if (canArmStandbyNow) {
            sendCommandToService(TrackingService.ACTION_ARM_STANDBY_FROM_HOME)
        }
    }

    fun dismissHandsFreeTip() {
        preferencesManager.setAutoTripChainingTipDismissed(true)
    }

    fun enableHandsFreeFromPostRideReveal() {
        preferencesManager.setAutoTripChainingEnabled(true)
        AnalyticsManager.trackHandsFreeEnabled(
            surface = "post_ride_reveal",
            dwellMinutes = preferencesManager.autoEndDwellMinutes.value,
        )
    }

    fun stopStandby() {
        AnalyticsManager.trackHandsFreeDisabled(surface = "standby_banner")
        sendCommandToService(TrackingService.ACTION_STOP_STANDBY)
    }

    private fun sendCommandToService(action: String) {
        viewModelScope.launch { _uiEvent.emit(UiEvent.SendServiceCommand(action)) }
    }

    fun startLiveShare(
        durationMinutes: Int,
        stopOnRideEnd: Boolean,
        watcherUids: List<String> = emptyList(),
        isLiveSharePrimary: Boolean = false,
        sharedWatcherNames: List<String> = emptyList(),
        notifyWatchersOnEnd: Boolean = true,
    ) {
        viewModelScope.launch {
            if (authManager.currentUser.value == null) {
                _uiEvent.emit(UiEvent.LiveShareAuthRequired)
                return@launch
            }
            val username = authManager.currentUser.value?.displayName
            val result = liveShareManager.startSession(
                durationMinutes = durationMinutes,
                username = username,
                stopOnRideEnd = stopOnRideEnd,
                watcherUids = watcherUids,
                isLiveSharePrimary = isLiveSharePrimary,
                sharedWatcherNames = sharedWatcherNames,
                notifyWatchersOnEnd = notifyWatchersOnEnd,
            )
            val started = result.getOrNull()
            if (started != null) {
                val isTracking = uiState.value.trackingState == TrackingState.TRACKING || uiState.value.trackingState == TrackingState.PAUSED
                _uiEvent.emit(
                    UiEvent.LiveShareStarted(
                        isTrackingActive = isTracking,
                        notifiedWatchersCount = started.notifiedWatchersCount,
                    )
                )
            } else {
                emitLiveShareError(result.exceptionOrNull())
            }
        }
    }

    fun stopLiveShare(
        reason: String = "Live sharing stopped manually by user.",
        stopKind: `in`.shvms.trackme.data.remote.LiveShareStopKind = `in`.shvms.trackme.data.remote.LiveShareStopKind.RIDER_CONFIRMED,
    ) {
        viewModelScope.launch {
            val result = liveShareManager.stopSession(reason = reason, stopKind = stopKind)
            if (result.isSuccess) {
                _uiEvent.emit(UiEvent.LiveShareStopped)
            } else {
                emitLiveShareError(result.exceptionOrNull())
            }
        }
    }

    fun keepRecordingAfterLiveShare() {
        AnalyticsManager.trackLiveShareStoppedKeepRide()
        liveShareManager.demotePrimaryToRideOnly()
        stopLiveShare("User stopped live sharing and kept recording ride.")
    }

    fun toggleWatcherAutoNotify(watcherUid: String, enabled: Boolean) {
        viewModelScope.launch {
            trustedWatchersRepository.setAutoNotify(watcherUid, enabled)
        }
    }

    fun removeTrustedWatcher(watcherUid: String) {
        viewModelScope.launch {
            trustedWatchersRepository.removeWatcher(watcherUid)
        }
    }

    fun refreshWatcherInbox() {
        viewModelScope.launch {
            trustedWatchersRepository.refreshInbox()
        }
    }

    suspend fun createWatcherInviteLink(): Result<String> =
        trustedWatchersRepository.createWatcherInviteLink()

    private suspend fun emitLiveShareError(error: Throwable?) {
        when {
            LiveShareManager.isAuthenticationError(error) -> _uiEvent.emit(UiEvent.LiveShareAuthExpired)
            LiveShareManager.isRateLimitError(error) -> _uiEvent.emit(
                UiEvent.LiveShareRateLimited((error as? `in`.shvms.trackme.data.remote.LiveShareHttpException)?.retryAfterSeconds)
            )
            else -> _uiEvent.emit(UiEvent.LiveShareGracefulError(LiveShareManager.formatGracefulError(error)))
        }
    }
}

class HomeViewModelFactory(
    private val trackingManager: TrackingManager,
    private val authManager: AuthManager,
    private val liveShareManager: LiveShareManager,
    private val preferencesManager: AppPreferencesManager,
    private val dashboardRepository: HomeDashboardRepository,
    private val firestoreSyncManager: FirestoreSyncManager,
    private val trustedWatchersRepository: TrustedWatchersRepository,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(HomeViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return HomeViewModel(
                trackingManager,
                authManager,
                liveShareManager,
                preferencesManager,
                dashboardRepository,
                firestoreSyncManager,
                trustedWatchersRepository,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
