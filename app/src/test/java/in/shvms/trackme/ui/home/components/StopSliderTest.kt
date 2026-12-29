package `in`.shvms.trackme.ui.home.components

import android.app.Application
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The 1.9.3 stop slider is back (shvm, 29 Dec 18:14; `qa/1.9.8/stop-slider/SPEC.md`): equal halves,
 * the whole red capsule slides over the blue half to the left end, commit at 75% of that travel,
 * release before 75% springs back. 1.9.8's touch lock and screen reader rules stay.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp")
class StopSliderTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val strings = AppStrings()
    private val pillWidth = 300.dp

    private fun setPill(isPaused: Boolean = false, enabled: Boolean = true, onPause: () -> Unit = {}, onStop: () -> Unit) {
        composeRule.setContent {
            UnifiedPauseStopPill(
                isPaused = isPaused,
                strings = strings,
                onPauseToggle = onPause,
                onStopRide = onStop,
                enabled = enabled,
                modifier = Modifier.width(pillWidth).height(56.dp),
            )
        }
    }

    private fun halfPx(): Float = with(composeRule.density) { (pillWidth / 2).toPx() }

    private fun stopLeft(): Float =
        with(composeRule.density) { composeRule.onNodeWithContentDescription(strings.stopTracking).getUnclippedBoundsInRoot().left.toPx() }

    /** Drags the red capsule left by [fraction] of its full travel in small steps, then lifts. */
    private fun slide(fraction: Float) {
        val total = halfPx() * fraction
        val steps = 20
        composeRule.onNodeWithContentDescription(strings.stopTracking).performTouchInput {
            down(center)
            repeat(steps) { moveBy(Offset(-total / steps, 0f)) }
            up()
        }
    }

    @Test
    fun `halves are equal and pause keeps a 48 dp target`() {
        setPill(onStop = {})
        val pause = composeRule.onNodeWithContentDescription(strings.pauseTracking).getUnclippedBoundsInRoot()
        val stop = composeRule.onNodeWithContentDescription(strings.stopTracking).getUnclippedBoundsInRoot()
        assertEquals((pause.right - pause.left).value, (stop.right - stop.left).value, 1f)
        assertEquals(150f, (stop.right - stop.left).value, 1f)
        assertTrue(pause.right - pause.left >= 48.dp)
    }

    @Test
    fun `releasing before 75 percent springs back and never stops`() {
        var stops = 0
        setPill(onStop = { stops++ })
        composeRule.mainClock.autoAdvance = false
        val restLeft = stopLeft()
        slide(0.6f)
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(0, stops) }
        assertEquals(restLeft, stopLeft(), 2f)
        composeRule.onNodeWithTag("ride_stop_acknowledged").assertDoesNotExist()
    }

    @Test
    fun `a full slide carries the whole red capsule to the left end, then the button turns red`() {
        var stops = 0
        setPill(onStop = { stops++ })
        composeRule.mainClock.autoAdvance = false
        // 95% of the travel: the first few pixels go to touch slop, so 80% can land just short of 75%.
        slide(0.95f)
        composeRule.mainClock.advanceTimeBy(160L)
        composeRule.waitForIdle()
        // The capsule glides to the left end of the button.
        assertTrue("capsule at the left end, got ${stopLeft()}", abs(stopLeft()) <= 2f)
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(1, stops) }
        val ack = composeRule.onNodeWithTag("ride_stop_acknowledged").getUnclippedBoundsInRoot()
        assertEquals(pillWidth.value, (ack.right - ack.left).value, 1f)
        composeRule.onNodeWithContentDescription(strings.stopTracking)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, strings.rideStopped))
    }

    @Test
    fun `stop works the same while paused`() {
        var stops = 0
        setPill(isPaused = true, onStop = { stops++ })
        composeRule.mainClock.autoAdvance = false
        slide(0.9f)
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(1, stops) }
    }

    @Test
    fun `a tap on the red only nudges it`() {
        var stops = 0
        setPill(onStop = { stops++ })
        composeRule.onNodeWithContentDescription(strings.stopTracking).performClick()
        composeRule.mainClock.advanceTimeBy(1_500L)
        composeRule.waitForIdle()
        composeRule.runOnIdle { assertEquals(0, stops) }
    }

    @Test
    fun `touch lock blocks pause and slide and reads disabled`() {
        var stops = 0
        var pauses = 0
        setPill(enabled = false, onPause = { pauses++ }, onStop = { stops++ })
        composeRule.mainClock.autoAdvance = false
        slide(1f)
        composeRule.onNodeWithContentDescription(strings.pauseTracking).performClick()
        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals(0, stops)
            assertEquals(0, pauses)
        }
        composeRule.onNodeWithContentDescription(strings.stopTracking)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
        composeRule.onNodeWithContentDescription(strings.pauseTracking)
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
    }
}
