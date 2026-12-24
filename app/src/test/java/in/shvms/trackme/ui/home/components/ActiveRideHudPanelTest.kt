package `in`.shvms.trackme.ui.home.components

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveRideStatus
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.home.LiveRideMetricFormatter
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Assert.assertEquals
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
        assertEquals("--:-- /km", LiveRideMetricFormatter.averagePaceText(0f, 0L))
        // 5,000 m in 1,000 s = 5 m/s -> 18.0 km/h, 3:20 /km
        assertEquals("18.0 km/h", LiveRideMetricFormatter.averageSpeedText(5_000f, 1_000_000L, imperial = false))
        assertEquals("3:20 /km", LiveRideMetricFormatter.averagePaceText(5_000f, 1_000_000L))
        assertEquals("GPS", LiveRideMetricFormatter.gpsAccuracyLabel(null, imperial = false))
        assertEquals("GPS", LiveRideMetricFormatter.gpsAccuracyLabel(-1f, imperial = false))
        assertEquals("GPS ±6 m", LiveRideMetricFormatter.gpsAccuracyLabel(5.7f, imperial = false))
    }

    @Test
    fun mapStatusColumnShowsGpsAccuracyAutoPauseHandsFreeAndLiveChip() {
        val strings = AppStrings()
        var shareOpens = 0
        composeRule.setContent {
            ActiveRideMapStatusColumn(
                trackingState = TrackingState.TRACKING,
                gpsAccuracyMeters = 7.4f,
                imperialUnits = false,
                timeSinceLastGps = 200L,
                isAutoPaused = false,
                autoPauseEnabled = true,
                autoTripChainingEnabled = true,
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

        composeRule.onNodeWithText("GPS ±7 m").assertExists()
        composeRule.onNodeWithText(strings.autoPauseLabel).assertExists()
        composeRule.onNodeWithText(strings.hudHandsFreePill).assertExists()
        composeRule.onNodeWithText("2 walking · 3 watching").performClick()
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

        composeRule.onNodeWithText(strings.personaWalk).assertExists()
        composeRule.onNodeWithText(strings.duration).assertExists()
        composeRule.onNodeWithText("00:25:00").assertExists()
        composeRule.onNodeWithText(strings.distance).assertExists()
        composeRule.onNodeWithText("2.50 km").assertExists()
        composeRule.onNodeWithText("10:00 /km").assertExists()
        composeRule.onNodeWithText("10:20 /km").assertExists()
        composeRule.onAllNodesWithText("6.0 km/h").assertCountEquals(0)
        composeRule.onAllNodesWithText("5.8 km/h").assertCountEquals(0)
        composeRule.onNodeWithText(strings.unknownPauseLabel).assertExists()
        composeRule.onNodeWithText(strings.hudSlideToFinish).assertExists()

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

        composeRule.onNodeWithText(strings.personaCycling).assertExists()
        composeRule.onNodeWithText("24.5 km/h").assertExists()
        composeRule.onNodeWithText("21.3 km/h").assertExists()
        composeRule.onAllNodesWithText("2:27 /km").assertCountEquals(0)
        composeRule.onAllNodesWithText("2:49 /km").assertCountEquals(0)
        composeRule.onNodeWithText(strings.hudResumeLabel).assertExists()
        composeRule.onNodeWithText(strings.hudSlideToFinish).assertExists()
    }
}
