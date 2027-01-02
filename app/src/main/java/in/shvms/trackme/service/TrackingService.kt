package `in`.shvms.trackme.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import `in`.shvms.trackme.R
import `in`.shvms.trackme.BuildConfig
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.settings.DebugSettings
import `in`.shvms.trackme.data.local.dao.RideDao
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.presentationLatitude
import `in`.shvms.trackme.data.local.entity.presentationLongitude
import `in`.shvms.trackme.data.remote.LivePresence
import `in`.shvms.trackme.data.remote.LiveShareManager
import `in`.shvms.trackme.data.remote.LiveShareStatus
import `in`.shvms.trackme.data.remote.LiveShareStopKind
import `in`.shvms.trackme.domain.live.coordinateRideEndFinalization
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.utils.RideUtils
import `in`.shvms.trackme.utils.StorageHealthMonitor
import `in`.shvms.trackme.domain.notifications.ForgottenRideNotice
import `in`.shvms.trackme.service.notifications.ForgottenRideNotifier
import `in`.shvms.trackme.service.notifications.GroupPresenceNotifier
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.getAppStrings
import java.util.Locale
import `in`.shvms.trackme.ui.community.statusLabelForCode
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationResult
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import `in`.shvms.trackme.data.local.countsAsMovingTime
import `in`.shvms.trackme.data.local.dashboardActiveDurationFromPoints
import `in`.shvms.trackme.domain.processor.TrackingV2Estimator
import `in`.shvms.trackme.domain.processor.TrackingV2PowerMode
import `in`.shvms.trackme.domain.processor.TrackingV2Point
import `in`.shvms.trackme.domain.processor.TrackingV2Sample
import `in`.shvms.trackme.domain.processor.TrackingV2Snapshot
import `in`.shvms.trackme.domain.tracking.DwellDetector
import `in`.shvms.trackme.domain.tracking.DwellState
import `in`.shvms.trackme.domain.tracking.DwellEvaluationResult
import `in`.shvms.trackme.domain.tracking.HandsFreeReliabilityPolicy
import `in`.shvms.trackme.service.notifications.AutoTripNotifier

enum class TrackingState {
    IDLE, TRACKING, PAUSED, GPS_LOST, GPS_DISABLED, STORAGE_LOW
}

/** Pure transition predicates keep GPS telemetry edge-triggered and unit-testable. */
internal fun shouldEmitGpsPauseTelemetry(state: TrackingState): Boolean = state == TrackingState.TRACKING

internal fun shouldEmitGpsResumeTelemetry(state: TrackingState): Boolean =
    state == TrackingState.GPS_LOST || state == TrackingState.GPS_DISABLED

/**
 * Serializes ride-point writes and lets finalization await the writes that existed when it began.
 *
 * Location callbacks, manual pause, and Stop are separate callbacks. Launching their database work
 * directly on [Dispatchers.IO] gives no ordering guarantee, so Stop could reconstruct a ride before
 * the pause marker (or the final GPS fix) reached Room. The chain preserves callback order without
 * blocking the main thread.
 */
internal class OrderedWriteChain(private val scope: CoroutineScope) {
    private val lock = Any()
    private var tail: Job? = null

    fun enqueue(block: suspend () -> Unit): Job = synchronized(lock) {
        val previous = tail
        scope.launch {
            previous?.join()
            block()
        }.also { tail = it }
    }

    suspend fun awaitPending() {
        val snapshot = synchronized(lock) { tail }
        snapshot?.join()
    }
}

class TrackingService : Service() {

    private lateinit var locationHelper: LocationHelper
    private lateinit var rideDao: RideDao
    private lateinit var trackingManager: TrackingManager
    private lateinit var liveShareManager: LiveShareManager
    private lateinit var groupSessionManager: `in`.shvms.trackme.data.remote.GroupSessionManager

    /**
     * §4.6: presence is an **orthogonal flag**, not a new [TrackingState] value. It composes with
     * whatever the recorder is doing — a member can be in a group while idle, riding, or paused,
     * and each combination is valid.
     */
    private var presenceMode = false
        set(value) {
            field = value
            isPresenceOn = value
        }

    /** Only registered when no ride stream is open. See [PresenceStreamPolicy]. */
    private var presenceStreamActive = false

    /** Ride ends still being saved. The service must outlive them: see [finishRideEnd]. */
    private val rideEndsInProgress = java.util.concurrent.atomic.AtomicInteger(0)
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pointWriteChain = OrderedWriteChain(serviceScope)
    private var currentState = TrackingState.IDLE
    private var currentRideId: Long? = null
    private var lastLocation: Location? = null

    private var isTimerEnabled = false
    private var timeStarted = 0L
    private var rideDuration = 0L
    private var elapsedWallClockDuration = 0L
    private var storageWarningShown = false
    private var lastGpsTimeMs = 0L
    private var lastGpsPauseTelemetryMs = 0L
    private var lastGpsResumeTelemetryMs = 0L
    private var lastLiveShareTimeMs = 0L
    private var lastLiveShareSessionId: String? = null
    private val isLiveSharePushInProgress = java.util.concurrent.atomic.AtomicBoolean(false)
    private var liveShareConsecutiveFailures = 0
    private var lastReportedZeroViewerHibernating: Boolean? = null
    private var lastLiveSharePausedState: Boolean? = null
    private var liveSharePausedAnchorLatLng: Pair<Double, Double>? = null
    private var lastLiveShareKnownLatLng: Pair<Double, Double>? = null
    private var liveSharePausedKeepaliveJob: Job? = null
    private val liveShareIntervals = mutableListOf<`in`.shvms.trackme.domain.live.LiveShareInterval>()
    private var openLiveShareIntervalStartMs: Long? = null
    private var liveShareIntervalObserverJob: Job? = null
    private var lastNotifyElapsedMs = Long.MIN_VALUE
    private var lastNotifyDistanceMeters = 0f
    private var lastNotifyState: TrackingState? = null

    // §6.1.1 #4. When the rider stopped moving, and whether this ride has already been asked about.
    // The flag is per-ride and is never persisted: a ride restored after process death has by
    // definition not been asked yet, and re-asking a rider whose phone crashed is the least of what
    // has gone wrong for them.
    private var stillnessStartedAtMillis: Long? = null
    private var forgottenRideAsked = false
    private var motionThrottleJob: Job? = null
    private var standbyTimeoutJob: Job? = null
    private var standbyStartedAtWallMs: Long? = null
    private var standbyStartedAtElapsedMs: Long? = null

    private val adaptiveAutoPauseEngine = `in`.shvms.trackme.domain.processor.AdaptiveAutoPauseEngine()
    private lateinit var motionSensorManager: MotionSensorManager
    private val trackingV2Estimator = TrackingV2Estimator()
    private val v2Session = `in`.shvms.trackme.domain.processor.TrackingV2Session()
    private var trackingAlgorithmVersion = 2
    private var lastV2DisplayPoint: TrackingV2Point? = null
    private lateinit var trackingV2StepSensor: TrackingV2StepSensor
    private var trackingV1DebugDiagnostics = TrackingV1DebugDiagnostics()
    private val dwellDetector = DwellDetector()
    private var rideStartTapElapsedMs: Long = 0L
    private var hasEmittedRideFixOutcome: Boolean = false
    private var isCurrentRideFirstRide: Boolean = false

    private fun emitRideFirstFixIfNeeded(accuracyMeters: Float) {
        if (hasEmittedRideFixOutcome) return
        hasEmittedRideFixOutcome = true
        val waitMs = (SystemClock.elapsedRealtime() - rideStartTapElapsedMs).coerceAtLeast(0L)
        AnalyticsManager.trackRideFirstFix(
            waitMillis = waitMs,
            accuracyMeters = accuracyMeters,
            isFirstRide = isCurrentRideFirstRide,
        )
    }

