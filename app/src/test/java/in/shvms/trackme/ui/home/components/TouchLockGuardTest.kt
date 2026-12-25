package `in`.shvms.trackme.ui.home.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TASK-350 (LOCK-01): TouchLockGuardTest.
 * Verifies that the HUD Touch Lock pill transitions to locked state
 * and shields tracking controls from accidental pocket taps.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = Application::class,
    sdk = [34],
    qualifiers = "w411dp-h891dp"
)
class TouchLockGuardTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    @Test
    fun touchLockPillLocksControlsOnTap() {
        val strings = AppStrings()
        var pauseToggles = 0
        var stopRequests = 0

        composeRule.setContent {
            ActiveRideHudPanel(
                trackingState = TrackingState.TRACKING,
                distanceText = "2.4 km",
                durationText = "12:30",
                elapsedDurationText = "12:30",
                speedText = "45 km/h",
                paceText = "5:12 /km",
                selectedPersona = RidePersona.CAR_DRIVE,
                isAutoPaused = false,
                timeSinceLastGps = 500L,
                liveShareState = LiveShareState(),
                isAuthenticated = true,
                liveShareAuthRequired = "",
                onPauseToggle = { pauseToggles++ },
                onStopRide = { stopRequests++ },
                onStartShare = {},
                onStopShare = {},
                onSendShare = {},
                onCopyShare = {}
            )
        }

        // Initially unlocked: Lock icon button is displayed
        composeRule.onNodeWithContentDescription(strings.hudTouchLockPill).assertExists()

        // Tap Lock icon button
        composeRule.onNodeWithContentDescription(strings.hudTouchLockPill).performClick()
        composeRule.waitForIdle()

        // Now locked: Locked state and unlock hint overlay are displayed
        composeRule.onNodeWithContentDescription(strings.hudTouchLockedPill).assertExists()
        composeRule.onNodeWithText(strings.hudTouchUnlockHint).assertExists()

        // Verify that accidental single tap on the HUD area does not trigger pause or stop
        composeRule.onNodeWithText(strings.hudTouchUnlockHint).performClick()
        composeRule.waitForIdle()

        assertEquals(0, pauseToggles)
        assertEquals(0, stopRequests)
    }

    @Test
    fun lockedControlsDisableSemanticsAndGesturesUntilHoldUnlockThenStopOnce() {
        val strings = AppStrings()
        var pauseToggles = 0
        var stopRequests = 0
        var shareStarts = 0

        composeRule.setContent {
            ActiveRideHudPanel(
                trackingState = TrackingState.TRACKING,
                distanceText = "2.4 km",
                durationText = "12:30",
                elapsedDurationText = "12:30",
                speedText = "45 km/h",
                paceText = "5:12 /km",
                selectedPersona = RidePersona.CAR_DRIVE,
                isAutoPaused = false,
                timeSinceLastGps = 500L,
                liveShareState = LiveShareState(),
                isAuthenticated = true,
                liveShareAuthRequired = strings.liveShareAuthRequired,
                onPauseToggle = { pauseToggles++ },
                onStopRide = { stopRequests++ },
                onStartShare = { shareStarts++ },
                onStopShare = {},
                onSendShare = {},
                onCopyShare = {},
            )
        }
        // Lock HUD (with autoAdvance on so the tap recomposes TouchLockGuard immediately)
        composeRule.onNodeWithContentDescription(strings.hudTouchLockPill).performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false

        // Locked controls report disabled semantics and ignore both pointer gestures and a11y clicks.
        composeRule.onNodeWithContentDescription(strings.pauseTracking).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(strings.stopTracking).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(strings.sharePin).assertIsNotEnabled()

        val stopConfig = composeRule.onNodeWithContentDescription(strings.stopTracking).fetchSemanticsNode().config
        if (SemanticsActions.OnClick in stopConfig) {
            composeRule.onNodeWithContentDescription(strings.stopTracking)
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        composeRule.onNodeWithContentDescription(strings.stopTracking)
            .performTouchInput { swipeLeft() }
        val pauseConfig = composeRule.onNodeWithContentDescription(strings.pauseTracking).fetchSemanticsNode().config
        if (SemanticsActions.OnClick in pauseConfig) {
            composeRule.onNodeWithContentDescription(strings.pauseTracking)
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        composeRule.mainClock.advanceTimeBy(1000)
        composeRule.waitForIdle()

        assertEquals(0, pauseToggles)
        assertEquals(0, stopRequests)
        assertEquals(0, shareStarts)
        composeRule.onAllNodesWithText(strings.rideStopped).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(strings.rideStopped).assertCountEquals(0)

        // Hold TouchLockGuard for 1.2s to unlock
        composeRule.onNodeWithText(strings.hudTouchUnlockHint)
            .performTouchInput { down(center) }
        composeRule.mainClock.advanceTimeBy(1300)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(strings.hudTouchUnlockHint).assertCountEquals(0)

        // Controls are enabled again and stopping works exactly once
        composeRule.onNodeWithContentDescription(strings.pauseTracking).assertIsEnabled()
        composeRule.onNodeWithContentDescription(strings.stopTracking).assertIsEnabled()
        composeRule.onNodeWithContentDescription(strings.stopTracking)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.advanceTimeBy(600)
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(strings.rideStopped).assertExists()
        assertEquals(1, stopRequests)
    }

    @Test
    fun accessibleLongClickUnlockRestoresStopAction() {
        val strings = AppStrings()
        var stopRequests = 0

        composeRule.setContent {
            ActiveRideHudPanel(
                trackingState = TrackingState.TRACKING,
                distanceText = "1.5 km",
                durationText = "08:00",
                elapsedDurationText = "08:00",
                speedText = "12 km/h",
                paceText = "5:00 /km",
                selectedPersona = RidePersona.RUN,
                isAutoPaused = false,
                timeSinceLastGps = 500L,
                liveShareState = LiveShareState(),
                isAuthenticated = true,
                liveShareAuthRequired = strings.liveShareAuthRequired,
                onPauseToggle = {},
                onStopRide = { stopRequests++ },
                onStartShare = {},
                onStopShare = {},
                onSendShare = {},
                onCopyShare = {},
            )
        }
        composeRule.onNodeWithContentDescription(strings.hudTouchLockPill).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(strings.hudTouchUnlockHint)
            .performSemanticsAction(SemanticsActions.OnLongClick)
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false

        composeRule.onNodeWithContentDescription(strings.hudTouchUnlockHint).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(strings.stopTracking)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.mainClock.advanceTimeBy(600)
        composeRule.waitForIdle()

        assertEquals(1, stopRequests)
    }

    @Test
    fun localizedStringsForTouchLockAreNonEmpty() {
        val strings = AppStrings()
        assertTrue(strings.hudTouchLockPill.isNotBlank())
        assertTrue(strings.hudTouchLockedPill.isNotBlank())
        assertTrue(strings.hudTouchUnlockHint.isNotBlank())
        assertTrue(strings.hudTouchUnlocking.isNotBlank())
    }
}
