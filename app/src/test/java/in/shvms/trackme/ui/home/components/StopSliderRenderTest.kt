package `in`.shvms.trackme.ui.home.components

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Frames of the restored 1.9.3 slider for Product: rest, half way, left end, stopped; riding and paused. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StopSliderRenderTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val strings = AppStrings()
    private val out = File("build/stop-slider-renders").apply { mkdirs() }

    private fun frames(isPaused: Boolean) {
        val name = if (isPaused) "paused" else "riding"
        composeRule.setContent {
            Box(Modifier.testTag("frame").background(Color(0xFF0A1924)).padding(12.dp)) {
                UnifiedPauseStopPill(
                    isPaused = isPaused,
                    strings = strings,
                    onPauseToggle = {},
                    onStopRide = {},
                    modifier = Modifier.width(300.dp).height(56.dp),
                )
            }
        }
        save("android-$name-1-rest")
        val half = with(composeRule.density) { 150.dp.toPx() }
        val slop = with(composeRule.density) { 8.dp.toPx() }
        val stop = composeRule.onNodeWithContentDescription(strings.stopTracking)
        // Finger held down between frames, clock running: the capsule sits where the finger is.
        stop.performTouchInput {
            down(center)
            moveBy(Offset(-slop, 0f))
            repeat(10) { moveBy(Offset(-(half * 0.5f) / 10, 0f)) }
        }
        save("android-$name-2-half-way")
        stop.performTouchInput { repeat(10) { moveBy(Offset(-(half * 0.23f) / 10, 0f)) } }
        save("android-$name-3-near-left-end")
        // Past 75%: commit, glide to the left end, the whole button turns red.
        stop.performTouchInput {
            repeat(10) { moveBy(Offset(-(half * 0.3f) / 10, 0f)) }
            up()
        }
        composeRule.mainClock.advanceTimeBy(200L)
        save("android-$name-4-stopped")
    }

    private fun save(name: String) {
        // Draw the window directly: a capture would wait for the paused animation clock.
        composeRule.waitForIdle()
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<android.view.View>).toList()
        val root = views.first()
        val px = with(composeRule.density) { 324.dp.roundToPx() to 80.dp.roundToPx() }
        val bmp = Bitmap.createBitmap(px.first, px.second, Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bmp))
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `riding frames`() = frames(isPaused = false)

    @Test
    fun `paused frames`() = frames(isPaused = true)
}
