package `in`.shvms.trackme.analytics

/**
 * TASK-445 (SCOPE_1.9.7 C2 step 2) — Cross-platform week-1 onboarding, permission, and first-fix
 * funnel contract.
 *
 * Event names, property keys, and enum/bucket values are kept identical with iOS
 * (`Week1FunnelTelemetry.swift`). Properties carry enums, booleans, and coarse buckets only:
 * zero PII, zero coordinates, zero place names.
 */
object Week1FunnelTelemetry {

    const val EVENT_ONBOARDING_STEP_VIEWED = "onboarding_step_viewed"
    const val EVENT_LOCATION_PERMISSION_RESULT = "location_permission_result"
    const val EVENT_NOTIFICATION_PERMISSION_RESULT = "notification_permission_result"
    const val EVENT_RIDE_FIRST_FIX = "ride_first_fix"
    const val EVENT_RIDE_NO_FIX = "ride_no_fix"

    enum class OnboardingStep(val id: String, val index: Int) {
        WELCOME("welcome", 0),
        TOUR("tour", 1),
        SETUP("setup", 2);

        companion object {
            fun fromIndex(index: Int): OnboardingStep? = entries.firstOrNull { it.index == index }
        }
    }

    enum class LocationPermissionResult(val wire: String) {
        PRECISE("precise"),
        APPROXIMATE("approximate"),
        DENIED("denied"),
        DENIED_PERMANENTLY("denied_permanently"),
    }

    enum class BackgroundLocationState(val wire: String) {
        GRANTED("granted"),
        DENIED("denied"),
        NOT_ASKED("not_asked"),
    }

    enum class PermissionSurface(val wire: String) {
        ONBOARDING("onboarding"),
        START("start"),
        SETTINGS_RETURN("settings_return"),
    }

    enum class NotificationPermissionResult(val wire: String) {
        GRANTED("granted"),
        DENIED("denied"),
        NOT_REQUIRED("not_required"),
    }

    enum class WaitBucket(val wire: String) {
        LT_5S("lt5s"),
        S_5_15("5_15s"),
        S_15_30("15_30s"),
        S_30_60("30_60s"),
        GT_60S("gt60s");

        companion object {
            fun fromMillis(elapsedMillis: Long): WaitBucket = when {
                elapsedMillis < 5_000L -> LT_5S
                elapsedMillis < 15_000L -> S_5_15
                elapsedMillis < 30_000L -> S_15_30
                elapsedMillis < 60_000L -> S_30_60
                else -> GT_60S
            }
        }
    }

    enum class AccuracyBucket(val wire: String) {
        LE_10M("le10m"),
        M_10_30("10_30m"),
        M_30_100("30_100m"),
        GT_100M("gt100m");

        companion object {
            fun fromMeters(accuracyMeters: Float): AccuracyBucket {
                if (!accuracyMeters.isFinite() || accuracyMeters < 0f) return GT_100M
                return when {
                    accuracyMeters <= 10f -> LE_10M
                    accuracyMeters <= 30f -> M_10_30
                    accuracyMeters <= 100f -> M_30_100
                    else -> GT_100M
                }
            }
        }
    }

    data class LocationResumeDecision(
        val observedWire: String,
        val emitResult: LocationPermissionResult?,
    )

    fun classifyLocationPermission(
        fineGranted: Boolean,
        coarseGranted: Boolean,
        hasAskedBefore: Boolean,
        shouldShowRationale: Boolean,
    ): LocationPermissionResult = when {
        fineGranted -> LocationPermissionResult.PRECISE
        coarseGranted -> LocationPermissionResult.APPROXIMATE
        hasAskedBefore && !shouldShowRationale -> LocationPermissionResult.DENIED_PERMANENTLY
        else -> LocationPermissionResult.DENIED
    }

    /**
     * Evaluates an ON_RESUME permission check against the last observed state so a first denial
     * never misclassifies an unchanged resume as `denied_permanently`.
     */
    fun resolveLocationResumeChange(
        lastObservedWire: String?,
        fineGranted: Boolean,
        coarseGranted: Boolean,
        hasAskedBefore: Boolean,
        shouldShowRationale: Boolean,
    ): LocationResumeDecision? {
        if (lastObservedWire == null) return null
        val current = classifyLocationPermission(
            fineGranted = fineGranted,
            coarseGranted = coarseGranted,
            hasAskedBefore = hasAskedBefore,
            shouldShowRationale = shouldShowRationale,
        )
        return if (current.wire != lastObservedWire) {
            LocationResumeDecision(observedWire = current.wire, emitResult = current)
        } else {
            LocationResumeDecision(observedWire = lastObservedWire, emitResult = null)
        }
    }

    /**
     * The wait clock for a ride restored after process death, rebuilt from the ride's own start
     * time. A new ride starts the clock and stamps `startTime` together, so the wait before the
     * restart still counts toward `ride_first_fix` / `ride_no_fix`. A wall clock set backwards
     * counts as no time elapsed rather than a negative wait.
     */
    fun restoredWaitBaselineElapsedMs(
        nowElapsedMs: Long,
        nowWallMs: Long,
        rideStartWallMs: Long,
    ): Long = nowElapsedMs - (nowWallMs - rideStartWallMs).coerceAtLeast(0L)

    fun onboardingStepViewedProperties(step: String, stepIndex: Int): Map<String, Any> = mapOf(
        "step" to step,
        "step_index" to stepIndex,
    )

    fun locationPermissionResultProperties(
        result: LocationPermissionResult,
        background: BackgroundLocationState,
        surface: PermissionSurface,
    ): Map<String, Any> = mapOf(
        "result" to result.wire,
        "background" to background.wire,
        "surface" to surface.wire,
    )

    fun notificationPermissionResultProperties(
        result: NotificationPermissionResult,
        surface: PermissionSurface,
    ): Map<String, Any> = mapOf(
        "result" to result.wire,
        "surface" to surface.wire,
    )

    fun rideFirstFixProperties(
        waitMillis: Long,
        accuracyMeters: Float,
        isFirstRide: Boolean,
    ): Map<String, Any> = mapOf(
        "wait_bucket" to WaitBucket.fromMillis(waitMillis).wire,
        "accuracy_bucket" to AccuracyBucket.fromMeters(accuracyMeters).wire,
        "is_first_ride" to isFirstRide,
    )

    fun rideNoFixProperties(
        waitedMillis: Long,
        isFirstRide: Boolean,
    ): Map<String, Any> = mapOf(
        "waited_bucket" to WaitBucket.fromMillis(waitedMillis).wire,
        "is_first_ride" to isFirstRide,
    )
}