    private fun emitRideNoFixIfNeeded() {
        if (hasEmittedRideFixOutcome) return
        hasEmittedRideFixOutcome = true
        val waitedMs = (SystemClock.elapsedRealtime() - rideStartTapElapsedMs).coerceAtLeast(0L)
        AnalyticsManager.trackRideNoFix(
            waitedMillis = waitedMs,
            isFirstRide = isCurrentRideFirstRide,
        )
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            super.onLocationResult(result)
            val callbackLocations = result.locations.ifEmpty {
                result.lastLocation?.let(::listOf).orEmpty()
            }
            val orderedLocations = orderedDistinctLocationBatch(callbackLocations) { location ->
                LocationBatchKey(
                    elapsedRealtimeNanos = location.elapsedRealtimeNanos,
                    wallTimeMillis = location.time,
                    latitudeBits = location.latitude.toBits(),
                    longitudeBits = location.longitude.toBits(),
                )
            }
            val location = orderedLocations.lastOrNull() ?: return

            // §6.1 B1: the group push happens HERE, above every ride-state gate below.
            //
            // The whole blocker is that the existing push sits inside `if (currentState ==
            // TRACKING)`, so a member who has joined but not set off broadcasts nothing and is
            // invisible to the people they are trying to meet. Presence is orthogonal to recording,
            // so it runs before the recorder's states are consulted at all — paused at a café,
            // searching for GPS, out of storage, or not riding yet.
            pushGroupPresence(location)

            if (dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP) {
                if (!dwellDetector.isAutoTripChainingEnabled || isLiveShareBlockingDwell()) {
                    stopStandbyMode()
                    return
                }
                val speedKmh = if (location.hasSpeed()) (location.speed * 3.6f).toDouble() else 0.0
                val dwellResult = dwellDetector.evaluate(
                    lat = location.latitude,
                    lng = location.longitude,
                    speedKmh = speedKmh,
                    nowEpochMs = location.time,
                    accuracyMeters = locationAccuracyOrNull(location),
                )
                if (dwellResult.shouldStopStandby) {
                    stopStandbyMode()
                    return
                }
                if (dwellResult.shouldAutoStartNextRide) {
                    startNewAutoChainedRide(location)
                }
                return
            }

            if (trackingAlgorithmVersion == 2 && currentRideId != null &&
                (currentState == TrackingState.TRACKING || shouldEmitGpsResumeTelemetry(currentState))) {
                orderedLocations.forEachIndexed { index, fix ->
                    recordV2Location(fix, publishLiveLocation = index == orderedLocations.lastIndex)
                }
                return
            }

            // TASK-274: the shadow sees the raw stream before V1's 22 m rejection. Poor fixes are
            // evidence about degraded delivery, not automatically travelled distance. This uses
            // the same callback and request as V1, so the experiment adds no GPS wakeups.
            if (BuildConfig.DEBUG && currentRideId != null && currentState != TrackingState.PAUSED &&
                currentState != TrackingState.STORAGE_LOW
            ) {
                processTrackingV2(location)
            }

            // 1. Strict GPS Accuracy Filter: discard indoor/multipath bounce (> 22 meters inaccuracy)
            //    Applies to the RIDE only — presence uses a looser threshold above, because
            //    BALANCED_POWER_ACCURACY routinely returns 20-100m and this gate would discard
            //    nearly every presence fix.
            if (location.hasAccuracy() && location.accuracy > PresenceStreamPolicy.RIDE_MAX_ACCURACY_METERS) {
                if (BuildConfig.DEBUG && currentRideId != null) {
                    trackingV1DebugDiagnostics = trackingV1DebugDiagnostics.copy(
                        accuracyRejectedFixCount = trackingV1DebugDiagnostics.accuracyRejectedFixCount + 1,
                    )
                }
                return
            }

            if (shouldEmitGpsResumeTelemetry(currentState)) {
                updateState(TrackingState.TRACKING)
                val nowWallMs = System.currentTimeMillis()
                if (nowWallMs - lastGpsResumeTelemetryMs >= GPS_PAUSE_TELEMETRY_DEBOUNCE_MS) {
                    lastGpsResumeTelemetryMs = nowWallMs
                    AnalyticsManager.trackLocationUpdatesResumed()
                }
            }

            if (currentState == TrackingState.STORAGE_LOW) {
                return
            }

            if (currentState == TrackingState.TRACKING) {
                lastGpsTimeMs = System.currentTimeMillis()

                // 2. Compute true displacement and time delta
                var distance = 0f
                var timeDeltaMs = 0L
                val hasPreviousLocation = lastLocation != null
                lastLocation?.let { prevLocation ->
                    distance = prevLocation.distanceTo(location)
                    timeDeltaMs = location.time - prevLocation.time
                }

                // 3. Hardware IMU Sensor Fusion: Check linear accelerometer stillness
                val isHardwareStill = motionSensorManager.isDeviceStationary()
                val currentlyPaused = trackingManager.isAutoPaused.value

                val prefs = getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
                val autoPauseEnabled = TrackingAlgorithmControlPolicy.autoPauseEnabled(
                    debugModeEnabled = DebugSettings.isEnabled(prefs),
                    storedEnabled = prefs.getBoolean(DebugSettings.AUTO_PAUSE_KEY, true),
                )
                trackingManager.setAutoPauseEnabled(autoPauseEnabled)
                trackingManager.updateGpsAccuracy(locationAccuracyOrNull(location))
                val currentPersona = trackingManager.selectedPersona.value
                val thresholds = adaptiveAutoPauseEngine.getThresholdsForPersona(currentPersona)

                val rawSpeed = if (location.hasSpeed()) location.speed else 0f
                val isStationaryDrift = rawSpeed < 0.6f && distance < 2.5f

                val isPointPaused: Boolean
                val effectiveSpeed: Float

                if (autoPauseEnabled) {
                    effectiveSpeed = if (isHardwareStill || isStationaryDrift) 0f else rawSpeed
                    isPointPaused = if (isHardwareStill || isStationaryDrift) {
                        true
                    } else {
                        adaptiveAutoPauseEngine.evaluateAutoPause(effectiveSpeed, currentlyPaused, location.time, currentPersona)
                    }
                } else {
                    effectiveSpeed = if (isStationaryDrift) 0f else rawSpeed
                    isPointPaused = false
                }

                // §6.1.1 #4. Deliberately derived from the raw stillness signal rather than from
                // `isPointPaused`: auto-pause can be switched off, and a rider who turned it off is
                // if anything *more* likely to end up with a ride running in a pocket, because
                updateStillness(isHardwareStill || isStationaryDrift, location.time)

                if (isLiveShareBlockingDwell()) {
                    if (dwellDetector.state != DwellState.ACTIVE_TRACKING) {
                        dwellDetector.reset()
                    }
                } else {
                    val dwellResult = dwellDetector.evaluate(
                        lat = location.latitude,
                        lng = location.longitude,
                        speedKmh = (effectiveSpeed * 3.6f).toDouble(),
                        nowEpochMs = location.time,
                        accuracyMeters = locationAccuracyOrNull(location),
                    )
                    if (dwellResult.shouldAutoEndRide) {
                        handleAutoEndRide(dwellResult, location)
                        return
                    }
                }

                trackingManager.updateSpeed(effectiveSpeed)
                trackingManager.setAutoPaused(isPointPaused)
                if (autoPauseEnabled) {
                    trackingManager.setInferredActivityType(adaptiveAutoPauseEngine.updateActivityProfile(effectiveSpeed))
                }

                val latLng = LatLng(location.latitude, location.longitude)
                trackingManager.addPathPoint(latLng)
                emitRideFirstFixIfNeeded(if (location.hasAccuracy()) location.accuracy else -1f)

                val admitsDistance = !isPointPaused && distance >= 1.5f && effectiveSpeed > 0.3f
                if (BuildConfig.DEBUG) {
                    if (isPointPaused) {
                        trackingV1DebugDiagnostics = when {
                            isHardwareStill -> trackingV1DebugDiagnostics.copy(
                                hardwareStillPausedFixCount = trackingV1DebugDiagnostics.hardwareStillPausedFixCount + 1,
                            )
                            isStationaryDrift -> trackingV1DebugDiagnostics.copy(
                                stationaryDriftPausedFixCount = trackingV1DebugDiagnostics.stationaryDriftPausedFixCount + 1,
                            )
                            else -> trackingV1DebugDiagnostics.copy(
                                adaptivePausedFixCount = trackingV1DebugDiagnostics.adaptivePausedFixCount + 1,
                            )
                        }
                    }
                    if (hasPreviousLocation) {
                        val observed = trackingV1DebugDiagnostics.copy(
                            observedSegmentDistanceMeters =
                                trackingV1DebugDiagnostics.observedSegmentDistanceMeters + distance,
                        )
                        trackingV1DebugDiagnostics = when {
                            admitsDistance -> observed.copy(
                                admittedSegmentCount = observed.admittedSegmentCount + 1,
                                admittedDistanceMeters = observed.admittedDistanceMeters + distance,
                            )
                            isPointPaused -> observed.copy(
                                pausedRejectedSegmentCount = observed.pausedRejectedSegmentCount + 1,
                                pausedRejectedDistanceMeters = observed.pausedRejectedDistanceMeters + distance,
                            )
                            distance < 1.5f -> observed.copy(
                                shortRejectedSegmentCount = observed.shortRejectedSegmentCount + 1,
                                shortRejectedDistanceMeters = observed.shortRejectedDistanceMeters + distance,
                            )
                            else -> observed.copy(
                                speedRejectedSegmentCount = observed.speedRejectedSegmentCount + 1,
                                speedRejectedDistanceMeters = observed.speedRejectedDistanceMeters + distance,
                            )
                        }
                    }
                }
                if (admitsDistance) {
                    trackingManager.addDistance(distance)
                }
                lastLocation = location

                currentRideId?.let { rideId ->
                    if (StorageHealthMonitor.isLowStorage(this@TrackingService)) {
                        enterStorageLowState()
                        return@let
                    }
                    pointWriteChain.enqueue {
                        try {
                            rideDao.insertGPSPoint(
                                GPSPointEntity(
                                    rideId = rideId,
                                    latitude = location.latitude,
                                    longitude = location.longitude,
                                    altitude = location.altitude,
                                    accuracy = location.accuracy,
                                    speed = effectiveSpeed,
                                    timestamp = location.time,
                                    isPaused = isPointPaused,
                                    pauseOrigin = if (isPointPaused) PauseOrigin.AUTO else null,
                                )
                            )
                            // SCOPE_1.7.3 §2(a): the 8,000-point warning and the 9,000-point
                            // auto-split are GONE. They defended Firestore's 1 MiB per-document
                            // limit from during the ride, which was the wrong place by a wide
                            // margin — nothing about 9,000 points is expensive while riding, and
                            // SQLite is untroubled by it. Chunked upload removes that ceiling
                            // entirely and permanently, so the split had nothing left to defend
                            // and was deleted rather than retuned.
                        } catch (_: SQLiteException) {
                            withContext(Dispatchers.Main.immediate) {
                                enterStorageLowState()
                            }
                        }
                    }
                }
                
                val liveSharePaused = isPointPaused ||
                    currentState == TrackingState.PAUSED ||
                    currentState == TrackingState.STORAGE_LOW
                val liveSharePauseReason = when {
                    currentState == TrackingState.PAUSED || currentState == TrackingState.STORAGE_LOW -> "manual"
                    isPointPaused -> "auto"
                    else -> null
                }
                maybePushLiveShareLocation(
                    location = location,
                    speedKmh = if (location.hasSpeed()) (location.speed * 3.6f).coerceAtLeast(0f) else null,
                    isPaused = liveSharePaused,
                    pauseReason = liveSharePauseReason,
                )
            }
        }
    }

    private fun startTrackingV2Shadow() {
        trackingV2StepSensor.stop()
        trackingV2StepSensor.reset()
        trackingV2Estimator.reset(trackingManager.selectedPersona.value)
        v2Session.reset(trackingManager.selectedPersona.value,
            distance = trackingManager.totalDistance.value.toDouble(), duration = rideDuration,
            peak = restoredV2Peak)
        trackingV1DebugDiagnostics = TrackingV1DebugDiagnostics()
        trackingManager.resetTrackingV2()
        if (trackingManager.selectedPersona.value == `in`.shvms.trackme.domain.model.RidePersona.WALK ||
            trackingManager.selectedPersona.value == `in`.shvms.trackme.domain.model.RidePersona.RUN
        ) {
            trackingV2StepSensor.start()
        }
    }

    private fun processTrackingV2(location: Location, autoPauseEnabled: Boolean = true): TrackingV2Snapshot {
        val nowElapsed = SystemClock.elapsedRealtime()
        val persona = trackingManager.selectedPersona.value
        if (persona == `in`.shvms.trackme.domain.model.RidePersona.WALK ||
            persona == `in`.shvms.trackme.domain.model.RidePersona.RUN
        ) {
            // The debug primer may grant ACTIVITY_RECOGNITION after the ride has already begun.
            // Retrying is cheap (`start` is idempotent) and lets the next fix pick up the sensor.
            trackingV2StepSensor.start()
        }
        val fixElapsed = (location.elapsedRealtimeNanos / 1_000_000L)
            .takeIf { it > 0L }
            ?: nowElapsed
        val steps = trackingV2StepSensor.snapshot(nowElapsed)
        val speed = location.speed.takeIf { location.hasSpeed() && it.isFinite() && it >= 0f }
        val speedAccuracy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            location.hasSpeedAccuracy()
        ) {
            location.speedAccuracyMetersPerSecond
        } else {
            null
        }
        val sample =
            TrackingV2Sample(
                latitude = location.latitude,
                longitude = location.longitude,
                horizontalAccuracyMeters = location.accuracy
                    .takeIf { location.hasAccuracy() && it.isFinite() && it > 0f }
                    ?: UNKNOWN_ACCURACY_METERS,
                elapsedRealtimeMillis = fixElapsed,
                gpsSpeedMetersPerSecond = speed,
                gpsSpeedAccuracyMetersPerSecond = speedAccuracy,
                motionEnergyMetersPerSecondSquared = motionSensorManager.currentMotionEnergy(),
                motionSampleAgeMillis = motionSensorManager.motionSampleAgeMillis(nowElapsed),
                cumulativeStepCount = steps.cumulativeSteps,
                stepAgeMillis = steps.lastStepAgeMillis,
                stepCadenceHz = steps.cadenceHz,
                persona = persona,
                powerMode = trackingV2PowerMode(),
            )
        val snapshot = if (trackingAlgorithmVersion == 2) v2Session.add(sample, autoPauseEnabled)
            else trackingV2Estimator.add(sample)
        // No production UI subscribes to the old comparison state.
        return snapshot
    }

    private var restoredV2Peak = 0.0

    private fun recordV2Location(location: Location, publishLiveLocation: Boolean) {
        val rideId = currentRideId ?: return
        if (StorageHealthMonitor.isLowStorage(this)) { enterStorageLowState(); return }
        val prefs = getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
        val autoPauseEnabled = TrackingAlgorithmControlPolicy.autoPauseEnabled(
            DebugSettings.isEnabled(prefs), prefs.getBoolean(DebugSettings.AUTO_PAUSE_KEY, true))
        trackingManager.setAutoPauseEnabled(autoPauseEnabled)
        trackingManager.updateGpsAccuracy(locationAccuracyOrNull(location))
        val prior = v2Session.snapshot
        val snapshot = processTrackingV2(location, autoPauseEnabled)
        lastGpsTimeMs = System.currentTimeMillis()
        if (shouldEmitGpsResumeTelemetry(currentState)) {
            updateState(TrackingState.TRACKING)
            val nowWallMs = System.currentTimeMillis()
            if (nowWallMs - lastGpsResumeTelemetryMs >= GPS_PAUSE_TELEMETRY_DEBOUNCE_MS) {
                lastGpsResumeTelemetryMs = nowWallMs
                AnalyticsManager.trackLocationUpdatesResumed()
            }
        }
        if (snapshot.rejectedOutlierCount != prior.rejectedOutlierCount) return
        emitRideFirstFixIfNeeded(if (location.hasAccuracy()) location.accuracy else -1f)
        val stationary = snapshot.movementState ==
            `in`.shvms.trackme.domain.processor.TrackingV2MovementState.STATIONARY
        trackingManager.setAutoPaused(v2Session.isAutoPaused)
        trackingManager.updateSpeed(snapshot.currentSpeedMetersPerSecond)
        trackingManager.addDistance(v2Session.distanceMeters.toFloat() - trackingManager.totalDistance.value)
        rideDuration = v2Session.movingDurationMillis
        trackingManager.updateDuration(rideDuration)
        val displayPoint = snapshot.routeSegments.lastOrNull()?.lastOrNull()
            ?.also { lastV2DisplayPoint = it }
            ?: lastV2DisplayPoint
            ?: TrackingV2Point(location.latitude, location.longitude).also { lastV2DisplayPoint = it }
        val displayLatLng = LatLng(displayPoint.latitude, displayPoint.longitude)
        if (trackingManager.lastPathPoint() != displayLatLng) {
            trackingManager.addPathPoint(displayLatLng)
        }
        updateStillness(stationary, location.time)

        if (isLiveShareBlockingDwell()) {
            if (dwellDetector.state != DwellState.ACTIVE_TRACKING) {
                dwellDetector.reset()
            }
        } else {
            val v2SpeedKmh = if (location.hasSpeed()) (location.speed * 3.6f).toDouble() else (snapshot.currentSpeedMetersPerSecond * 3.6)
            val dwellResult = dwellDetector.evaluate(
                lat = location.latitude,
                lng = location.longitude,
                speedKmh = v2SpeedKmh,
                nowEpochMs = location.time,
                accuracyMeters = locationAccuracyOrNull(location),
            )
            if (dwellResult.shouldAutoEndRide) {
                handleAutoEndRide(dwellResult, location)
                return
            }
        }

        lastLocation = location
        val total = v2Session.distanceMeters
        val duration = v2Session.movingDurationMillis
        val peak = v2Session.maxSpeedMps.toFloat()
        val point = GPSPointEntity(rideId = rideId, latitude = location.latitude,
            longitude = location.longitude, altitude = location.altitude, accuracy = location.accuracy,
            speed = snapshot.currentSpeedMetersPerSecond, timestamp = location.time,
            isPaused = v2Session.isAutoPaused,
            pauseOrigin = if (v2Session.isAutoPaused) PauseOrigin.AUTO else null,
            cumulativeDistanceMeters = total,
            displayLatitude = displayPoint.latitude,
            displayLongitude = displayPoint.longitude)
        pointWriteChain.enqueue {
            try {
                (application as TrackMeApp).database.withTransaction {
                    rideDao.insertGPSPoint(point)
                    val ride = rideDao.getRideFlow(rideId).first() ?: return@withTransaction
                    rideDao.updateRide(ride.copy(
                        dashboardActiveDurationMillis = duration,
                        postRideCalculation = `in`.shvms.trackme.data.local.entity.PostRideCalculation(
                            maxSpeed = peak, distance = total,
                            avgSpeed = if (duration > 0) (total / (duration / 1000.0)).toFloat() else 0f,
                            pauseDuration = (location.time - ride.startTime - duration).coerceAtLeast(0))))
                }
            } catch (_: SQLiteException) {
                withContext(Dispatchers.Main.immediate) { enterStorageLowState() }
            }
        }
        if (publishLiveLocation) {
            maybePushLiveShareLocation(
                location = location,
                speedKmh = (snapshot.currentSpeedMetersPerSecond * 3.6f).coerceAtLeast(0f),
                isPaused = v2Session.isAutoPaused,
                pauseReason = if (v2Session.isAutoPaused) "auto" else null,
                anchorLat = displayPoint.latitude,
                anchorLon = displayPoint.longitude,
            )
        }
    }

    private fun maybePushLiveShareLocation(
        location: Location,
        speedKmh: Float?,
        isPaused: Boolean = false,
        pauseReason: String? = null,
        anchorLat: Double? = null,
        anchorLon: Double? = null,
    ) {
        pushLiveShareSnapshot(
            sampledAtMs = location.time,
            lat = anchorLat ?: location.latitude,
            lon = anchorLon ?: location.longitude,
            speedKmh = if (isPaused) 0f else speedKmh,
            heading = if (!isPaused && location.hasBearing()) location.bearing else null,
            isPaused = isPaused,
            pauseReason = pauseReason,
            anchorLat = anchorLat,
            anchorLon = anchorLon,
        )
    }

    private fun pushLiveShareSnapshot(
        sampledAtMs: Long? = null,
        lat: Double,
        lon: Double,
        speedKmh: Float?,
        heading: Float?,
        isPaused: Boolean,
        pauseReason: String?,
        anchorLat: Double? = null,
        anchorLon: Double? = null,
        forceImmediate: Boolean = false,
    ) {
        val liveShareState = liveShareManager.state.value
        if (liveShareState.status != LiveShareStatus.ACTIVE) {
            liveSharePausedKeepaliveJob?.cancel()
            liveSharePausedKeepaliveJob = null
            return
        }

        if (liveShareState.sessionId != lastLiveShareSessionId) {
            lastLiveShareSessionId = liveShareState.sessionId
            lastLiveShareTimeMs = 0L
            liveShareConsecutiveFailures = 0
            lastReportedZeroViewerHibernating = null
            lastLiveSharePausedState = null
            liveSharePausedAnchorLatLng = null
            lastLiveShareKnownLatLng = null
            liveSharePausedKeepaliveJob?.cancel()
            liveSharePausedKeepaliveJob = null
            isLiveSharePushInProgress.set(false)
        }

        val targetCoords: Pair<Double, Double> = if (isPaused) {
            val anchor = liveSharePausedAnchorLatLng
                ?: (if (anchorLat != null && anchorLon != null) (anchorLat to anchorLon) else null)
                ?: lastLiveShareKnownLatLng
                ?: (lat to lon)
            liveSharePausedAnchorLatLng = anchor
            anchor
        } else {
            liveSharePausedAnchorLatLng = null
            (lat to lon).also { lastLiveShareKnownLatLng = it }
        }

        if (isPaused) {
            startPausedKeepaliveLoop(pauseReason)
        } else {
            liveSharePausedKeepaliveJob?.cancel()
            liveSharePausedKeepaliveJob = null
        }

        val manager = getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
        val batteryLevel = manager?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 100
        val isPowerSave = (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
        val effectivePowerSave = LiveShareManager.isEffectivePowerSave(isPowerSave, batteryLevel)

        val prefs = getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
        val freqSec = prefs.getInt("live_share_frequency_sec", 15)
        val configuredIntervalMs = freqSec * 1000L
        val now = System.currentTimeMillis()
        val liveRideState = (application as? TrackMeApp)?.liveRideManager?.state?.value
        val hasJoinedRiders = liveRideState?.isActive == true &&
            (liveRideState.syncRiders || liveShareState.liveRideSyncRiders == true || (liveRideState.ridersCount ?: 1) > 1)
        val effectiveViewersForCadence = LiveShareManager.resolveEffectiveViewerCount(
            activeViewers = liveShareState.activeViewers,
            hasJoinedRiders = hasJoinedRiders,
        )
        val hibernation = LiveShareManager.evaluateZeroViewerHibernation(
            activeViewers = effectiveViewersForCadence,
            zeroViewersSinceEpochMs = if (hasJoinedRiders) null else (liveShareState.zeroViewersSinceEpochMs ?: liveShareState.startedAt?.toEpochMilli()),
            nowEpochMs = now,
            configuredIntervalMs = configuredIntervalMs,
            isPowerSaveOrLowBattery = effectivePowerSave,
        )
        // TASK-426 / TASK-467: with `rx_live_idle_cadence` on, a fresh confirmed zero held through the
        // grace period slows uploads to a minute — except when another rider has joined the Live ride.
        val presenceIdle = !hasJoinedRiders && LivePresence.isIdle(
            enabled = (application as? TrackMeApp)?.featureFlagsManager
                ?.isEnabled(`in`.shvms.trackme.data.remote.FeatureFlag.RX_LIVE_IDLE_CADENCE) == true,
            track = liveShareManager.presenceTrack(liveShareState.sessionId),
            nowElapsedMs = SystemClock.elapsedRealtime(),
        )
        val pushIntervalMs = LivePresence.intervalMs(hibernation.effectiveIntervalMs, presenceIdle)
        if (liveShareState.isZeroViewerHibernating != hibernation.isHibernating ||
            liveShareState.zeroViewersSinceEpochMs != hibernation.zeroViewersSinceEpochMs
        ) {
            liveShareState.sessionId?.let { activeId ->
                liveShareManager.syncZeroViewerHibernation(
                    sessionId = activeId,
                    isHibernating = hibernation.isHibernating,
                    zeroViewersSinceEpochMs = hibernation.zeroViewersSinceEpochMs,
                )
            }
        }
        if (hibernation.isHibernating && lastReportedZeroViewerHibernating != true) {
            lastReportedZeroViewerHibernating = true
            liveShareState.sessionId?.let { activeId ->
                AnalyticsManager.trackLiveShareZeroViewerHibernation(
                    sessionId = activeId,
                    isHibernating = true,
                    idleSeconds = hibernation.idleDurationMs / 1000L,
                    // TASK-426: the interval uploads actually use, idle minute included.
                    intervalSeconds = pushIntervalMs / 1000L,
                )
            }
        } else if (!hibernation.isHibernating && lastReportedZeroViewerHibernating == true) {
            lastReportedZeroViewerHibernating = false
            liveShareState.sessionId?.let { activeId ->
                AnalyticsManager.trackLiveShareZeroViewerHibernation(
                    sessionId = activeId,
                    isHibernating = false,
                    idleSeconds = 0L,
                    intervalSeconds = pushIntervalMs / 1000L,
                )
            }
        }
        val maxPushDelayMs = maxOf(
            15_000L,
            pushIntervalMs + if (hibernation.isHibernating || presenceIdle) 15_000L else 0L
        )
        val baseRequiredDelayMs = LiveShareManager.computePushBackoffDelay(
            consecutiveFailures = liveShareConsecutiveFailures,
            baseIntervalMs = pushIntervalMs,
            maxIntervalMs = maxPushDelayMs,
        )
        val requiredDelayMs = if (isPaused) maxOf(baseRequiredDelayMs, 45_000L) else baseRequiredDelayMs
        val pauseTransition = lastLiveSharePausedState != null && lastLiveSharePausedState != isPaused

        if (!forceImmediate && !pauseTransition && now - lastLiveShareTimeMs < requiredDelayMs) return
        if (!isLiveSharePushInProgress.compareAndSet(false, true)) return

        lastLiveShareTimeMs = now
        lastLiveSharePausedState = isPaused

        serviceScope.launch {
            try {
                val res = liveShareManager.pushLocation(
                    sampledAtMs = sampledAtMs,
                    lat = targetCoords.first,
                    lon = targetCoords.second,
                    batteryLevel = batteryLevel,
                    speed = if (isPaused) 0f else speedKmh,
                    heading = if (isPaused) null else heading,
                    powerSaveMode = effectivePowerSave,
                    isPaused = isPaused,
                    pauseReason = if (isPaused) pauseReason else null,
                )
                if (res.isSuccess) {
                    liveShareConsecutiveFailures = 0
                } else {
                    liveShareConsecutiveFailures++
                }
            } catch (_: Exception) {
                liveShareConsecutiveFailures++
            } finally {
                isLiveSharePushInProgress.set(false)
            }
        }
    }

    private fun startPausedKeepaliveLoop(initialReason: String?) {
        if (liveSharePausedKeepaliveJob?.isActive == true) return
        liveSharePausedKeepaliveJob = serviceScope.launch {
            while (isActive) {
                delay(45_000L)
                withContext(Dispatchers.Main.immediate) {
                    if (liveShareManager.state.value.status != LiveShareStatus.ACTIVE) {
                        liveSharePausedKeepaliveJob?.cancel()
                        liveSharePausedKeepaliveJob = null
                        return@withContext
                    }
                    val manuallyPaused = currentState == TrackingState.PAUSED || currentState == TrackingState.STORAGE_LOW
                    val autoPaused = currentState == TrackingState.TRACKING && trackingManager.isAutoPaused.value
                    if (!manuallyPaused && !autoPaused) {
                        liveSharePausedKeepaliveJob?.cancel()
                        liveSharePausedKeepaliveJob = null
                        return@withContext
                    }
                    val anchor = liveSharePausedAnchorLatLng ?: lastLiveShareKnownLatLng ?: return@withContext
                    val reason = if (manuallyPaused) "manual" else (initialReason ?: "auto")
                    pushLiveShareSnapshot(
                        lat = anchor.first,
                        lon = anchor.second,
                        speedKmh = 0f,
                        heading = null,
                        isPaused = true,
                        pauseReason = reason,
                    )
                }
            }
        }
    }

    private fun pushManualPauseLiveShareIfActive() {
        val anchor = liveSharePausedAnchorLatLng
            ?: lastLiveShareKnownLatLng
            ?: lastV2DisplayPoint?.let { it.latitude to it.longitude }
            ?: lastLocation?.let { it.latitude to it.longitude }
        anchor?.let {
            pushLiveShareSnapshot(
                lat = it.first,
                lon = it.second,
                speedKmh = 0f,
                heading = null,
                isPaused = true,
                pauseReason = "manual",
                anchorLat = it.first,
                anchorLon = it.second,
                forceImmediate = true,
            )
        }
    }

    private fun clearLiveSharePauseTracking() {
        liveSharePausedKeepaliveJob?.cancel()
        liveSharePausedKeepaliveJob = null
        liveSharePausedAnchorLatLng = null
        lastLiveShareKnownLatLng = null
        lastLiveSharePausedState = null
    }

    private fun trackingV2PowerMode(): TrackingV2PowerMode {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!powerManager.isPowerSaveMode) return TrackingV2PowerMode.NORMAL
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return TrackingV2PowerMode.BATTERY_SAVER
        }
        return when (powerManager.locationPowerSaveMode) {
            PowerManager.LOCATION_MODE_FOREGROUND_ONLY -> TrackingV2PowerMode.FOREGROUND_ONLY
            PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF ->
                TrackingV2PowerMode.GPS_DISABLED_WHEN_SCREEN_OFF
            PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF ->
                TrackingV2PowerMode.ALL_LOCATION_DISABLED
            else -> TrackingV2PowerMode.BATTERY_SAVER
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        locationHelper = LocationHelper(this)
        motionSensorManager = MotionSensorManager(this)
        trackingV2StepSensor = TrackingV2StepSensor(this)
        val app = application as TrackMeApp
        rideDao = app.database.rideDao()
        trackingManager = app.trackingManager
        liveShareManager = app.liveShareManager
        groupSessionManager = app.groupSessionManager
        observeLiveShareIntervals()

        dwellDetector.isAutoTripChainingEnabled = app.preferencesManager.autoTripChainingEnabled.value
        dwellDetector.autoCompleteEnabledOverride = app.preferencesManager.autoCompleteRideEnabled.value
        dwellDetector.standbyAutoStartEnabledOverride = app.preferencesManager.standbyAutoStartEnabled.value
        dwellDetector.autoEndDwellMinutes = app.preferencesManager.autoEndDwellMinutes.value
        dwellDetector.isAutoEndCropDwellEnabled = app.preferencesManager.autoEndCropDwellEnabled.value
        dwellDetector.isWalkDepartureEnabled =
            app.featureFlagsManager.isEnabled(`in`.shvms.trackme.data.remote.FeatureFlag.RX_WALK_DEPARTURE)
        dwellDetector.isFootPersona =
            trackingManager.selectedPersona.value == `in`.shvms.trackme.domain.model.RidePersona.RUN ||
                trackingManager.selectedPersona.value == `in`.shvms.trackme.domain.model.RidePersona.WALK

        serviceScope.launch {
            app.featureFlagsManager.flags.collect { flags ->
                dwellDetector.isWalkDepartureEnabled =
                    flags[`in`.shvms.trackme.data.remote.FeatureFlag.RX_WALK_DEPARTURE] == true
            }
        }
        serviceScope.launch {
            trackingManager.selectedPersona.collect { persona ->
                dwellDetector.isFootPersona =
                    persona == `in`.shvms.trackme.domain.model.RidePersona.RUN ||
                        persona == `in`.shvms.trackme.domain.model.RidePersona.WALK
            }
        }
        serviceScope.launch {
            app.preferencesManager.autoCompleteRideEnabled.collect { enabled ->
                dwellDetector.autoCompleteEnabledOverride = enabled
            }
        }
        serviceScope.launch {
            app.preferencesManager.standbyAutoStartEnabled.collect { enabled ->
                withContext(Dispatchers.Main.immediate) {
                    dwellDetector.standbyAutoStartEnabledOverride = enabled
                    if (!enabled &&
                        (dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP ||
                            trackingManager.isStandbyActive.value)
                    ) {
                        stopStandbyMode()
                    }
                }
            }
        }

        serviceScope.launch {
            app.preferencesManager.autoTripChainingEnabled.collect { enabled ->
                withContext(Dispatchers.Main.immediate) {
                    dwellDetector.isAutoTripChainingEnabled = enabled
                    if (!enabled &&
                        (dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP ||
                            trackingManager.isStandbyActive.value)
                    ) {
                        stopStandbyMode()
                    }
                }
            }
        }
        serviceScope.launch {
            liveShareManager.state.collect { lsState ->
                if (lsState.status == LiveShareStatus.ACTIVE || lsState.status == LiveShareStatus.STARTING) {
                    withContext(Dispatchers.Main.immediate) {
                        if (currentRideId != null && dwellDetector.state != DwellState.ACTIVE_TRACKING) {
                            dwellDetector.reset()
                        }
                        if (currentRideId == null &&
                            (dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP ||
                                trackingManager.isStandbyActive.value)
                        ) {
                            stopStandbyMode()
                        }
                    }
                }
            }
        }
        serviceScope.launch {
            app.preferencesManager.autoEndDwellMinutes.collect {
                dwellDetector.autoEndDwellMinutes = it
            }
        }
        serviceScope.launch {
            app.preferencesManager.autoEndCropDwellEnabled.collect {
                dwellDetector.isAutoEndCropDwellEnabled = it
            }
        }
    }

    private fun observeLiveShareIntervals() {
        liveShareIntervalObserverJob?.cancel()
        liveShareIntervalObserverJob = serviceScope.launch {
            liveShareManager.state.collect { state ->
                if (currentRideId == null && !hasPersistedActiveSession()) return@collect
                val now = System.currentTimeMillis()
                if (state.status == LiveShareStatus.ACTIVE) {
                    if (openLiveShareIntervalStartMs == null) {
                        openLiveShareIntervalStartMs = now
                        persistLiveShareIntervals()
                    }
                } else {
                    val started = openLiveShareIntervalStartMs
                    if (started != null) {
                        if (now > started) {
                            liveShareIntervals.add(
                                `in`.shvms.trackme.domain.live.LiveShareInterval(started, now)
                            )
                        }
                        openLiveShareIntervalStartMs = null
                        persistLiveShareIntervals()
                    }
                }
            }
        }
    }

    private fun resetLiveShareIntervalsForNewRide(rideStartTime: Long) {
        liveShareIntervals.clear()
        openLiveShareIntervalStartMs = if (liveShareManager.state.value.status == LiveShareStatus.ACTIVE) {
            rideStartTime
        } else {
            null
        }
        persistLiveShareIntervals()
    }

    private fun restoreLiveShareIntervals() {
        val prefs = getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)
        liveShareIntervals.clear()
        liveShareIntervals.addAll(
            `in`.shvms.trackme.domain.live.LiveShareIntervals.parse(
                prefs.getString(ACTIVE_LIVE_SHARE_INTERVALS_KEY, null)
            )
        )
        val openStart = prefs.getLong(ACTIVE_LIVE_SHARE_OPEN_START_KEY, -1L)
        openLiveShareIntervalStartMs = openStart.takeIf { it > 0L }
            ?: if (liveShareManager.state.value.status == LiveShareStatus.ACTIVE) {
                System.currentTimeMillis()
            } else {
                null
            }
    }

    private fun snapshotAndClearLiveShareIntervals(now: Long): List<`in`.shvms.trackme.domain.live.LiveShareInterval> {
        val openStart = openLiveShareIntervalStartMs
        if (openStart != null && now > openStart) {
            liveShareIntervals.add(`in`.shvms.trackme.domain.live.LiveShareInterval(openStart, now))
        }
        val snapshot = `in`.shvms.trackme.domain.live.LiveShareIntervals.normalize(liveShareIntervals)
        liveShareIntervals.clear()
        openLiveShareIntervalStartMs = null
        getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(ACTIVE_LIVE_SHARE_INTERVALS_KEY)
            .remove(ACTIVE_LIVE_SHARE_OPEN_START_KEY)
            .apply()
        return snapshot
    }

    private fun persistLiveShareIntervals() {
        val json = `in`.shvms.trackme.domain.live.LiveShareIntervals.serialize(liveShareIntervals)
        val openStart = openLiveShareIntervalStartMs ?: -1L
        getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(ACTIVE_LIVE_SHARE_INTERVALS_KEY, json)
            .putLong(ACTIVE_LIVE_SHARE_OPEN_START_KEY, openStart)
            .apply()
    }

    override fun onDestroy() {
        isRunning = false
        clearLiveSharePauseTracking()
        standbyTimeoutJob?.cancel()
        standbyTimeoutJob = null
        trackingManager.setStandbyActive(false)
        dwellDetector.reset()
        trackingV2StepSensor.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_OR_RESUME_SERVICE -> {
                if (currentState == TrackingState.IDLE) {
                    startForegroundService()
                } else {
                    resumeTracking()
                }
            }
            ACTION_START_GROUP_PRESENCE -> startGroupPresence()
            ACTION_STOP_GROUP_PRESENCE -> stopGroupPresence()
            ACTION_PAUSE_SERVICE -> pauseTracking()
            ACTION_STOP_STANDBY -> {
                stopStandbyMode()
                cancelReadyForNextTripNotification()
                if (currentRideId == null &&
                    currentState == TrackingState.IDLE &&
                    PresenceStreamPolicy.canStopService(currentState, presenceMode)
                ) {
                    stopServiceIfUnused()
                }
            }
            ACTION_STOP_SERVICE -> {
                dwellDetector.reset()
                stopTracking()
            }
            ACTION_DISCARD_NEAR_EMPTY_RIDE -> {
                dwellDetector.reset()
                stopTracking(discardNearEmptyRide = true)
            }
            ACTION_DISCARD_AND_ARM_STANDBY -> {
                discardNearEmptyRideAndArmStandby()
            }
            ACTION_ARM_STANDBY_FROM_HOME -> {
                armStandbyFromHome()
            }
            // §6.1.1 #4 / TASK-372. "Finish ride" is routed through the ordinary stop path rather than a
            // private one, cropping trailing stationary points since stillnessStartedAt when Hands-Free
            // Auto-Stop is OFF so forgotten indoor rides don't save hours of 0 km/h time.
            ForgottenRideNotifier.ACTION_FINISH_RIDE -> {
                val pruneCutoff = if (!dwellDetector.isAutoTripChainingEnabled) stillnessStartedAtMillis else null
                dwellDetector.reset()
                ForgottenRideNotifier.cancel(this)
                stopTracking(pruneAfterTimestampEpochMs = pruneCutoff)
            }
            // "Keep recording" only dismisses. The once-per-ride flag was already set when the
            // question was asked, so there is no state to change — answering "yes I am still here"
            // and answering nothing must lead to the same place.
            ForgottenRideNotifier.ACTION_KEEP_RECORDING -> ForgottenRideNotifier.cancel(this)
            null -> {
                // START_STICKY recreates the service with a null intent after process death.
                // Only restore a session that was explicitly marked active by the service.
                if (hasPersistedActiveSession() && currentState == TrackingState.IDLE) {
                    startForegroundService()
                } else if (groupSessionManager.state.value.isActive && !presenceMode) {
                    // B6: a group session restored by TrackMeApp after process death needs its
                    // presence back, and there is no ride to restore.
                    startGroupPresence()
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundService() {
        lastGpsPauseTelemetryMs = 0L
        standbyTimeoutJob?.cancel()
        standbyTimeoutJob = null
        standbyStartedAtWallMs = null
        standbyStartedAtElapsedMs = null
        dwellDetector.reset()
        trackingManager.setStandbyActive(false)
        trackingManager.setCurrentRideAutoStarted(false)
        cancelReadyForNextTripNotification()
        try {
            createNotificationChannels()
        wireGroupAlerts()
            startForeground(
                NOTIFICATION_ID,
                getNotification(
                    durationMillis = rideDuration,
                    distanceMeters = trackingManager.totalDistance.value,
                    speedMps = trackingManager.currentSpeed.value,
                    state = currentState
                )
            )
        } catch (e: Exception) {
            handleForegroundStartFailure(e)
            return
        }

        if (StorageHealthMonitor.isLowStorage(this)) {
            enterStorageLowState()
            return
        }

        updateState(TrackingState.TRACKING)
        lastGpsTimeMs = System.currentTimeMillis()
        motionSensorManager.startListening()
        // The ride is about to open its own high-accuracy stream; drop the presence one so the two
        // are never registered at once (§4.6, "no second location subscription").
        presenceStreamActive = false
        
        serviceScope.launch {
            try {
                val restoredRide = restorePersistedRide()
                if (!restoredRide) {
                    if (liveShareManager.abandonRestoredRideTiedShare(
                            reason = "Previous ride did not resume before starting a new ride.",
                        ) && groupSessionManager.state.value.isLeader &&
                        !groupSessionManager.state.value.liveSessionId.isNullOrBlank()
                    ) {
                        groupSessionManager.clearPairedSessionLocally(reason = "leader_ended")
                    }
                    rideStartTapElapsedMs = SystemClock.elapsedRealtime()
                    hasEmittedRideFixOutcome = false
                    isCurrentRideFirstRide = !rideDao.hasCompletedRealRide()
                    trackingAlgorithmVersion = 2
                    restoredV2Peak = 0.0
                    lastV2DisplayPoint = null
                    rideDuration = 0L
                    elapsedWallClockDuration = 0L
                    trackingManager.updateDuration(0L)
                    trackingManager.updateElapsedDuration(0L)
                    val startTime = System.currentTimeMillis()
                    // TASK-232: was a group live when this ride began? A marker and a count,
                    // never a group id and never a name -- see RideEntity's note. The roster may
                    // not have synced yet at start, so an empty one stores no count rather than a
                    // zero, and finalisation below fills it in if the session is still live.
                    val groupAtStart = groupSessionManager.state.value
                    val rideId = rideDao.insertRide(
                        RideEntity(
                            startTime = startTime,
                            title = RideUtils.getDefaultTitle(startTime, trackingManager.selectedPersona.value),
                            persona = trackingManager.selectedPersona.value.name,
                            startZoneId = java.time.ZoneId.systemDefault().id,
                            trackingAlgorithmVersion = 2,
                            wasGroupRide = groupAtStart.isActive,
                            groupRiderCount = groupAtStart.roster.size.takeIf {
                                groupAtStart.isActive && it > 0
                            },
                        )
                    )
                    currentRideId = rideId
                    activeRideId = rideId
                    trackingManager.updateRideStartTime(startTime)
                    val ridePrefs = getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
                    trackingManager.setAutoPauseEnabled(
                        TrackingAlgorithmControlPolicy.autoPauseEnabled(
                            debugModeEnabled = DebugSettings.isEnabled(ridePrefs),
                            storedEnabled = ridePrefs.getBoolean(DebugSettings.AUTO_PAUSE_KEY, true),
                        )
                    )
                    (application as TrackMeApp).preferencesManager.setLastStartedPersona(
                        trackingManager.selectedPersona.value
                    )
                    setPersistedActiveSession(true)
                    setPersistedPausedSession(false)

                    `in`.shvms.trackme.analytics.AnalyticsManager.trackRideStarted(
                        rideId = rideId.toString()
                    )
                    resetLiveShareIntervalsForNewRide(startTime)
                } else {
                    restoreLiveShareIntervals()
                }

                withContext(Dispatchers.Main.immediate) {
                    startTrackingV2Shadow()
                }

                if (hasPersistedPausedSession()) {
                    updateState(TrackingState.PAUSED)
                    isTimerEnabled = false
                    motionSensorManager.stopListening()
                    trackingV2StepSensor.stop()
                } else {
                    if (!locationHelper.startLocationTracking(locationCallback)) {
                        handleLocationStartFailure()
                        return@launch
                    }
                    startMotionThrottleWatcher()
                }
                if (restoredRide) {
                    liveShareManager.confirmRideResumed()
                }
            } catch (_: SQLiteException) {
                withContext(Dispatchers.Main.immediate) {
                    enterStorageLowState()
                }
            }
        }
        startTimer()
    }

    // --- Group presence (§4.6, B1) ------------------------------------------------------------

    /**
     * Turns on presence. Starts the foreground service if no ride is running, because a member who
     * has joined but not set off still has to be visible — that is the entire point of B1.
     */
    /**
     * Promotes to the foreground, whatever else this command is going to do.
     *
     * **The Android contract, and the crash it caused.** A service reached via
     * `startForegroundService()` must call `startForeground()` within ~5 seconds on *every* path,
     * or the system kills the process with `ForegroundServiceDidNotStartInTimeException`.
     *
     * `startGroupPresence()` used to skip it whenever `presenceMode` was already true — and
     * `onCreate` set exactly that from a restored session. So on every launch with a stored group:
     * TrackMeApp saw an active session, called `startForegroundService`, `onCreate` set
     * `presenceMode = true`, the handler early-returned, and five seconds later the process died.
     * The app then relaunched, restored the same session, and did it again — a crash loop that
     * only appeared with a group already on disk, which is why nothing before this saw it.
     *
     * Promoting first, unconditionally, removes the whole class: no early return anywhere in a
     * presence handler can violate the contract, because the contract is satisfied before the
     * handler makes any decision.
     *
     * @return false when promotion failed and the failure has already been handled.
     */
    private fun ensureForegroundForPresence(): Boolean = try {
        createNotificationChannels()
        // The ride's own notification when a ride is running, the presence one otherwise. Calling
        // this again when already foreground is a harmless notification update.
        startForeground(
            NOTIFICATION_ID,
            if (currentState == TrackingState.IDLE) {
                if (dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP) {
                    buildStandbyNotification()
                } else if (groupSessionManager.state.value.isActive) {
                    buildPresenceNotification()
                } else {
                    // The group ended first. The service needs some notice for the moment it takes to
                    // stop, and it must not claim to be sharing or recording.
                    NotificationCompat.Builder(this, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_notification_trackme)
                        .setContentTitle(getString(R.string.app_name))
                        .build()
                }
            } else {
                getNotification(
                    durationMillis = rideDuration,
                    distanceMeters = trackingManager.totalDistance.value,
                    speedMps = trackingManager.currentSpeed.value,
                    state = currentState,
                )
            },
        )
        true
    } catch (e: Exception) {
        presenceMode = false
        handleForegroundStartFailure(e)
        false
    }

    private fun startGroupPresence() {
        // §16.4 rules out ACCESS_BACKGROUND_LOCATION, so a foreground service started while the
        // app is visible is the ONLY thing keeping location flowing once the user switches away.
        if (!ensureForegroundForPresence()) return

        // The group can end while this command waits its turn.
        if (!groupSessionManager.state.value.isActive) {
            presenceMode = false
            stopServiceIfUnused()
            return
        }
        if (presenceMode) {
            reconcileLocationStreams()
            return
        }
        presenceMode = true
        reconcileLocationStreams()
        postTrackingNotification(force = true)
    }

    /**
     * Turns off presence. Stops the service **only** if no ride is running — a member leaving a
     * group mid-ride must not have their recording torn down with it (§8: a group failure must never
     * affect the user's own ride).
     */
    private fun stopGroupPresence() {
        // Same contract. TrackMeApp uses startService() for stop, but a stray
        // startForegroundService() from anywhere must not be able to kill the app.
        if (!ensureForegroundForPresence()) return

        presenceMode = false
        reconcileLocationStreams()
        if (!stopServiceIfUnused()) postTrackingNotification(force = true)
    }

    /**
     * Stops the service when neither a ride nor a group needs it.
     *
     * A ride that is still being saved needs it: onDestroy() cancels the scope it is saved in. The
     * notice goes at once, and [finishRideEnd] stops the service when the ride is safe.
     */
    private fun stopServiceIfUnused(): Boolean {
        if (!PresenceStreamPolicy.canStopService(currentState, presenceMode)) return false
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (rideEndsInProgress.get() == 0) stopSelf()
        return true
    }

    /**
     * Opens exactly the one location subscription [PresenceStreamPolicy] says we should have.
     *
     * §4.6: *"No second location subscription, no doubled GPS cost."* When a ride is running,
     * presence rides on the stream the ride already opened; the presence stream only exists when
     * there is no ride at all.
     */
    private fun reconcileLocationStreams() {
        when (PresenceStreamPolicy.streamFor(currentState, presenceMode)) {
            LocationStreamMode.PRESENCE_BALANCED -> {
                if (!presenceStreamActive) {
                    presenceStreamActive = locationHelper.startPresenceTracking(locationCallback)
                }
            }
            LocationStreamMode.RIDE_HIGH_ACCURACY -> {
                // The ride's own stream is (or is about to be) open on the same callback. Drop the
                // presence request so the two cannot both be registered.
                if (presenceStreamActive) {
                    presenceStreamActive = false
                    if (currentState == TrackingState.IDLE) {
                        locationHelper.stopLocationTracking(locationCallback)
                    }
                }
            }
            LocationStreamMode.NONE -> {
                if (presenceStreamActive) {
                    presenceStreamActive = false
                    locationHelper.stopLocationTracking(locationCallback)
                }
            }
        }
    }

    /**
     * Hands one fix to the group, sealed on the way (§4.6).
     *
     * `riding` is the honest answer to "has this member set off yet", which the Community roster
     * shows for everyone (amendment A18). It is `currentRideId != null` rather than
     * `state == TRACKING`, so a member paused at a junction still reads as riding.
     */
    private fun pushGroupPresence(location: Location) {
        if (!PresenceStreamPolicy.shouldPushPresence(currentState, presenceMode)) return
        val accuracy = if (location.hasAccuracy()) location.accuracy else null
        if (!PresenceStreamPolicy.isAccurateEnoughForPresence(accuracy)) return

        val battery = runCatching {
            (getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager)
                .getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        }.getOrNull()

        // The estimator needs the persona for its arrival radius (§2.9) — 40m on foot is right,
        // 40m in a car park is not — and this service is the only thing that knows it.
        groupSessionManager.currentPersona = trackingManager.selectedPersona.value.name
        groupSessionManager.updatePosition(
            lat = location.latitude,
            lng = location.longitude,
            speedMps = if (location.hasSpeed()) location.speed else null,
            headingDeg = if (location.hasBearing()) location.bearing else null,
            batteryPercent = battery,
            moving = !motionSensorManager.isDeviceStationary(),
            riding = currentRideId != null,
        )
    }

    private fun pauseTracking() {
        // TASK-257, shvm: record *that* the pause happened, at the place it happened.
        //
        // A manual pause used to leave nothing behind. Recording simply stopped, so the fix before
        // it and the fix after it ended up adjacent in storage with the pause flag clear on both --
        // and every consumer then read the jump between them as travel. shvm walked two streets
        // during a pause and the ride counted the distance and drew a line through the buildings.
        //
        // Auto-pause never had this problem because it flags its points. This gives a manual pause
        // the same evidence, and it is a real position rather than a synthetic one: it is where the
        // rider was when they pressed pause. `isPaused` then excludes the segment from distance
        // exactly as it already does for auto-pause, with no new rule and no schema change.
        markPauseBoundary()
        pushManualPauseLiveShareIfActive()
        v2Session.pause()
        updateState(TrackingState.PAUSED)
        isTimerEnabled = false
        motionSensorManager.stopListening()
        stopMotionThrottleWatcher()
        if (BuildConfig.DEBUG) {
            trackingV2Estimator.pause()
            trackingV2StepSensor.stop()
        }
        setPersistedPausedSession(true)
        lastLocation = null // prevent distance jumping when resumed
    }

    /**
     * Writes the current position as a paused point, so the pause is visible in the point stream.
     *
     * Best-effort: with no last known fix there is nothing truthful to write, and inventing a
     * position would be worse than leaving the gap — the gap is at least honest, and the renderer's
     * distance/time rule still dots it.
     */
    private fun markPauseBoundary() {
        val location = lastLocation ?: return
        val rideId = currentRideId ?: return
        pointWriteChain.enqueue {
            runCatching {
                rideDao.insertGPSPoint(
                    GPSPointEntity(
                        rideId = rideId,
                        latitude = location.latitude,
                        longitude = location.longitude,
                        altitude = if (location.hasAltitude()) location.altitude else 0.0,
                        accuracy = if (location.hasAccuracy()) location.accuracy else 0f,
                        speed = 0f,
                        timestamp = System.currentTimeMillis(),
                        isPaused = true,
                        pauseOrigin = PauseOrigin.MANUAL,
                        cumulativeDistanceMeters = if (trackingAlgorithmVersion == 2) v2Session.distanceMeters else null,
                        displayLatitude = if (trackingAlgorithmVersion == 2) lastV2DisplayPoint?.latitude else null,
                        displayLongitude = if (trackingAlgorithmVersion == 2) lastV2DisplayPoint?.longitude else null,
                    )
                )
            }
        }
    }

    private fun resumeTracking() {
        if (StorageHealthMonitor.isLowStorage(this)) {
            enterStorageLowState()
            return
        }
        storageWarningShown = false
        liveSharePausedKeepaliveJob?.cancel()
        liveSharePausedKeepaliveJob = null
        liveSharePausedAnchorLatLng = null
        v2Session.resume()
        // TASK-257: no marker on resume, deliberately. `pauseTracking` clears `lastLocation`, so
        // there is no truthful position to write here anyway -- and one marker is enough. The
        // pause marker carries `isPaused`, so *both* segments touching it are excluded: the one
        // into the pause and the one out of it, which is the stretch the rider covered while not
        // recording. A second marker would add nothing and could only be a guess.
        updateState(TrackingState.TRACKING)
        trackingManager.setAutoPaused(false)
        motionSensorManager.startListening()
        if (BuildConfig.DEBUG) {
            trackingV2Estimator.resume()
            if (trackingManager.selectedPersona.value == `in`.shvms.trackme.domain.model.RidePersona.WALK ||
                trackingManager.selectedPersona.value == `in`.shvms.trackme.domain.model.RidePersona.RUN
            ) {
                trackingV2StepSensor.start()
            }
        }
        setPersistedPausedSession(false)
        lastGpsTimeMs = System.currentTimeMillis()
        if (!locationHelper.startLocationTracking(locationCallback)) {
            handleLocationStartFailure()
            return
        }
        startMotionThrottleWatcher()
        if (!isTimerEnabled) {
            startTimer()
        }
    }

    private fun handleForegroundStartFailure(error: Exception) {
        val app = application as TrackMeApp
        val outcome = ForegroundStartPolicy.classify(error, Build.VERSION.SDK_INT)
        app.errorLogger.log("Foreground start refused: $outcome")
        if (outcome == ForegroundStartOutcome.OTHER) {
            app.errorLogger.recordException(error)
        }
        app.abandonPersistedTrackingSession(outcome)
        // Same ordering rule as stopTracking: this service is no longer recording anything, so the
        // id goes before the IDLE claim (§0 contract 2). The unfinished ride row itself is left for
        // OrphanedRideRecoveryManager, which is what abandonPersistedTrackingSession sets up.
        currentRideId = null
        activeRideId = null
        updateState(TrackingState.IDLE)
        isTimerEnabled = false
        if (rideEndsInProgress.get() == 0) stopSelf()
    }

    /**
     * SCOPE_1.8.7 §6.1.1 scenario 4 — track how long the rider has been still, and ask once.
     *
     * @param isStill the raw stillness signal for this fix.
     * @param fixTimeMillis the location's own timestamp, not the wall clock. A batch of fixes
     *   delivered late — which is exactly what happens when a dozing device flushes its queue —
     *   would otherwise look like 45 minutes of stillness compressed into a second, and the rider
     *   would be asked about a ride they are actively on.
     */
    private fun updateStillness(isStill: Boolean, fixTimeMillis: Long, allowThrottle: Boolean = true) {
        if (!isStill) {
            // Moving again. Reset the clock but keep [forgottenRideAsked]: the policy is once per
            // ride, and a rider who moves, stops again and gets asked a second time is being
            // argued with by an app that already had its answer.
            stillnessStartedAtMillis = null
            ForgottenRideNotifier.cancel(this)
            // TASK-351 (BATT-01): Restore high accuracy polling immediately on motion
            if (locationHelper.isThrottled()) {
                locationHelper.setStationaryThrottled(false, locationCallback)
            }
            return
        }

        val startedAt = stillnessStartedAtMillis ?: fixTimeMillis.also { stillnessStartedAtMillis = it }
        val stillnessMillis = fixTimeMillis - startedAt
        if (stillnessMillis < 0) return

        // TASK-351 (BATT-01): Step down GPS polling interval when stationary > 3 minutes
        if (allowThrottle &&
            AdaptiveGpsThrottlePolicy.shouldThrottle(isStationary = true, stillnessDurationMs = stillnessMillis)
        ) {
            if (!locationHelper.isThrottled()) {
                locationHelper.setStationaryThrottled(true, locationCallback)
            }
        }

        if (!ForgottenRideNotice.shouldAsk(
                stillnessMillis = stillnessMillis,
                alreadyAsked = forgottenRideAsked,
                isTracking = (currentState == TrackingState.TRACKING || currentState == TrackingState.GPS_LOST) && activeRideId != null,
                autoTripChainingEnabled = dwellDetector.isAutoTripChainingEnabled,
            )
        ) return

        forgottenRideAsked = true
        ForgottenRideNotifier.notifyForgottenRide(
            context = this,
            elapsedMillis = elapsedWallClockDuration,
            stillSinceMillis = startedAt,
            // Formatting a time needs a locale and can throw on a device with a broken one. A
            // failure here costs the clock time in the copy; the notifier has a body for that case.
            // It must never cost the notification, which is about the rider's ride.
            formattedStillSince = runCatching {
                java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, Locale.getDefault())
                    .format(java.util.Date(startedAt))
            }.getOrNull(),
        )
    }

    /**
     * TASK-351 (BATT-01) / TASK-373: Proactively observes hardware accelerometer updates.
     * Routes through [HandsFreeReliabilityPolicy.shouldUnthrottleOnMotionWake] with the active
     * hardware-sample gate so sensorless devices or initial StateFlow emissions never un-throttle.
     */
    private fun startMotionThrottleWatcher() {
        motionThrottleJob?.cancel()
        motionThrottleJob = serviceScope.launch {
            motionSensorManager.motionEnergy.collect {
                val hasMotionSample = motionSensorManager.currentMotionEnergy() != null
                val isMotionStationary = motionSensorManager.isDeviceStationary()
                if (!hasMotionSample || isMotionStationary) return@collect
                withContext(Dispatchers.Main.immediate) {
                    if ((currentState == TrackingState.TRACKING || currentState == TrackingState.GPS_LOST) &&
                        HandsFreeReliabilityPolicy.shouldUnthrottleOnMotionWake(
                            isGpsThrottled = locationHelper.isThrottled(),
                            isMotionStationary = isMotionStationary,
                            hasMotionSample = hasMotionSample,
                        )
                    ) {
                        locationHelper.setStationaryThrottled(false, locationCallback)
                    }
                }
            }
        }
    }

    private fun stopMotionThrottleWatcher() {
        motionThrottleJob?.cancel()
        motionThrottleJob = null
    }

    private fun handleLocationStartFailure() {
        val error = SecurityException("Location permission was revoked while starting ride tracking")
        val app = application as TrackMeApp
        val outcome = ForegroundStartPolicy.classify(error, Build.VERSION.SDK_INT)
        app.errorLogger.log("Location start refused: $outcome")
        app.abandonPersistedTrackingSession(outcome)
        // Keep the unfinished ride row and its points for OrphanedRideRecoveryManager. The
        // normal stop path finalizes/deletes rides, which is unsafe after a permission failure.
        stopTracking(preserveRideForRecovery = true)
    }

    private fun isLiveShareBlockingDwell(): Boolean {
        val status = liveShareManager.state.value.status
        return status == LiveShareStatus.ACTIVE || status == LiveShareStatus.STARTING
    }

    private fun locationAccuracyOrNull(location: Location): Float? =
        if (location.hasAccuracy()) location.accuracy else null

    private fun stopTracking(
        discardNearEmptyRide: Boolean = false,
        preserveRideForRecovery: Boolean = false,
        pruneAfterTimestampEpochMs: Long? = null,
    ) {
        standbyTimeoutJob?.cancel()
        standbyTimeoutJob = null
        standbyStartedAtWallMs = null
        standbyStartedAtElapsedMs = null
        clearLiveSharePauseTracking()
        trackingManager.setStandbyActive(false)
        trackingManager.setCurrentRideAutoStarted(false)
        isTimerEnabled = false
        motionSensorManager.stopListening()
        stopMotionThrottleWatcher()
        val trackingV2Live = if (BuildConfig.DEBUG) trackingV2Estimator.snapshot() else null
        val trackingV2Final = if (BuildConfig.DEBUG) trackingV2Estimator.finish() else null
        val trackingV1Diagnostics = trackingV1DebugDiagnostics
        trackingV2StepSensor.stop()
        locationHelper.stopLocationTracking(locationCallback)

        // §6.1.1 #4. The question is about a ride that is running; leaving it in the shade after
        // the ride has ended makes the app look like it is still recording, which is the opposite
        // of what this notification exists to prevent.
        ForgottenRideNotifier.cancel(this)
        stillnessStartedAtMillis = null
        forgottenRideAsked = false

        val finalDistance = trackingManager.totalDistance.value.toDouble()
        val finalDuration = rideDuration
        val finalElapsedDuration = elapsedWallClockDuration
        val rideToProcess = currentRideId
        if (rideToProcess != null) {
            emitRideNoFixIfNeeded()
        }
        val capturedLiveShareIntervals = if (preserveRideForRecovery) {
            emptyList()
        } else {
            snapshotAndClearLiveShareIntervals(System.currentTimeMillis())
        }

        val sharing = endSharingWithRide(
            reason = "Ride ended by user.",
            stopKind = LiveShareStopKind.RIDER_CONFIRMED,
            distanceMeters = finalDistance,
        )
        releaseRideAndPublishIdle()

        // §2.6: "Stopping a ride does not leave the group — the member keeps seeing others and
        // keeps sharing presence until they explicitly leave or the group ends." So ending a ride
        // hands the foreground service over to presence rather than tearing it down. Ride cleanup
        // below is unchanged either way: a group must never affect the user's own ride (§8).
        // A Live ride hosted here has just ended with the ride, so it is not one of those groups.
        val keepAliveForPresence = !PresenceStreamPolicy.canStopService(TrackingState.IDLE, presenceMode)
        if (keepAliveForPresence) {
            reconcileLocationStreams()
            postTrackingNotification(force = true)
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }

        finishRideEnd {
            // Location and pause callbacks persist asynchronously. Drain the ordered snapshot and
            // attempt local ride finalization BEFORE waiting on the Live Share /stop network call.
            // If saving throws a non-cancellation error, surface SAVE_FAILED and still stop the
            // ending Live Share session so viewers never hang indefinitely.
            val finalizeAction: (suspend () -> Unit)? = if (!preserveRideForRecovery) {
                rideToProcess?.let { rideId ->
                    suspend {
                        finalizeRide(
                            rideId = rideId,
                            finalDistance = finalDistance,
                            finalDuration = finalDuration,
                            finalElapsedDuration = finalElapsedDuration,
                            discardNearEmptyRide = discardNearEmptyRide,
                            pruneAfterTimestampEpochMs = pruneAfterTimestampEpochMs,
                            liveShareIntervals = capturedLiveShareIntervals,
                            groupAtRideEnd = sharing.group,
                            trackingV2Live = trackingV2Live,
                            trackingV2Final = trackingV2Final,
                            trackingV1Diagnostics = trackingV1Diagnostics,
                        )
                    }
                }
            } else {
                null
            }
            coordinateRideEndFinalization(
                awaitPendingWrites = { pointWriteChain.awaitPending() },
                finalizeRide = finalizeAction,
                shouldStopLiveShare = { sharing.stop != null },
                stopLiveShare = { deliverStop(sharing) },
                onSaveFailure = { error ->
                    val app = application as? TrackMeApp
                    app?.errorLogger?.log("Ride finalization failed on manual stop")
                    app?.errorLogger?.recordException(error)
                    trackingManager.emitRideEndOutcome(RideEndOutcome.SAVE_FAILED)
                },
                onStopFailure = { error ->
                    (application as? TrackMeApp)?.errorLogger?.recordException(error)
                },
            )

            // §6.1.4 #22. Evaluated after the ride is finalized, so "is a ride active" is settled
            // rather than being read mid-teardown. A rider who finishes first and stays in the
            // group for the back marker is doing something entirely ordinary — this tells them
            // they are still visible and offers one tap out; it never leaves the group for them.
            val groupNow = groupSessionManager.state.value
            GroupPresenceNotifier.notifyIfStillLive(
                context = this@TrackingService,
                groupId = groupNow.groupId,
                groupName = groupNow.groupName,
                isGroupLive = groupNow.isActive,
                isRideActive = false,
            )
            // The group can end between reading it and posting the notice.
            if (!groupSessionManager.state.value.isActive) GroupPresenceNotifier.cancel(this@TrackingService)
        }
    }

    /** What was being shared when a ride ended, read before [endSharingWithRide] closed it. */
    private class SharingAtRideEnd(
        val group: `in`.shvms.trackme.data.remote.GroupSessionState,
        val stop: LiveShareManager.StoredStop?,
    )

    /**
     * The first step of every ride end (SCOPE 1.9.9 E1): stop sharing on this phone, before the ride
     * is saved, before [presenceMode] decides whether the service stays, and before any notice. It
     * needs no network. The server is told by [deliverStop], after the ride is safe.
     *
     * Ends the live share and a Live ride hosted here. A group this phone joined, or an older group
     * with no Live ride behind it, goes on until the rider leaves it.
     */
    private fun endSharingWithRide(
        reason: String,
        stopKind: LiveShareStopKind,
        distanceMeters: Double? = null,
        notifyWatchersOnEndOverride: Boolean? = null,
    ): SharingAtRideEnd {
        val group = groupSessionManager.state.value
        val wasPresent = presenceMode
        // Before the group closes: TrackMeApp watches it, and would ask this service to drop presence
        // it has just dropped, which takes another trip through the foreground.
        if (group.isHostedLiveRide) presenceMode = false
        val stop = try {
            (application as TrackMeApp).liveRideManager.closeForRideEnd(
                reason = reason,
                stopKind = stopKind,
                distanceKm = distanceMeters?.takeIf { it > 0.0 }?.let { it / 1000.0 },
                notifyWatchersOnEndOverride = notifyWatchersOnEndOverride,
            )
        } catch (e: Exception) {
            // Whatever goes wrong with sharing, the ride below must still be saved.
            (application as? TrackMeApp)?.errorLogger?.recordException(e)
            null
        }
        presenceMode = wasPresent && groupSessionManager.state.value.isActive
        return SharingAtRideEnd(group, stop)
    }

    private suspend fun deliverStop(sharing: SharingAtRideEnd): Result<Unit> =
        sharing.stop?.let { liveShareManager.deliverStop(it) } ?: Result.success(Unit)

    /**
     * Release the ride BEFORE publishing IDLE. §0 contract 2 makes "observed IDLE" mean "nothing is
     * being recorded", so the id has to be gone by the time that claim is made — otherwise the honest
     * state and the published state disagree for the width of this function, which is exactly the
     * shape of the §2(b) defect.
     */
    private fun releaseRideAndPublishIdle() {
        currentRideId = null
        activeRideId = null
        updateState(TrackingState.IDLE)
        trackingManager.reset()
        rideDuration = 0L
        elapsedWallClockDuration = 0L
        lastLocation = null
        setPersistedActiveSession(false)
        setPersistedPausedSession(false)
    }

    /** Saves the ride that just ended, then stops the service if nothing else needs it by then. */
    private fun finishRideEnd(block: suspend () -> Unit) {
        rideEndsInProgress.incrementAndGet()
        serviceScope.launch {
            try {
                block()
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                    rideEndsInProgress.decrementAndGet()
                    stopServiceIfUnused()
                }
            }
        }
    }

    private fun handleAutoEndRide(
        result: DwellEvaluationResult,
        lastLoc: Location,
        wasGpsThrottled: Boolean = locationHelper.isThrottled(),
    ) {
        if (currentRideId == null || currentState == TrackingState.IDLE) return
        val app = application as TrackMeApp
        val strings = getAppStrings(app.preferencesManager.appLanguage.value)
        val persona = trackingManager.selectedPersona.value
        val personaLabel = strings.personaLabel(persona)
        val distanceKm = trackingManager.totalDistance.value / 1000f
        val distanceFormatted = String.format(Locale.getDefault(), "%.1f km", distanceKm)
        val pruneCutoff = if (result.shouldPruneTrailingPoints) result.autoEndTimestampEpochMs else null
        val configuredDwellMinutes = dwellDetector.autoEndDwellMinutes

        AutoTripNotifier.notifyAutoTripCompleted(
            context = this@TrackingService,
            personaLabel = personaLabel,
            distanceFormatted = distanceFormatted,
        )

        if (dwellDetector.isAutoTripChainingEnabled && !isLiveShareBlockingDwell()) {
            stopTrackingForAutoChaining(
                lastLoc = lastLoc,
                result = result,
                pruneAfterTimestampEpochMs = pruneCutoff,
                autoEndDwellMinutes = configuredDwellMinutes,
                wasGpsThrottledAtAutoEnd = wasGpsThrottled,
            )
        } else {
            dwellDetector.reset()
            stopTracking(pruneAfterTimestampEpochMs = pruneCutoff)
        }
    }

    /**
     * TASK-371: Discards a near-empty indoor test ride and immediately arms the 2-hour low-power
     * standby engine so TrackMe automatically records when the user actually heads out.
     */
    private fun discardNearEmptyRideAndArmStandby() {
        val rideId = currentRideId
        if (rideId == null || currentState == TrackingState.IDLE) {
            armStandbyFromHome(trigger = "indoor_test_discard")
            return
        }
        emitRideNoFixIfNeeded()
        dwellDetector.isAutoTripChainingEnabled = true
        val anchorLoc = lastLocation
        clearLiveSharePauseTracking()
        isTimerEnabled = false
        motionSensorManager.stopListening()
        stopMotionThrottleWatcher()
        trackingV2StepSensor.stop()
        locationHelper.stopLocationTracking(locationCallback)
        presenceStreamActive = false
        ForgottenRideNotifier.cancel(this)
        stillnessStartedAtMillis = null
        forgottenRideAsked = false

        snapshotAndClearLiveShareIntervals(System.currentTimeMillis())
        val sharing = endSharingWithRide(
            reason = "Indoor test discarded to arm hands-free auto-start.",
            stopKind = LiveShareStopKind.RIDER_CONFIRMED,
            notifyWatchersOnEndOverride = false,
        )
        releaseRideAndPublishIdle()

        finishRideEnd {
            pointWriteChain.awaitPending()
            rideDao.deletePointsForRide(rideId)
            rideDao.deleteRide(rideId)
            trackingManager.resetTrackingV2()
            trackingManager.emitRideEndOutcome(RideEndOutcome.DISCARDED_BY_USER)
            enterStandbyMode(
                anchorLat = anchorLoc?.latitude,
                anchorLng = anchorLoc?.longitude,
                trigger = "indoor_test_discard",
            )
            // Last: a slow server must not hold up the discard or the "Ready for next trip" notice.
            deliverStop(sharing)
        }
    }

    /**
     * TASK-393 (Play 27 Jan 2027 compliance): idle hands-free standby no longer runs a location
     * foreground service. Posts a plain "Ready for next trip" notification with a Start action
     * and stops the foreground service when no active ride or group presence needs it.
     */
    private fun armStandbyFromHome(trigger: String = "home_opt_in") {
        try {
            createNotificationChannels()
            wireGroupAlerts()
            startForeground(
                NOTIFICATION_ID,
                getNotification(
                    durationMillis = 0L,
                    distanceMeters = 0f,
                    speedMps = 0f,
                    state = currentState,
                )
            )
        } catch (e: Exception) {
            handleForegroundStartFailure(e)
            return
        }

        dwellDetector.isAutoTripChainingEnabled = true
        if (currentRideId != null || currentState != TrackingState.IDLE || isLiveShareBlockingDwell()) {
            return
        }
        enterReadyForNextTrip(trigger = trigger)
    }

    private fun stopTrackingForAutoChaining(
        lastLoc: Location,
        result: DwellEvaluationResult,
        pruneAfterTimestampEpochMs: Long? = null,
        autoEndDwellMinutes: Int? = null,
        wasGpsThrottledAtAutoEnd: Boolean = false,
    ) {
        val rideId = currentRideId ?: return
        clearLiveSharePauseTracking()
        isTimerEnabled = false
        motionSensorManager.stopListening()
        stopMotionThrottleWatcher()
        val trackingV2Live = if (BuildConfig.DEBUG) trackingV2Estimator.snapshot() else null
        val trackingV2Final = if (BuildConfig.DEBUG) trackingV2Estimator.finish() else null
        val trackingV1Diagnostics = trackingV1DebugDiagnostics
        trackingV2StepSensor.stop()
        locationHelper.stopLocationTracking(locationCallback)
        presenceStreamActive = false
        ForgottenRideNotifier.cancel(this)
        stillnessStartedAtMillis = null
        forgottenRideAsked = false

        val finalDistance = trackingManager.totalDistance.value.toDouble()
        val finalDuration = rideDuration
        val finalElapsedDuration = elapsedWallClockDuration
        val capturedLiveShareIntervals = snapshotAndClearLiveShareIntervals(System.currentTimeMillis())

        val sharing = endSharingWithRide(
            reason = "Ride auto-ended.",
            stopKind = LiveShareStopKind.AUTO_DWELL_ENDED,
            distanceMeters = finalDistance,
        )
        releaseRideAndPublishIdle()

        finishRideEnd {
            coordinateRideEndFinalization(
                awaitPendingWrites = { pointWriteChain.awaitPending() },
                finalizeRide = {
                    finalizeRide(
                        rideId = rideId,
                        finalDistance = finalDistance,
                        finalDuration = finalDuration,
                        finalElapsedDuration = finalElapsedDuration,
                        discardNearEmptyRide = false,
                        pruneAfterTimestampEpochMs = pruneAfterTimestampEpochMs,
                        autoEndDwellMinutes = autoEndDwellMinutes,
                        wasGpsThrottledAtAutoEnd = wasGpsThrottledAtAutoEnd,
                        liveShareIntervals = capturedLiveShareIntervals,
                        groupAtRideEnd = sharing.group,
                        trackingV2Live = trackingV2Live,
                        trackingV2Final = trackingV2Final,
                        trackingV1Diagnostics = trackingV1Diagnostics,
                    )
                },
                shouldStopLiveShare = { sharing.stop != null },
                stopLiveShare = { deliverStop(sharing) },
                onSaveFailure = { error ->
                    val app = application as? TrackMeApp
                    app?.errorLogger?.log("Ride finalization failed on auto-end")
                    app?.errorLogger?.recordException(error)
                    trackingManager.emitRideEndOutcome(RideEndOutcome.SAVE_FAILED)
                },
                onStopFailure = { error ->
                    (application as? TrackMeApp)?.errorLogger?.recordException(error)
                },
            )

            enterStandbyMode(
                anchorLat = result.dwellAnchorLat ?: lastLoc.latitude,
                anchorLng = result.dwellAnchorLng ?: lastLoc.longitude,
                trigger = "auto_end_dwell",
            )
        }
    }

    private suspend fun enterStandbyMode(
        anchorLat: Double?,
        anchorLng: Double?,
        trigger: String,
    ) {
        withContext(Dispatchers.Main.immediate) {
            if (!dwellDetector.isAutoTripChainingEnabled || isLiveShareBlockingDwell() || currentRideId != null) {
                stopStandbyMode()
            } else {
                enterReadyForNextTrip(trigger = trigger)
            }
        }
    }

    /**
     * TASK-393: Replaces idle location-FGS standby on Android with a plain non-ongoing
     * "Ready for next trip" notification carrying a Start action (no location collected while idle).
     */
    private fun enterReadyForNextTrip(trigger: String) {
        standbyTimeoutJob?.cancel()
        standbyTimeoutJob = null
        standbyStartedAtWallMs = null
        standbyStartedAtElapsedMs = null
        dwellDetector.reset()
        trackingManager.setStandbyActive(false)
        motionSensorManager.stopListening()
        locationHelper.stopLocationTracking(locationCallback)
        presenceStreamActive = false
        AnalyticsManager.trackHandsFreeStandbyArmed(
            trigger = trigger,
            timeoutMinutes = HandsFreeReliabilityPolicy.STANDBY_TIMEOUT_MINUTES,
        )
        postReadyForNextTripNotification()
        val keepAliveForPresence = !PresenceStreamPolicy.canStopService(TrackingState.IDLE, presenceMode)
        if (keepAliveForPresence) {
            reconcileLocationStreams()
            postTrackingNotification(force = true)
        } else {
            stopServiceIfUnused()
        }
    }

    private fun postReadyForNextTripNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        createNotificationChannels()
        val strings = appStrings()
        val intents = readyForNextTripIntents(this)
        val startPendingIntent = android.app.PendingIntent.getActivity(
            this,
            READY_FOR_NEXT_TRIP_NOTIFICATION_ID,
            intents.start,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        // Product (SCOPE_1.9.6 §4): the body only opens Home. A body tap is easy to make by accident while
        // pulling the shade down, and an unexpected recording costs trust; only the Start button records.
        val openPendingIntent = android.app.PendingIntent.getActivity(
            this,
            READY_FOR_NEXT_TRIP_OPEN_REQUEST_CODE,
            intents.open,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setAutoCancel(true)
            .setOngoing(false)
            .setSmallIcon(R.drawable.ic_notification_trackme)
            .setColor(NOTIFICATION_ACCENT)
            .setColorized(false)
            .setContentTitle(strings.notifReadyForNextTripTitle)
            .setContentText(strings.notifReadyForNextTripBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(strings.notifReadyForNextTripBody))
            .setContentIntent(openPendingIntent)
            .addAction(
                R.drawable.ic_notification_trackme,
                strings.notifReadyForNextTripStartAction,
                startPendingIntent,
            )
            .build()
        NotificationManagerCompat.from(this).notify(READY_FOR_NEXT_TRIP_NOTIFICATION_ID, notification)
    }

    private fun cancelReadyForNextTripNotification() {
        NotificationManagerCompat.from(this).cancel(READY_FOR_NEXT_TRIP_NOTIFICATION_ID)
    }

    private fun stopStandbyMode() {
        standbyTimeoutJob?.cancel()
        standbyTimeoutJob = null
        standbyStartedAtWallMs = null
        standbyStartedAtElapsedMs = null
        val wasStandby = dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP ||
            trackingManager.isStandbyActive.value
        trackingManager.setStandbyActive(false)
        if (currentRideId != null || currentState != TrackingState.IDLE) return

        dwellDetector.reset()
        if (!wasStandby) return

        motionSensorManager.stopListening()
        locationHelper.stopLocationTracking(locationCallback)
        presenceStreamActive = false
        val keepAliveForPresence = !PresenceStreamPolicy.canStopService(TrackingState.IDLE, presenceMode)
        if (keepAliveForPresence) {
            reconcileLocationStreams()
            postTrackingNotification(force = true)
        } else {
            stopServiceIfUnused()
        }
    }

    private fun startNewAutoChainedRide(location: Location) {
        lastGpsPauseTelemetryMs = 0L
        standbyTimeoutJob?.cancel()
        standbyTimeoutJob = null
        val nowWallMs = System.currentTimeMillis()
        val standbyWaitSeconds = standbyStartedAtWallMs
            ?.let { ((nowWallMs - it) / 1000L).coerceAtLeast(0L).toInt() }
            ?: 0
        standbyStartedAtWallMs = null
        standbyStartedAtElapsedMs = null
        trackingManager.setStandbyActive(false)
        serviceScope.launch {
            try {
                if (!dwellDetector.isAutoTripChainingEnabled || isLiveShareBlockingDwell()) {
                    withContext(Dispatchers.Main.immediate) {
                        stopStandbyMode()
                    }
                    return@launch
                }
                rideStartTapElapsedMs = SystemClock.elapsedRealtime()
                hasEmittedRideFixOutcome = false
                isCurrentRideFirstRide = !rideDao.hasCompletedRealRide()
                trackingAlgorithmVersion = 2
                restoredV2Peak = 0.0
                lastV2DisplayPoint = null
                rideDuration = 0L
                elapsedWallClockDuration = 0L
                trackingManager.updateDuration(0L)
                trackingManager.updateElapsedDuration(0L)
                val startTime = System.currentTimeMillis()
                val groupAtStart = groupSessionManager.state.value
                val persona = trackingManager.selectedPersona.value
                val rideId = rideDao.insertRide(
                    RideEntity(
                        startTime = startTime,
                        title = RideUtils.getDefaultTitle(startTime, persona),
                        persona = persona.name,
                        startZoneId = java.time.ZoneId.systemDefault().id,
                        trackingAlgorithmVersion = 2,
                        wasGroupRide = groupAtStart.isActive,
                        groupRiderCount = groupAtStart.roster.size.takeIf {
                            groupAtStart.isActive && it > 0
                        },
                    )
                )
                currentRideId = rideId
                activeRideId = rideId
                trackingManager.updateRideStartTime(startTime)
                val autoRidePrefs = getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
                trackingManager.setAutoPauseEnabled(
                    TrackingAlgorithmControlPolicy.autoPauseEnabled(
                        debugModeEnabled = DebugSettings.isEnabled(autoRidePrefs),
                        storedEnabled = autoRidePrefs.getBoolean(DebugSettings.AUTO_PAUSE_KEY, true),
                    )
                )
                trackingManager.setCurrentRideAutoStarted(true)
                setPersistedActiveSession(true)
                setPersistedPausedSession(false)

                withContext(Dispatchers.Main.immediate) {
                    lastGpsTimeMs = System.currentTimeMillis()
                    presenceStreamActive = false
                    motionSensorManager.startListening()
                    startTrackingV2Shadow()
                    updateState(TrackingState.TRACKING)
                    locationHelper.startLocationTracking(locationCallback)
                    startMotionThrottleWatcher()
                    startTimer()
                    AutoTripNotifier.notifyAutoTripStarted(this@TrackingService)
                }

                AnalyticsManager.trackRideStarted(
                    rideId = rideId.toString()
                )
                AnalyticsManager.trackHandsFreeRideAutoStarted(
                    standbyWaitSeconds = standbyWaitSeconds,
                    activityType = persona.name,
                )
                resetLiveShareIntervalsForNewRide(startTime)
            } catch (_: SQLiteException) {
                withContext(Dispatchers.Main.immediate) {
                    enterStorageLowState()
                }
            }
        }
    }

    /**
     * Publishes the recorder's state to the UI, honouring SCOPE_1.7.3 §0 contract 2 —
     * *"a ride recording is always visible"*.
     *
     * [RecordingVisibilityPolicy] is consulted rather than trusted-by-convention: any future path
     * that tries to observe IDLE while `currentRideId` is still held gets corrected here and
     * reported, instead of silently recording behind an idle screen the way the auto-split did
     * (§2(b)). The service's own `currentState` tracks the corrected value too, so the two halves
     * of the fact cannot drift apart again.
     */
    private fun updateState(newState: TrackingState) {
        val observed = RecordingVisibilityPolicy.observedStateFor(
            serviceState = newState,
            hasActiveRide = currentRideId != null,
        )
        if (observed != newState) {
            // Reaching here is a bug in a caller, not a normal state. Record it — an invisible
            // recording ride is a consent problem, and it is invisible to bug reports by definition.
            (application as? TrackMeApp)?.errorLogger?.recordException(
                IllegalStateException(
                    "Refused to publish IDLE while ride $currentRideId is recording (SCOPE_1.7.3 §0.2)"
                )
            )
        }
        val stateChanged = observed != currentState
        currentState = observed
        trackingManager.updateState(observed)
        if (stateChanged && observed != TrackingState.IDLE && observed != TrackingState.STORAGE_LOW) {
            postTrackingNotification(force = true)
        }
    }

    private fun hasPersistedActiveSession(): Boolean =
        getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)
            .getBoolean(ACTIVE_TRACKING_SESSION_KEY, false)

    private fun setPersistedActiveSession(active: Boolean) {
        getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(ACTIVE_TRACKING_SESSION_KEY, active)
            .apply()
    }

    private fun hasPersistedPausedSession(): Boolean =
        getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PAUSED_TRACKING_SESSION_KEY, false)

    private fun setPersistedPausedSession(paused: Boolean) {
        getSharedPreferences(TRACKING_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PAUSED_TRACKING_SESSION_KEY, paused)
            .apply()
    }

    /**
     * Reattaches the sticky service to the newest unfinished ride after process death.
     * GPS points are the source of truth for the restored path and HUD metrics; the next
     * live fix starts a fresh distance segment so downtime cannot create a jump.
     */
    private suspend fun restorePersistedRide(): Boolean {
        if (!hasPersistedActiveSession()) return false

        val ride = rideDao.getUncompletedRides().maxByOrNull { it.startTime }
        if (ride == null) {
            setPersistedActiveSession(false)
            return false
        }

        val points = rideDao.getPointsForRideSync(ride.id)
        hasEmittedRideFixOutcome = points.isNotEmpty()
        rideStartTapElapsedMs = `in`.shvms.trackme.analytics.Week1FunnelTelemetry.restoredWaitBaselineElapsedMs(
            nowElapsedMs = SystemClock.elapsedRealtime(),
            nowWallMs = System.currentTimeMillis(),
            rideStartWallMs = ride.startTime,
        )
        isCurrentRideFirstRide = !rideDao.hasCompletedRealRide()
        trackingManager.reset()
        updateState(TrackingState.TRACKING)
        currentRideId = ride.id
        activeRideId = ride.id

        val persona = runCatching {
            `in`.shvms.trackme.domain.model.RidePersona.valueOf(ride.persona)
        }.getOrDefault(`in`.shvms.trackme.domain.model.RidePersona.AUTO)
        trackingManager.setSelectedPersona(persona)
        trackingManager.updateRideStartTime(ride.startTime)
        val restoredPrefs = getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
        trackingManager.setAutoPauseEnabled(
            TrackingAlgorithmControlPolicy.autoPauseEnabled(
                debugModeEnabled = DebugSettings.isEnabled(restoredPrefs),
                storedEnabled = restoredPrefs.getBoolean(DebugSettings.AUTO_PAUSE_KEY, true),
            )
        )

        points.forEach { point ->
            val display = LatLng(point.presentationLatitude, point.presentationLongitude)
            if (trackingManager.lastPathPoint() != display) {
                trackingManager.addPathPoint(display)
            }
        }

        val now = System.currentTimeMillis()
        val restoredMetrics = TrackingSessionRestorer.calculate(ride.startTime, points, now)
        trackingAlgorithmVersion = ride.trackingAlgorithmVersion ?: 1
        lastV2DisplayPoint = points.lastOrNull()?.takeIf { trackingAlgorithmVersion == 2 }?.let {
            TrackingV2Point(it.presentationLatitude, it.presentationLongitude)
        }
        val checkpoint = ride.postRideCalculation.takeIf { trackingAlgorithmVersion == 2 }
        restoredV2Peak = checkpoint?.maxSpeed?.toDouble() ?: 0.0
        rideDuration = if (checkpoint != null) ride.dashboardActiveDurationMillis else restoredMetrics.activeDurationMillis
        elapsedWallClockDuration = restoredMetrics.elapsedDurationMillis
        trackingManager.addDistance(checkpoint?.distance?.toFloat() ?: restoredMetrics.distanceMeters)
        trackingManager.updateDuration(rideDuration)
        trackingManager.updateElapsedDuration(restoredMetrics.elapsedDurationMillis)
        trackingManager.updateSpeed(restoredMetrics.latestSpeedMetersPerSecond)
        trackingManager.setAutoPaused(restoredMetrics.isPaused)
        lastGpsTimeMs = now
        lastLocation = null
        return true
    }

    private fun enterStorageLowState() {
        if (currentState == TrackingState.STORAGE_LOW && storageWarningShown) return
        pushManualPauseLiveShareIfActive()
        storageWarningShown = true
        updateState(TrackingState.STORAGE_LOW)
        v2Session.pause()
        isTimerEnabled = false
        motionSensorManager.stopListening()
        trackingV2StepSensor.stop()
        locationHelper.stopLocationTracking(locationCallback)
        showStorageLowNotification()
    }

    private fun startTimer() {
        isTimerEnabled = true
        timeStarted = android.os.SystemClock.elapsedRealtime()
        serviceScope.launch {
            while (isTimerEnabled) {
                val currentTime = android.os.SystemClock.elapsedRealtime()
                val lapTime = currentTime - timeStarted
                elapsedWallClockDuration += lapTime
                if (trackingAlgorithmVersion != 2 && !trackingManager.isAutoPaused.value) {
                    rideDuration += lapTime
                }
                timeStarted = currentTime
                trackingManager.updateDuration(rideDuration)
                trackingManager.updateElapsedDuration(elapsedWallClockDuration)

                var autoEndedOnTick = false
                withContext(Dispatchers.Main.immediate) {
                    if ((currentState == TrackingState.TRACKING || currentState == TrackingState.GPS_LOST || currentState == TrackingState.GPS_DISABLED) && lastGpsTimeMs > 0) {
                        val nowWallMs = System.currentTimeMillis()
                        val timeSinceLastGps = nowWallMs - lastGpsTimeMs
                        trackingManager.updateTimeSinceLastGps(timeSinceLastGps)

                        val hasMotionSample = motionSensorManager.currentMotionEnergy() != null
                        val isMotionStationary = motionSensorManager.isDeviceStationary()
                        val isHardwareMoving = hasMotionSample && !isMotionStationary
                        // TASK-373: Restore 1Hz high-accuracy polling immediately on hardware motion wake
                        if (HandsFreeReliabilityPolicy.shouldUnthrottleOnMotionWake(
                                isGpsThrottled = locationHelper.isThrottled(),
                                isMotionStationary = isMotionStationary,
                                hasMotionSample = hasMotionSample,
                            )
                        ) {
                            locationHelper.setStationaryThrottled(false, locationCallback)
                        }

                        val isStationary = trackingManager.isAutoPaused.value || isMotionStationary
                        updateStillness(isStationary, nowWallMs, allowThrottle = !isHardwareMoving)

                        // TASK-372: Evaluate DwellDetector on the 1Hz timer while stationary/throttled
                        // so 5/10/15/30-min Auto-End fires deterministically even without OS GPS callbacks.
                        if (isLiveShareBlockingDwell()) {
                            if (dwellDetector.state != DwellState.ACTIVE_TRACKING) {
                                dwellDetector.reset()
                            }
                        } else if (HandsFreeReliabilityPolicy.shouldEvaluateDwellOnTimerTick(
                                isAutoTripChainingEnabled = dwellDetector.isAutoTripChainingEnabled,
                                isLiveShareBlockingDwell = false,
                                isAutoPaused = trackingManager.isAutoPaused.value,
                                isMotionStationary = isMotionStationary,
                                isGpsThrottled = locationHelper.isThrottled(),
                                dwellState = dwellDetector.state,
                            )
                        ) {
                            val anchorLoc = lastLocation
                            if (anchorLoc != null) {
                                val wasThrottled = locationHelper.isThrottled()
                                val dwellResult = dwellDetector.evaluate(
                                    lat = anchorLoc.latitude,
                                    lng = anchorLoc.longitude,
                                    speedKmh = 0.0,
                                    nowEpochMs = nowWallMs,
                                    accuracyMeters = locationAccuracyOrNull(anchorLoc),
                                )
                                if (dwellResult.shouldAutoEndRide) {
                                    autoEndedOnTick = true
                                    handleAutoEndRide(
                                        result = dwellResult,
                                        lastLoc = anchorLoc,
                                        wasGpsThrottled = wasThrottled,
                                    )
                                    return@withContext
                                }
                            }
                        }

                        // TASK-373: Suppress false GPS_LOST & location_updates_paused when stationary GPS
                        // throttling intentionally holds back callbacks while location services are enabled.
                        val locationEnabled = isLocationServiceEnabled()
                        if (HandsFreeReliabilityPolicy.shouldSuppressGpsLost(
                                isGpsThrottled = locationHelper.isThrottled(),
                                isStationary = isStationary,
                                isLocationServiceEnabled = locationEnabled,
                            )
                        ) {
                            if (currentState == TrackingState.GPS_LOST) {
                                updateState(TrackingState.TRACKING)
                            }
                        } else {
                            val lossThresholdMs = if (isStationary) STATIONARY_GPS_LOSS_TIMEOUT_MS else GPS_LOSS_TIMEOUT_MS
                            if (timeSinceLastGps >= lossThresholdMs) {
                                val wasAlreadyStale = !shouldEmitGpsPauseTelemetry(currentState)
                                updateState(
                                    if (locationEnabled) TrackingState.GPS_LOST else TrackingState.GPS_DISABLED
                                )
                                if (!wasAlreadyStale && HandsFreeReliabilityPolicy.shouldReportGpsPause(nowWallMs, lastGpsPauseTelemetryMs)) {
                                    lastGpsPauseTelemetryMs = nowWallMs
                                    AnalyticsManager.trackLocationUpdatesPaused()
                                }
                            }
                        }
                    } else {
                        trackingManager.updateTimeSinceLastGps(0L)
                    }
                }

                if (autoEndedOnTick) break
                postTrackingNotification()
                
                delay(1000L)
            }
        }
    }

    private fun isLocationServiceEnabled(): Boolean {
        val locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locationManager.isLocationEnabled
        } else {
            val gpsEnabled = runCatching {
                locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
            }.getOrDefault(false)
            val networkEnabled = runCatching {
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false)
            !areLocationProvidersUnavailable(gpsEnabled, networkEnabled)
        }
    }

    private fun getNotification(
        durationMillis: Long,
        distanceMeters: Float,
        speedMps: Float,
        state: TrackingState
    ): Notification {
        val strings = appStrings()
        val intent = android.content.Intent(this, `in`.shvms.trackme.MainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP) {
            strings.hudStationaryHint
        } else when (state) {
            TrackingState.PAUSED -> String.format(
                java.util.Locale.getDefault(),
                strings.notifTrackingPaused,
                formatTrackingNotificationDuration(durationMillis)
            )
            TrackingState.GPS_LOST, TrackingState.GPS_DISABLED -> strings.notifTrackingGpsSearching
            TrackingState.TRACKING -> {
                val imperial = (application as? TrackMeApp)?.preferencesManager?.unitSystem?.value == "imperial"
                String.format(
                    java.util.Locale.getDefault(),
                    strings.notifTrackingMetrics,
                    formatTrackingNotificationDuration(durationMillis),
                    `in`.shvms.trackme.domain.UnitFormatter.distance(
                        distanceMeters.toDouble().coerceAtLeast(0.0),
                        imperial,
                        decimals = 1
                    ),
                    `in`.shvms.trackme.domain.UnitFormatter.speed(
                        speedMps.toDouble().coerceAtLeast(0.0),
                        imperial
                    )
                )
            }
            else -> strings.notifTrackingText
        }

        // 1.8.0 phase 4: the ride can now be controlled from the shade. The service already had
        // ACTION_PAUSE_SERVICE and ACTION_STOP_SERVICE — they were simply never surfaced, so
        // pausing mid-ride meant unlocking and opening the app, which is the worst possible
        // moment to ask that of someone.
        fun serviceAction(action: String, requestCode: Int): android.app.PendingIntent =
            android.app.PendingIntent.getService(
                this,
                requestCode,
                android.content.Intent(this, TrackingService::class.java).apply { this.action = action },
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )

        // Android 16 Live Update. A recording ride is the textbook case: user-initiated, ongoing,
        // and something they want to glance at without unlocking. `setRequestPromotedOngoing`
        // asks the system to surface it as a status-bar chip; `setShortCriticalText` is what fits
        // in that chip, so it has to be the single most useful number rather than a sentence.
        //
        // Both are NotificationCompat APIs, so the version gating is handled for us — on pre-16
        // devices these are no-ops and the notification behaves exactly as before.
        val chipText = when (state) {
            TrackingState.PAUSED -> strings.statusPaused
            TrackingState.GPS_LOST, TrackingState.GPS_DISABLED -> strings.notifTrackingGpsSearching
            else -> formatTrackingNotificationDuration(durationMillis)
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setAutoCancel(false)
            .setOngoing(true)
            .setSmallIcon(R.drawable.ic_notification_trackme)
            .setColor(NOTIFICATION_ACCENT)
            .setColorized(false)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(chipText)
            .setContentTitle(strings.notifTrackingTitle)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setContentIntent(pendingIntent)

        // Pause and resume are the same control in two states; showing both at once would be a
        // lie about which one applies.
        when (state) {
            TrackingState.PAUSED ->
                builder.addAction(
                    R.drawable.ic_notif_resume,
                    strings.resumeTracking,
                    serviceAction(ACTION_START_OR_RESUME_SERVICE, 1),
                )
            TrackingState.TRACKING, TrackingState.GPS_LOST, TrackingState.GPS_DISABLED ->
                builder.addAction(
                    R.drawable.ic_notif_pause,
                    strings.pauseTracking,
                    serviceAction(ACTION_PAUSE_SERVICE, 2),
                )
            else -> Unit
        }
        builder.addAction(
            R.drawable.ic_notif_stop,
            strings.stopTracking,
            serviceAction(ACTION_STOP_SERVICE, 3),
        )

        return builder.build()
    }

    /**
     * The presence-only notification — §4.6 and §16.2.
     *
     * *"The foreground notification text becomes honest about why the service is running."* When no
     * ride is recording, "TrackMe is recording your ride" would be plainly false, and this is the
     * exact surface the March-2026 foreground-service policy scrutinises. It also does the product
     * job §5.1.7 asks for: the user can see, without going looking, that they are visible and for
     * how long.
     *
     * No group name here. The notification is readable on a lock screen by anyone holding the
     * phone, and a group name is one of the things §5.3 encrypts precisely so it does not leak.
     */
    private fun buildPresenceNotification(): Notification {
        val strings = appStrings()
        val intent = android.content.Intent(this, `in`.shvms.trackme.MainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            this, 0, intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )

        val remaining = groupSessionManager.state.value.expiresAtMillis - System.currentTimeMillis()
        val text = if (remaining > 0) {
            String.format(
                java.util.Locale.getDefault(),
                strings.notifGroupPresenceText,
                formatTrackingNotificationDuration(remaining),
            )
        } else {
            strings.notifGroupPresenceNoLimit
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setAutoCancel(false)
            .setOngoing(true)
            .setSmallIcon(R.drawable.ic_notification_trackme)
            .setContentTitle(strings.notifGroupPresenceTitle)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun buildStandbyNotification(): Notification {
        val strings = appStrings()
        val intent = android.content.Intent(this, `in`.shvms.trackme.MainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            this,
            0,
            intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val stopStandbyIntent = android.app.PendingIntent.getService(
            this,
            4,
            android.content.Intent(this, TrackingService::class.java).apply { action = ACTION_STOP_STANDBY },
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setAutoCancel(false)
            .setOngoing(true)
            .setSmallIcon(R.drawable.ic_notification_trackme)
            .setColor(NOTIFICATION_ACCENT)
            .setColorized(false)
            .setContentTitle(strings.notifStandbyTitle)
            .setContentText(strings.notifStandbyBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(strings.notifStandbyBody))
            .setContentIntent(pendingIntent)
            .addAction(
                R.drawable.ic_notif_stop,
                strings.stopStandby,
                stopStandbyIntent,
            )
            .build()
    }

    private fun postTrackingNotification(force: Boolean = false) {
        val state = currentState
        val standbyOnly = state == TrackingState.IDLE && dwellDetector.state == DwellState.STANDBY_WAITING_FOR_NEXT_TRIP
        // Presence with no ride still owns the foreground notification — otherwise the service
        // would be running with stale "recording your ride" text, or none at all.
        val presenceOnly = presenceMode && state == TrackingState.IDLE && !standbyOnly
        if (!presenceOnly && !standbyOnly && (state == TrackingState.IDLE || state == TrackingState.STORAGE_LOW)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            // Foreground-service startup remains the system-owned path; avoid a rejected
            // incremental notify call when the user has denied optional notification access.
            return
        }

        val nowElapsedMs = android.os.SystemClock.elapsedRealtime()
        val distanceMeters = trackingManager.totalDistance.value
        val previous = TrackingNotificationThrottle(
            lastNotifyElapsedMs = lastNotifyElapsedMs,
            lastNotifyDistanceMeters = lastNotifyDistanceMeters,
            lastNotifyState = lastNotifyState
        )
        if (!force && !shouldUpdateTrackingNotification(nowElapsedMs, distanceMeters, state, previous)) return

        NotificationManagerCompat.from(this).notify(
            NOTIFICATION_ID,
            when {
                standbyOnly -> buildStandbyNotification()
                presenceOnly -> buildPresenceNotification()
                else -> getNotification(
                    durationMillis = rideDuration,
                    distanceMeters = distanceMeters,
                    speedMps = trackingManager.currentSpeed.value,
                    state = state,
                )
            },
        )
        lastNotifyElapsedMs = nowElapsedMs
        lastNotifyDistanceMeters = distanceMeters
        lastNotifyState = state
    }

    /** Resolves user-facing notification content using the in-app language picker. */
    private fun appStrings(): AppStrings {
        val language = getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
            .getString("app_language", "en") ?: "en"
        return getAppStrings(language)
    }

    /**
     * Connects the sync loop's alert signals to a notification and a haptic.
     *
     * The wiring lives here because the tracking service is what stays alive with the screen off —
     * which is when a rider most needs to be told, and the whole reason E3 chose a notification over
     * an in-app banner.
     */
    private fun wireGroupAlerts() {
        val notifier = GroupAlertNotifier(this)
        notifier.ensureChannel(appStrings())
        groupSessionManager.onAlertSignal = { signal, memberName, code ->
            val s = appStrings()
            (application as? TrackMeApp)?.pipAlertStore?.accept(
                signal = signal,
                memberName = memberName,
                statusCode = code,
            )
            notifier.post(
                signal = signal,
                memberUid = memberName,
                memberName = memberName,
                statusLabel = s.statusLabelForCode(code) ?: code,
                groupName = groupSessionManager.state.value.groupName,
                strings = s,
            )
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val trackingChannel = NotificationChannel(
                CHANNEL_ID,
                getString(`in`.shvms.trackme.R.string.notification_channel_tracking),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(`in`.shvms.trackme.R.string.notification_channel_tracking_description)
            }
            val syncChannel = NotificationChannel(
                SYNC_CHANNEL_ID,
                getString(`in`.shvms.trackme.R.string.notification_channel_sync),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = getString(`in`.shvms.trackme.R.string.notification_channel_sync_description)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannels(listOf(trackingChannel, syncChannel))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * TASK-440: the whole finalization runs with achievement reconciles held off, so a flag,
     * sign-in or cloud-count change meanwhile can't store this ride's awards before `rideSaved`
     * reports them (or from a distance `processRide` hasn't settled).
     */
    private suspend fun finalizeRide(
        rideId: Long,
        finalDistance: Double,
        finalDuration: Long,
        finalElapsedDuration: Long = finalDuration,
        discardNearEmptyRide: Boolean = false,
        pruneAfterTimestampEpochMs: Long? = null,
        autoEndDwellMinutes: Int? = null,
        wasGpsThrottledAtAutoEnd: Boolean = false,
        liveShareIntervals: List<`in`.shvms.trackme.domain.live.LiveShareInterval> = emptyList(),
        groupAtRideEnd: `in`.shvms.trackme.data.remote.GroupSessionState = groupSessionManager.state.value,
        trackingV2Live: TrackingV2Snapshot? = null,
        trackingV2Final: TrackingV2Snapshot? = null,
        trackingV1Diagnostics: TrackingV1DebugDiagnostics = TrackingV1DebugDiagnostics(),
    ) {
        val finalize: suspend () -> Unit = {
            finalizeRideHoldingAwards(
                rideId, finalDistance, finalDuration, finalElapsedDuration, discardNearEmptyRide,
                pruneAfterTimestampEpochMs, autoEndDwellMinutes, wasGpsThrottledAtAutoEnd,
                liveShareIntervals, groupAtRideEnd, trackingV2Live, trackingV2Final, trackingV1Diagnostics,
            )
        }
        val sync = (application as? TrackMeApp)?.achievementSync
        if (sync == null) finalize() else sync.finalizing(rideId) { finalize() }
    }

    private suspend fun finalizeRideHoldingAwards(
        rideId: Long,
        finalDistance: Double,
        finalDuration: Long,
        finalElapsedDuration: Long,
        discardNearEmptyRide: Boolean,
        pruneAfterTimestampEpochMs: Long?,
        autoEndDwellMinutes: Int?,
        wasGpsThrottledAtAutoEnd: Boolean,
        liveShareIntervals: List<`in`.shvms.trackme.domain.live.LiveShareInterval>,
        groupAtRideEnd: `in`.shvms.trackme.data.remote.GroupSessionState,
        trackingV2Live: TrackingV2Snapshot?,
        trackingV2Final: TrackingV2Snapshot?,
        trackingV1Diagnostics: TrackingV1DebugDiagnostics,
    ) {
        var croppedPoints = 0
        val prePruneRideWithPoints = if (pruneAfterTimestampEpochMs != null) {
            rideDao.getRideWithPointsById(rideId)
        } else null
        if (pruneAfterTimestampEpochMs != null &&
            prePruneRideWithPoints != null &&
            prePruneRideWithPoints.points.any { it.timestamp <= pruneAfterTimestampEpochMs }
        ) {
            croppedPoints = rideDao.deletePointsAfterTimestamp(rideId, pruneAfterTimestampEpochMs)
        }
        val rideWithPoints = rideDao.getRideWithPointsById(rideId)
        if (rideWithPoints != null) {
            val ride = rideWithPoints.ride
            val points = rideWithPoints.points
            
            if (points.isEmpty()) {
                rideDao.deletePointsForRide(rideId)
                rideDao.deleteRide(rideId)
                // Report the outcome rather than rendering it. This was the app's last Toast, and
                // it was the one that mattered: a Service has no composition, so it could not
                // coordinate with the Snackbar the UI had already shown, and the two stacked
                // saying opposite things.
                trackingManager.emitRideEndOutcome(RideEndOutcome.DISCARDED_NO_GPS)
                trackingManager.resetTrackingV2()
                return
            }

            if (discardNearEmptyRide &&
                HandsFreeReliabilityPolicy.canDiscardNearEmptyRide(
                    finalDistanceMeters = finalDistance,
                    finalMovingDurationMillis = finalDuration,
                    finalElapsedDurationMillis = finalElapsedDuration,
                    maxDistanceMeters = SHORT_TEST_DISTANCE_METERS,
                    maxDurationMillis = JUNK_RIDE_DURATION_MILLIS,
                )
            ) {
                rideDao.deletePointsForRide(rideId)
                rideDao.deleteRide(rideId)
                trackingManager.emitRideEndOutcome(RideEndOutcome.DISCARDED_BY_USER)
                trackingManager.resetTrackingV2()
                return
            }
            
            var activeTimeMs = 0L
            var maxSpeed = 0f
            
            if (points.size >= 2) {
                for (i in 1 until points.size) {
                    val prev = points[i - 1]
                    val curr = points[i]

                    if (curr.speed > maxSpeed) {
                        maxSpeed = curr.speed
                    }

                    // TASK-259: the one shared rule. This path used to count every positive gap,
                    // so a ride finalised with a duration that post-processing then disagreed with.
                    if (countsAsMovingTime(prev, curr)) {
                        activeTimeMs += curr.timestamp - prev.timestamp
                    }
                }
            } else if (points.size == 1) {
                maxSpeed = points[0].speed
            }

            val resolvedDuration = if (pruneAfterTimestampEpochMs != null) {
                val croppedActive = dashboardActiveDurationFromPoints(points)
                    ?: (points.last().timestamp - ride.startTime).coerceAtLeast(0L)
                croppedActive.coerceAtMost(finalDuration)
            } else {
                finalDuration
            }
            val resolvedDistance = if (pruneAfterTimestampEpochMs != null && ride.trackingAlgorithmVersion == 2) {
                points.last().cumulativeDistanceMeters
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                    ?.coerceAtMost(finalDistance)
                    ?: finalDistance
            } else {
                finalDistance
            }

            // Keep the distance filtered by TrackingManager; recomputing raw point-to-point
            // distance here would count GPS drift and movement recorded during pauses.
            if (ride.trackingAlgorithmVersion == 2) {
                activeTimeMs = resolvedDuration
                maxSpeed = ride.postRideCalculation?.maxSpeed ?: 0f
            } else if (pruneAfterTimestampEpochMs != null) {
                activeTimeMs = activeTimeMs.coerceAtMost(resolvedDuration)
            }
            val avgSpeed = if (activeTimeMs > 0) (resolvedDistance / (activeTimeMs / 1000f)).toFloat() else 0f

            val persona = RideUtils.personaFromStoredName(ride.persona)
            val newTitle = if (RideUtils.isGeneratedTitle(ride.title, ride.startTime, persona)) {
                RideUtils.getDefaultTitle(ride.startTime, persona, maxSpeed * 3.6f)
            } else ride.title

            val finishedAt = if (pruneAfterTimestampEpochMs != null) {
                minOf(System.currentTimeMillis(), points.last().timestamp.coerceAtLeast(ride.startTime))
            } else {
                System.currentTimeMillis()
            }
            val calc = `in`.shvms.trackme.data.local.entity.PostRideCalculation(
                distance = resolvedDistance,
                maxSpeed = maxSpeed,
                avgSpeed = avgSpeed,
                pauseDuration = (finishedAt - ride.startTime - activeTimeMs).coerceAtLeast(0L),
                rawPointCount = points.size,
                elevationGainMeters = `in`.shvms.trackme.domain.processor.calculateElevationGainMeters(points),
            )
            
            // TASK-232: the largest roster seen while this ride was being recorded is what a
            // rider means by "how many of us rode". Only ever grows, and only while the ride was
            // already marked as a group ride -- joining a group after a solo ride does not
            // retroactively make it one.
            // As it stood when the ride ended: a Live ride hosted here is closed by now.
            val groupRiderCount = if (ride.wasGroupRide && groupAtRideEnd.isActive) {
                maxOf(ride.groupRiderCount ?: 0, groupAtRideEnd.roster.size).takeIf { it > 0 }
            } else {
                ride.groupRiderCount
            }

            val normalizedIntervals = `in`.shvms.trackme.domain.live.LiveShareIntervals.normalize(
                intervals = liveShareIntervals,
                minStartMillis = ride.startTime,
                maxEndMillis = finishedAt,
            )
            val liveShareMode = `in`.shvms.trackme.domain.live.LiveShareIntervals.resolveMode(
                rideStartMillis = ride.startTime,
                rideEndMillis = finishedAt,
                intervals = normalizedIntervals,
            )
            val liveShareIntervalsJson = `in`.shvms.trackme.domain.live.LiveShareIntervals.serialize(normalizedIntervals)

            val finishedRide = ride.copy(
                endTime = finishedAt,
                title = newTitle,
                isBroadcasted = ride.isBroadcasted || liveShareMode != null,
                liveShareMode = liveShareMode ?: ride.liveShareMode,
                liveShareIntervalsJson = liveShareIntervalsJson ?: ride.liveShareIntervalsJson,
                postRideCalculation = calc,
                groupRiderCount = groupRiderCount,
            ).let {
                `in`.shvms.trackme.data.local.withDashboardMetadata(
                    it,
                    activeTimeMs,
                    points.size,
                    `in`.shvms.trackme.data.local.dashboardRoutePolylineFromPoints(points),
                    `in`.shvms.trackme.domain.`import`.RideContentHash.of(points),
                )
            }
            rideDao.updateRide(finishedRide)
            
            `in`.shvms.trackme.analytics.AnalyticsManager.trackRideCompleted(
                rideId = rideId.toString(),
                durationSeconds = activeTimeMs / 1000L,
                distanceKm = resolvedDistance / 1000.0,
                persona = finishedRide.persona,
                sourceKind = finishedRide.source,
            )

            // A1: shared good-ride hook. Fold the just-saved ride into the aggregate store.
            // Best-effort and idempotent (keyed by ride ID) — must NEVER fail ride saving.
            // The returned RideStatsTransition is what B1 (reveal) / B2 (recap) / B3 (streak)
            // will consume.
            // Decision (decision_log 2026-07-20): NEVER credit sub-threshold "junk" rides to
            // retention stats, even when the user chose to keep them (discardNearEmptyRide=false).
            // Mirror iOS's guard so the eligibility rule is identical on both platforms.
            val isJunkRide = resolvedDistance < JUNK_RIDE_DISTANCE_METERS &&
                activeTimeMs < JUNK_RIDE_DURATION_MILLIS
            if (!isJunkRide) {
                try {
                    val app = application as? TrackMeApp
                    val transition = app?.rideStatsStore?.recordGoodRide(
                        `in`.shvms.trackme.domain.stats.GoodRideSummary(
                            rideId = rideId,
                            finishedAtMillis = finishedRide.endTime ?: finishedAt,
                            durationMillis = activeTimeMs,
                            distanceMeters = resolvedDistance
                        )
                    )
                    // B1: pick the bounded reveal from the transition and persist it as a durable
                    // one-shot. Home consumes it once when foreground; presentation + telemetry
                    // happen there, never here. Skipped for idempotent replays (select -> null).
                    if (transition != null) {
                        `in`.shvms.trackme.domain.stats.RevealSelector.select(transition)?.let { reveal ->
                            app.pendingRevealStore.put(reveal)
                            // SCOPE_1.8.9 §13: the pending store is a one-shot that Home consumes and
                            // clears. The ride row is where The Award reads it back at export time,
                            // and this is the only moment the answer exists to be written.
                            rideDao.setEarnedReveal(
                                rideId = rideId,
                                kind = reveal.kind.name,
                                previousBest = `in`.shvms.trackme.domain.stats.previousBestFor(reveal.kind, transition),
                                milestoneCount = reveal.milestoneRideCount,
                            )
                        }
                        // B3: the streak state machine transitions only on the first ride of a
                        // week — emit weekly_streak_updated then (an attempt-accurate state
                        // event; `froze` = a single missed week was auto-forgiven this rollover).
                        if (transition.isFirstRideOfWeek) {
                            `in`.shvms.trackme.analytics.AnalyticsManager.trackWeeklyStreakUpdated(
                                streakWeeks = transition.streakWeeks,
                                froze = transition.streakFroze
                            )
                        }
                    }
                } catch (t: Throwable) {
                    (application as? TrackMeApp)?.errorLogger?.recordException(t)
                }
            }

            val gpsProcessor = `in`.shvms.trackme.domain.processor.DefaultGPSProcessor()
            // V2 returns immediately inside the legacy processor; V1 always receives its existing
            // cleanup. The removed debug switch could not affect V2 and therefore made a false claim.
            gpsProcessor.processRide(rideId, rideDao, isEnabled = true)

            // TASK-422 Slice 2b: bring stored awards up to date once the ride's final distance and
            // moving time are settled. achievement_earned fires for this ride only, and nothing new
            // is awarded until the phone holds the whole history ("Wait", SCOPE_1.9.6 §4).
            try {
                (application as TrackMeApp).achievementSync.rideSaved(rideId)
            } catch (t: Throwable) {
                (application as? TrackMeApp)?.errorLogger?.recordException(t)
            }

            if (BuildConfig.DEBUG && trackingV2Live != null && trackingV2Final != null) {
                val v1FinalDistance = rideDao.getRideWithPointsById(rideId)
                    ?.ride
                    ?.postRideCalculation
                    ?.distance
                    ?: finalDistance
                trackingManager.completeTrackingV2(
                    TrackingV2DebugComparison(
                        rideId = rideId,
                        v1LiveDistanceMeters = finalDistance,
                        v1FinalDistanceMeters = v1FinalDistance,
                        v2Live = trackingV2Live,
                        v2Final = trackingV2Final,
                        v1Diagnostics = trackingV1Diagnostics,
                    )
                )
            }

            val app = application as TrackMeApp
            app.firestoreSyncManager.uploadRide(rideId)

            if (autoEndDwellMinutes != null) {
                AnalyticsManager.trackHandsFreeRideAutoEnded(
                    dwellMinutes = autoEndDwellMinutes,
                    croppedPoints = croppedPoints,
                    wasGpsThrottled = wasGpsThrottledAtAutoEnd,
                )
            }
            
            val bcastIntent = Intent("in.shvms.trackme.RIDE_SAVED").setPackage(packageName)
            sendBroadcast(bcastIntent)
        }
    }

    private fun showStorageLowNotification() {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val strings = appStrings()
        val warningNotification = NotificationCompat.Builder(this, SYNC_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_trackme)
            .setContentTitle(strings.notifStorageLowTitle)
            .setContentText(strings.notifStorageLowText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        notificationManager.notify(STORAGE_WARNING_NOTIFICATION_ID, warningNotification)
    }

    private fun formatTrackingNotificationDuration(durationMillis: Long): String =
        formatTrackingNotificationDurationValue(durationMillis)

    companion object {
        private const val UNKNOWN_ACCURACY_METERS = 100f
        const val ACTION_START_OR_RESUME_SERVICE = "ACTION_START_OR_RESUME_SERVICE"
        const val ACTION_PAUSE_SERVICE = "ACTION_PAUSE_SERVICE"
        const val ACTION_STOP_SERVICE = "ACTION_STOP_SERVICE"
        const val ACTION_STOP_STANDBY = "ACTION_STOP_STANDBY"
        const val ACTION_DISCARD_NEAR_EMPTY_RIDE = "ACTION_DISCARD_NEAR_EMPTY_RIDE"
        const val ACTION_DISCARD_AND_ARM_STANDBY = "ACTION_DISCARD_AND_ARM_STANDBY"
        const val ACTION_ARM_STANDBY_FROM_HOME = "ACTION_ARM_STANDBY_FROM_HOME"
        const val MAX_STANDBY_DURATION_MS = 2 * 60 * 60 * 1000L

        /** §4.6: presence composes with the recorder rather than replacing it. */
        const val ACTION_START_GROUP_PRESENCE = "ACTION_START_GROUP_PRESENCE"
        const val ACTION_STOP_GROUP_PRESENCE = "ACTION_STOP_GROUP_PRESENCE"
        const val JUNK_RIDE_DISTANCE_METERS = 10.0
        const val JUNK_RIDE_DURATION_MILLIS = 2 * 60 * 1000L
        const val SHORT_TEST_DISTANCE_METERS = 50.0
        const val SHORT_TEST_DURATION_MILLIS = 90 * 1000L
        const val NOTIFICATION_ID = 1
        /** Notification accent. Primary40 — the brand cyan at the tone that reads on both shades. */
        const val NOTIFICATION_ACCENT = 0xFF00658D.toInt()

        const val CHANNEL_ID = "tracking_channel"
        const val SYNC_CHANNEL_ID = "sync_channel"
        const val STORAGE_WARNING_NOTIFICATION_ID = 4
        const val READY_FOR_NEXT_TRIP_NOTIFICATION_ID = 5
        /** Request code of the notification body's open-Home intent; the Start action uses the notification id. */
        const val READY_FOR_NEXT_TRIP_OPEN_REQUEST_CODE = 5_001

        /** The two intents of "Ready for next trip": [open] for the body, [start] for the Start button. */
        internal class ReadyForNextTripIntents(val open: android.content.Intent, val start: android.content.Intent)

        internal fun readyForNextTripIntents(context: android.content.Context): ReadyForNextTripIntents {
            val open = android.content.Intent(context, `in`.shvms.trackme.MainActivity::class.java).apply {
                flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val start = android.content.Intent(context, `in`.shvms.trackme.MainActivity::class.java).apply {
                action = `in`.shvms.trackme.domain.quickstart.QuickStartRequest.ACTION
                putExtra(
                    `in`.shvms.trackme.domain.quickstart.QuickStartRequest.EXTRA_PERSONA,
                    `in`.shvms.trackme.domain.model.RidePersona.AUTO.name,
                )
                putExtra(
                    `in`.shvms.trackme.domain.quickstart.QuickStartRequest.EXTRA_SOURCE,
                    `in`.shvms.trackme.domain.quickstart.QuickStartRequest.Source.SHORTCUT.name,
                )
                flags = android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return ReadyForNextTripIntents(open, start)
        }
        const val GPS_LOSS_TIMEOUT_MS = 15_000L
        const val STATIONARY_GPS_LOSS_TIMEOUT_MS = 45_000L
        const val GPS_PAUSE_TELEMETRY_DEBOUNCE_MS = 60_000L
        const val NOTIFICATION_UPDATE_INTERVAL_MS = 15_000L
        const val NOTIFICATION_DISTANCE_DELTA_METERS = 25f
        const val TRACKING_PREFS = "trackme_prefs"
        const val ACTIVE_TRACKING_SESSION_KEY = "active_tracking_session"
        const val PAUSED_TRACKING_SESSION_KEY = "paused_tracking_session"
        private const val ACTIVE_LIVE_SHARE_INTERVALS_KEY = "active_live_share_intervals_json"
        private const val ACTIVE_LIVE_SHARE_OPEN_START_KEY = "active_live_share_open_start_ms"

        @Volatile
        var isRunning: Boolean = false
            private set

        /** Whether the running service is sending this phone's position to a group between rides. */
        @Volatile
        var isPresenceOn: Boolean = false
            private set

        @Volatile
        var activeRideId: Long? = null
            private set
    }
}
