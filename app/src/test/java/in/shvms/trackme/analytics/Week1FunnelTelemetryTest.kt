package `in`.shvms.trackme.analytics

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class Week1FunnelTelemetryTest {

    private val captured = mutableListOf<Pair<String, Map<String, Any>>>()

    @Before
    fun setUp() {
        captured.clear()
        AnalyticsManager.resetFunnelTestState()
        AnalyticsManager.funnelCaptureSinkForTests = { name, props ->
            captured.add(name to props)
        }
        AnalyticsManager.funnelEnabledOverrideForTests = true
    }

    @After
    fun tearDown() {
        AnalyticsManager.resetFunnelTestState()
    }

    @Test
    fun `wait buckets match SCOPE_1_9_7 boundaries`() {
        assertEquals("lt5s", Week1FunnelTelemetry.WaitBucket.fromMillis(-100L).wire)
        assertEquals("lt5s", Week1FunnelTelemetry.WaitBucket.fromMillis(0L).wire)
        assertEquals("lt5s", Week1FunnelTelemetry.WaitBucket.fromMillis(4_999L).wire)
        assertEquals("5_15s", Week1FunnelTelemetry.WaitBucket.fromMillis(5_000L).wire)
        assertEquals("5_15s", Week1FunnelTelemetry.WaitBucket.fromMillis(14_999L).wire)
        assertEquals("15_30s", Week1FunnelTelemetry.WaitBucket.fromMillis(15_000L).wire)
        assertEquals("15_30s", Week1FunnelTelemetry.WaitBucket.fromMillis(29_999L).wire)
        assertEquals("30_60s", Week1FunnelTelemetry.WaitBucket.fromMillis(30_000L).wire)
        assertEquals("30_60s", Week1FunnelTelemetry.WaitBucket.fromMillis(59_999L).wire)
        assertEquals("gt60s", Week1FunnelTelemetry.WaitBucket.fromMillis(60_000L).wire)
        assertEquals("gt60s", Week1FunnelTelemetry.WaitBucket.fromMillis(180_000L).wire)
    }

    @Test
    fun `accuracy buckets match SCOPE_1_9_7 boundaries`() {
        assertEquals("le10m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(0f).wire)
        assertEquals("le10m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(10f).wire)
        assertEquals("10_30m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(10.1f).wire)
        assertEquals("10_30m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(30f).wire)
        assertEquals("30_100m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(30.1f).wire)
        assertEquals("30_100m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(100f).wire)
        assertEquals("gt100m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(100.1f).wire)
        assertEquals("gt100m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(-1f).wire)
        assertEquals("gt100m", Week1FunnelTelemetry.AccuracyBucket.fromMeters(Float.NaN).wire)
    }

    @Test
    fun `location permission classifier covers all four enum values`() {
        assertEquals(
            Week1FunnelTelemetry.LocationPermissionResult.PRECISE,
            Week1FunnelTelemetry.classifyLocationPermission(
                fineGranted = true,
                coarseGranted = true,
                hasAskedBefore = true,
                shouldShowRationale = false,
            ),
        )
        assertEquals(
            Week1FunnelTelemetry.LocationPermissionResult.APPROXIMATE,
            Week1FunnelTelemetry.classifyLocationPermission(
                fineGranted = false,
                coarseGranted = true,
                hasAskedBefore = true,
                shouldShowRationale = true,
            ),
        )
        assertEquals(
            Week1FunnelTelemetry.LocationPermissionResult.DENIED,
            Week1FunnelTelemetry.classifyLocationPermission(
                fineGranted = false,
                coarseGranted = false,
                hasAskedBefore = true,
                shouldShowRationale = true,
            ),
        )
        assertEquals(
            Week1FunnelTelemetry.LocationPermissionResult.DENIED_PERMANENTLY,
            Week1FunnelTelemetry.classifyLocationPermission(
                fineGranted = false,
                coarseGranted = false,
                hasAskedBefore = true,
                shouldShowRationale = false,
            ),
        )
    }

    @Test
    fun `resume resolution suppresses false denied_permanently after first denial`() {
        val unchanged = Week1FunnelTelemetry.resolveLocationResumeChange(
            lastObservedWire = "denied",
            fineGranted = false,
            coarseGranted = false,
            hasAskedBefore = true,
            shouldShowRationale = true,
        )
        assertEquals("denied", unchanged?.observedWire)
        assertEquals(null, unchanged?.emitResult)

        val grantedInSettings = Week1FunnelTelemetry.resolveLocationResumeChange(
            lastObservedWire = "denied",
            fineGranted = true,
            coarseGranted = true,
            hasAskedBefore = true,
            shouldShowRationale = false,
        )
        assertEquals("precise", grantedInSettings?.observedWire)
        assertEquals(Week1FunnelTelemetry.LocationPermissionResult.PRECISE, grantedInSettings?.emitResult)

        val neverPrompted = Week1FunnelTelemetry.resolveLocationResumeChange(
            lastObservedWire = null,
            fineGranted = false,
            coarseGranted = false,
            hasAskedBefore = false,
            shouldShowRationale = false,
        )
        assertEquals(null, neverPrompted)
    }

    @Test
    fun `a restored ride keeps the wait from before the restart`() {
        // Started 70 s ago by the wall clock; the service restarts with no fix yet.
        val now = 5_000_000L
        val baseline = Week1FunnelTelemetry.restoredWaitBaselineElapsedMs(
            nowElapsedMs = now,
            nowWallMs = 1_700_000_070_000L,
            rideStartWallMs = 1_700_000_000_000L,
        )
        assertEquals(70_000L, now - baseline)
        assertEquals(
            Week1FunnelTelemetry.WaitBucket.GT_60S,
            Week1FunnelTelemetry.WaitBucket.fromMillis(now - baseline),
        )
    }

    @Test
    fun `a wall clock set backwards restores with no elapsed wait`() {
        val baseline = Week1FunnelTelemetry.restoredWaitBaselineElapsedMs(
            nowElapsedMs = 5_000_000L,
            nowWallMs = 1_700_000_000_000L,
            rideStartWallMs = 1_700_000_030_000L,
        )
        assertEquals(5_000_000L, baseline)
    }

    @Test
    fun `onboarding step viewed fires once per step and only sends allowed keys`() {
        AnalyticsManager.trackOnboardingStepViewed("welcome", 0)
        AnalyticsManager.trackOnboardingStepViewed("welcome", 0)
        AnalyticsManager.trackOnboardingStepViewed("tour", 1)
        AnalyticsManager.trackOnboardingStepViewed("setup", 2)

        assertEquals(3, captured.size)
        assertEquals("onboarding_step_viewed", captured[0].first)
        assertEquals(setOf("step", "step_index"), captured[0].second.keys)
        assertEquals("welcome", captured[0].second["step"])
        assertEquals(0, captured[0].second["step_index"])
        assertEquals("tour", captured[1].second["step"])
        assertEquals(1, captured[1].second["step_index"])
        assertEquals("setup", captured[2].second["step"])
        assertEquals(2, captured[2].second["step_index"])
    }

    @Test
    fun `all five funnel events emit exact event names and allowed keys only`() {
        AnalyticsManager.trackOnboardingStepViewed("welcome", 0)
        AnalyticsManager.trackLocationPermissionResult(
            result = Week1FunnelTelemetry.LocationPermissionResult.PRECISE,
            background = Week1FunnelTelemetry.BackgroundLocationState.NOT_ASKED,
            surface = Week1FunnelTelemetry.PermissionSurface.ONBOARDING,
        )
        AnalyticsManager.trackNotificationPermissionResult(
            result = Week1FunnelTelemetry.NotificationPermissionResult.GRANTED,
            surface = Week1FunnelTelemetry.PermissionSurface.START,
        )
        AnalyticsManager.trackRideFirstFix(
            waitMillis = 4_200L,
            accuracyMeters = 8.5f,
            isFirstRide = true,
        )
        AnalyticsManager.trackRideNoFix(
            waitedMillis = 31_000L,
            isFirstRide = false,
        )

        assertEquals(
            listOf(
                "onboarding_step_viewed",
                "location_permission_result",
                "notification_permission_result",
                "ride_first_fix",
                "ride_no_fix",
            ),
            captured.map { it.first },
        )

        assertEquals(setOf("step", "step_index"), captured[0].second.keys)
        assertEquals(
            mapOf("result" to "precise", "background" to "not_asked", "surface" to "onboarding"),
            captured[1].second,
        )
        assertEquals(
            mapOf("result" to "granted", "surface" to "start"),
            captured[2].second,
        )
        assertEquals(
            mapOf("wait_bucket" to "lt5s", "accuracy_bucket" to "le10m", "is_first_ride" to true),
            captured[3].second,
        )
        assertEquals(
            mapOf("waited_bucket" to "30_60s", "is_first_ride" to false),
            captured[4].second,
        )
    }

    @Test
    fun `all five funnel events respect telemetry opt-out`() {
        AnalyticsManager.funnelEnabledOverrideForTests = false

        AnalyticsManager.trackOnboardingStepViewed("welcome", 0)
        AnalyticsManager.trackLocationPermissionResult(
            Week1FunnelTelemetry.LocationPermissionResult.DENIED,
            Week1FunnelTelemetry.BackgroundLocationState.NOT_ASKED,
            Week1FunnelTelemetry.PermissionSurface.START,
        )
        AnalyticsManager.trackNotificationPermissionResult(
            Week1FunnelTelemetry.NotificationPermissionResult.DENIED,
            Week1FunnelTelemetry.PermissionSurface.START,
        )
        AnalyticsManager.trackRideFirstFix(1_000L, 5f, isFirstRide = true)
        AnalyticsManager.trackRideNoFix(10_000L, isFirstRide = true)

        assertTrue(captured.isEmpty())
    }
}
