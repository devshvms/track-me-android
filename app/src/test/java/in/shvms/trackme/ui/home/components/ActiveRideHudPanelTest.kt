package `in`.shvms.trackme.ui.home.components

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveRideStatus
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.home.LiveRideMetricFormatter
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class,
    sdk = [34],
    qualifiers = "w411dp-h891dp",
)
class ActiveRideHudPanelTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    @Test
    fun formatterComputesAverageSpeedAndPaceAndGpsLabel() {
        assertEquals("0.0 km/h", LiveRideMetricFormatter.averageSpeedText(0f, 0L, imperial = false))
        assertEquals("--:-- /km", LiveRideMetricFormatter.averagePaceText(0f, 0L, imperial = false))
        assertEquals("--:-- /mi", LiveRideMetricFormatter.averagePaceText(0f, 0L, imperial = true))
        // 5,000 m in 1,000 s = 5 m/s -> 18.0 km/h, 3:20 /km, 5:21 /mi
        assertEquals("18.0 km/h", LiveRideMetricFormatter.averageSpeedText(5_000f, 1_000_000L, imperial = false))
        assertEquals("3:20 /km", LiveRideMetricFormatter.averagePaceText(5_000f, 1_000_000L, imperial = false))
        assertEquals("11.2 mph", LiveRideMetricFormatter.averageSpeedText(5_000f, 1_000_000L, imperial = true))
        assertEquals("5:21 /mi", LiveRideMetricFormatter.averagePaceText(5_000f, 1_000_000L, imperial = true))
        assertEquals("5:21 /mi", LiveRideMetricFormatter.pace(5f, imperial = true))
        assertEquals("GPS", LiveRideMetricFormatter.gpsAccuracyLabel(null, imperial = false))
        assertEquals("GPS", LiveRideMetricFormatter.gpsAccuracyLabel(-1f, imperial = false))
        assertEquals("GPS ±6 m", LiveRideMetricFormatter.gpsAccuracyLabel(5.7f, imperial = false))
        assertEquals("GPS ±19 ft", LiveRideMetricFormatter.gpsAccuracyLabel(5.7f, imperial = true))
    }

    @Test
    fun gpsSignalColorUsesGreenYellowRedThresholds() {
        assertEquals(RideHudLiveGreen, gpsSignalColor(6.0f))
        assertEquals(RideHudLiveGreen, gpsSignalColor(15.0f))
        assertEquals(RideHudWarnAmber, gpsSignalColor(15.1f))
        assertEquals(RideHudWarnAmber, gpsSignalColor(30.0f))
        assertEquals(RideHudRed, gpsSignalColor(30.1f))
        assertEquals(RideHudRed, gpsSignalColor(null))
        assertEquals(RideHudRed, gpsSignalColor(0f))
    }

    @Test
    fun mapStatusColumnMatchesCanvasCompactPillsAndIconLiveChip() {
        val strings = AppStrings()
        var shareOpens = 0
        composeRule.setContent {
            ActiveRideMapStatusColumn(
                trackingState = TrackingState.PAUSED,
                gpsAccuracyMeters = 7.4f,
                imperialUnits = false,
                timeSinceLastGps = 200L,
                isAutoPaused = false,
                autoPauseEnabled = true,
                autoTripChainingEnabled = false,
                isCurrentRideAutoStarted = false,
                isOffline = false,
                groupPresencePillShown = false,
                pipEligible = false,
                onEnterPiP = null,
                liveRideEnabled = true,
                liveRideState = LiveRideState(
                    status = LiveRideStatus.ACTIVE,
                    activity = LiveRideActivity.WALK,
                    ridersCount = 2,
                    watchersCount = 3,
                ),
                liveShareState = LiveShareState(),
                showBackToBroadcastPill = false,
                onOpenLiveRideSheet = { shareOpens++ },
                onSendShare = {},
                onBackToBroadcastHud = {},
            )
        }

        // Compact GPS pill (no ±m on screen; accuracy kept in contentDescription).
        composeRule.onNodeWithText("GPS").assertExists()
        composeRule.onAllNodesWithText("GPS ±7 m").assertCountEquals(0)
        composeRule.onNodeWithContentDescription("GPS ±7 m").assertExists()
        // No "Auto-pause" or "Hands-free" text pills.
        composeRule.onAllNodesWithText(strings.autoPauseLabel).assertCountEquals(0)
        composeRule.onAllNodesWithText(strings.hudHandsFreePill).assertCountEquals(0)
        // Pause icon present only while paused; hands-free icon conveys localized off state in a11y.
        composeRule.onNodeWithContentDescription(strings.statusPaused).assertExists()
        composeRule.onNodeWithContentDescription("${strings.hudHandsFreePill}, ${strings.reminderOff}").assertExists()
        // Live chip shows numeric icons (no "2 walking · 3 watching" text); full sentence in a11y.
        composeRule.onAllNodesWithText("2 walking · 3 watching").assertCountEquals(0)
        composeRule.onNodeWithText("2").assertExists()
        composeRule.onNodeWithText("3").assertExists()
        composeRule.onNodeWithContentDescription("2 walking · 3 watching").performClick()
        composeRule.runOnIdle { assertEquals(1, shareOpens) }
    }

    @Test
    fun walkPersonaShowsPaceAndAveragePaceNeverSpeed() {
        val strings = AppStrings()
        var shareOpens = 0
        composeRule.setContent {
            ActiveRideHudPanel(
                trackingState = TrackingState.TRACKING,
                distanceText = "2.50 km",
                durationText = "00:25:00",
                elapsedDurationText = "00:26:00",
                speedText = "6.0 km/h",
                avgSpeedText = "5.8 km/h",
                paceText = "10:00 /km",
                avgPaceText = "10:20 /km",
                rideStartTimeMillis = 1_735_000_000_000L,
                selectedPersona = RidePersona.WALK,
                isAutoPaused = false,
                timeSinceLastGps = 100L,
                liveShareState = LiveShareState(),
                isAuthenticated = true,
                liveShareAuthRequired = strings.liveShareAuthRequired,
                onPauseToggle = {},
                onStopRide = {},
                onStartShare = {},
                onStopShare = {},
                onSendShare = {},
                onCopyShare = {},
                liveRideEnabled = true,
                liveRideState = LiveRideState(status = LiveRideStatus.ACTIVE),
                onOpenLiveRideSheet = { shareOpens++ },
            )
        }

        composeRule.onNodeWithText(strings.personaWalk, substring = true).assertExists()
        composeRule.onNodeWithText(strings.duration).assertExists()
        composeRule.onNodeWithText("00:25:00").assertExists()
        composeRule.onNodeWithText(strings.distance).assertExists()
        composeRule.onNodeWithText("2.50 km").assertExists()
        composeRule.onNodeWithText("10:00 /km").assertExists()
        composeRule.onNodeWithText("10:20 /km").assertExists()
        composeRule.onAllNodesWithText("6.0 km/h").assertCountEquals(0)
        composeRule.onAllNodesWithText("5.8 km/h").assertCountEquals(0)
        composeRule.onNodeWithContentDescription(strings.pauseTracking).assertExists()
        composeRule.onNodeWithContentDescription(strings.stopTracking).assertExists()

        composeRule.onNodeWithContentDescription(strings.liveRideTitle).performClick()
        composeRule.runOnIdle { assertEquals(1, shareOpens) }
    }

    @Test
    fun cyclePersonaShowsSpeedAndAverageSpeedNeverPace() {
        val strings = AppStrings()
        composeRule.setContent {
            ActiveRideHudPanel(
                trackingState = TrackingState.PAUSED,
                distanceText = "14.20 km",
                durationText = "00:40:00",
                elapsedDurationText = "00:42:00",
                speedText = "24.5 km/h",
                avgSpeedText = "21.3 km/h",
                paceText = "2:27 /km",
                avgPaceText = "2:49 /km",
                selectedPersona = RidePersona.CYCLING,
                isAutoPaused = false,
                timeSinceLastGps = 100L,
                liveShareState = LiveShareState(),
                isAuthenticated = true,
                liveShareAuthRequired = strings.liveShareAuthRequired,
                onPauseToggle = {},
                onStopRide = {},
                onStartShare = {},
                onStopShare = {},
                onSendShare = {},
                onCopyShare = {},
            )
        }

        composeRule.onNodeWithText(strings.personaCycling, substring = true).assertExists()
        composeRule.onNodeWithText("24.5 km/h").assertExists()
        composeRule.onNodeWithText("21.3 km/h").assertExists()
        composeRule.onAllNodesWithText("2:27 /km").assertCountEquals(0)
        composeRule.onAllNodesWithText("2:49 /km").assertCountEquals(0)
        composeRule.onNodeWithContentDescription(strings.resumeTracking).assertExists()
        composeRule.onNodeWithContentDescription(strings.stopTracking).assertExists()
    }

    @Test
    fun runUsesPaceWhileBikeAndCarUseSpeedAndHudStringsFormatAcross7Locales() {
        SUPPORTED_LANGUAGE_CODES.forEach { lang ->
            val localized = getAppStrings(lang)
            assertTrue(localized.hudHandsFreePill.isNotBlank())
            assertTrue(localized.hudSlideToFinish.isNotBlank())
            assertTrue(localized.hudResumeLabel.isNotBlank())
            val started = String.format(java.util.Locale.US, localized.hudStartedAt, "08:15")
            assertTrue(started.contains("08:15"))
            assertTrue(!started.contains("%1\$s"))
        }

        val strings = AppStrings()
        val persona = androidx.compose.runtime.mutableStateOf(RidePersona.RUN)
        composeRule.setContent {
            ActiveRideHudPanel(
                trackingState = TrackingState.TRACKING,
                distanceText = "5.00 km",
                durationText = "00:25:00",
                elapsedDurationText = "00:25:00",
                speedText = "12.0 km/h",
                avgSpeedText = "11.5 km/h",
                paceText = "5:00 /km",
                avgPaceText = "5:13 /km",
                rideStartTimeMillis = 1_735_000_000_000L,
                selectedPersona = persona.value,
                isAutoPaused = false,
                timeSinceLastGps = 100L,
                liveShareState = LiveShareState(),
                isAuthenticated = true,
                liveShareAuthRequired = strings.liveShareAuthRequired,
                onPauseToggle = {},
                onStopRide = {},
                onStartShare = {},
                onStopShare = {},
                onSendShare = {},
                onCopyShare = {},
            )
        }
        composeRule.onNodeWithText("5:00 /km").assertExists()
        composeRule.onAllNodesWithText("12.0 km/h").assertCountEquals(0)

        composeRule.runOnIdle { persona.value = RidePersona.BIKE_DRIVE }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("12.0 km/h").assertExists()
        composeRule.onAllNodesWithText("5:00 /km").assertCountEquals(0)

        composeRule.runOnIdle { persona.value = RidePersona.CAR_DRIVE }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("12.0 km/h").assertExists()
        composeRule.onAllNodesWithText("5:00 /km").assertCountEquals(0)
    }

    @Test
    fun sharePillShowsGreenShareWhenOffAndBlueBroadcastWhenLive() {
        val strings = AppStrings()
        val live = androidx.compose.runtime.mutableStateOf(false)
        var taps = 0
        composeRule.setContent {
            LiveRideSharePill(
                isLive = live.value,
                shareLabel = strings.share,
                accessibilityLabel = strings.liveRideTitle,
                onClick = { taps++ },
            )
        }
        composeRule.onNodeWithText(strings.share).assertExists().performClick()
        composeRule.runOnIdle { assertEquals(1, taps) }
        composeRule.runOnIdle { live.value = true }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(strings.share).assertCountEquals(0)
        composeRule.onNodeWithContentDescription(strings.liveRideTitle).performClick()
        composeRule.runOnIdle { assertEquals(2, taps) }
    }

    @Test
    fun handsFreeOffUsesLocalizedStateInGerman() {
        val de = getAppStrings("de")
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides de) {
                ActiveRideMapStatusColumn(
                    trackingState = TrackingState.TRACKING,
                    gpsAccuracyMeters = 8f,
                    imperialUnits = false,
                    timeSinceLastGps = 100L,
                    isAutoPaused = false,
                    autoPauseEnabled = true,
                    autoTripChainingEnabled = false,
                    isCurrentRideAutoStarted = false,
                    isOffline = false,
                    groupPresencePillShown = false,
                    pipEligible = false,
                    onEnterPiP = null,
                    liveRideEnabled = false,
                    liveRideState = LiveRideState(),
                    liveShareState = LiveShareState(),
                    showBackToBroadcastPill = false,
                    onOpenLiveRideSheet = null,
                    onSendShare = {},
                    onBackToBroadcastHud = {},
                )
            }
        }
        composeRule.onNodeWithContentDescription("${de.hudHandsFreePill}, ${de.reminderOff}").assertExists()
        composeRule.onNodeWithContentDescription("${de.hudHandsFreePill}, off").assertDoesNotExist()
    }

    @Test
    fun autoPausedTrackingShowsResumeActionAndTriggersCallback() {
        val strings = AppStrings()
        var taps = 0
        composeRule.setContent {
            ActiveRideHudPanel(
                trackingState = TrackingState.TRACKING,
                distanceText = "1.20 km",
                durationText = "00:10:00",
                elapsedDurationText = "00:11:00",
                speedText = "0.0 km/h",
                avgSpeedText = "7.2 km/h",
                paceText = "--:-- /km",
                avgPaceText = "8:20 /km",
                rideStartTimeMillis = 1_735_000_000_000L,
                selectedPersona = RidePersona.WALK,
                isAutoPaused = true,
                timeSinceLastGps = 100L,
                liveShareState = LiveShareState(),
                isAuthenticated = true,
                liveShareAuthRequired = strings.liveShareAuthRequired,
                onPauseToggle = { taps++ },
                onStopRide = {},
                onStartShare = {},
                onStopShare = {},
                onSendShare = {},
                onCopyShare = {},
            )
        }
        composeRule.onNodeWithContentDescription(strings.pauseTracking).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(strings.resumeTracking).assertExists().performClick()
        composeRule.runOnIdle { assertEquals(1, taps) }
    }

    @Test
    fun narrow320dpWithLargeFontAndLongLocaleKeepsPauseUnobstructedAndDistinguishesDrag() {
        val es = getAppStrings("es")
        var stops = 0
        var pauses = 0
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalAppStrings provides es,
                LocalDensity provides Density(base.density, fontScale = 1.3f),
            ) {
                ActiveRideHudPanel(
                    trackingState = TrackingState.TRACKING,
                    distanceText = "2.50 km",
                    durationText = "00:25:00",
                    elapsedDurationText = "00:26:00",
                    speedText = "6.0 km/h",
                    avgSpeedText = "5.8 km/h",
                    paceText = "10:00 /km",
                    avgPaceText = "10:20 /km",
                    rideStartTimeMillis = 1_735_000_000_000L,
                    selectedPersona = RidePersona.WALK,
                    isAutoPaused = false,
                    timeSinceLastGps = 100L,
                    liveShareState = LiveShareState(),
                    isAuthenticated = true,
                    liveShareAuthRequired = es.liveShareAuthRequired,
                    onPauseToggle = { pauses++ },
                    onStopRide = { stops++ },
                    onStartShare = {},
                    onStopShare = {},
                    onSendShare = {},
                    onCopyShare = {},
                    liveRideEnabled = true,
                    liveRideState = LiveRideState(status = LiveRideStatus.IDLE),
                    onOpenLiveRideSheet = {},
                    modifier = Modifier.width(320.dp),
                )
            }
        }

        val pauseBounds = composeRule.onNodeWithContentDescription(es.pauseTracking).getUnclippedBoundsInRoot()
        val pauseWidthDp = pauseBounds.right - pauseBounds.left
        assertTrue("Expected unobstructed pause width >= 48dp at 320dp, got $pauseWidthDp", pauseWidthDp >= 48.dp)

        // Pause remains directly tappable at 320dp with large font and Spanish Share label.
        composeRule.onNodeWithContentDescription(es.pauseTracking).performClick()
        composeRule.runOnIdle { assertEquals(1, pauses) }

        composeRule.mainClock.autoAdvance = false

        // Short accidental drag must not stop the ride.
        val stopNode = composeRule.onNodeWithContentDescription(es.stopTracking)
        stopNode.performTouchInput {
            down(center)
            moveBy(Offset(-10f, 0f))
            moveBy(Offset(-10f, 0f))
            up()
        }
        composeRule.mainClock.advanceTimeBy(700L)
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(0, stops) }

        // Deliberate full slide (in steps to cross touch slop + threshold) stops the ride.
        stopNode.performTouchInput {
            down(center)
            repeat(12) {
                moveBy(Offset(-20f, 0f))
            }
            up()
        }
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(1, stops) }
    }
}
