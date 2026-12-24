package `in`.shvms.trackme.ui.home.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.data.remote.LiveShareStatus
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * TASK-428: pictures of the open speed-dial for the visual sign-off, ahead of the USB-phone pass:
 * light and dark, 0 and 3 viewers, default and largest font. Written to build/live-share-renders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveShareSpeedDialRenderTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val strings = AppStrings()

    @Test
    fun `the open speed-dial renders at the default font size`() = renderAll("default")

    @Test
    @Config(fontScale = 2.0f)
    fun `the open speed-dial renders at the largest font size`() = renderAll("largest")

    /** Light and dark, 0 and 3 viewers. The font size comes from the configuration, as on a phone. */
    private fun renderAll(font: String) {
        var dark by mutableStateOf(false)
        var viewers by mutableStateOf(3)
        composeRule.setContent {
            TrackMeTheme(themeMode = if (dark) 2 else 1) {
                // A stand-in for the map behind the HUD.
                Box(
                    contentAlignment = Alignment.BottomEnd,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(if (dark) Color(0xFF1B2330) else Color(0xFFE4E8EC))
                        .padding(16.dp)
                ) {
                    LiveShareSpeedDialButton(
                        liveShareState = LiveShareState(
                            status = LiveShareStatus.ACTIVE,
                            shareLink = "https://example.test/t/abc",
                            activeViewers = viewers
                        ),
                        isAuthenticated = true,
                        onStartShare = {}, onStopShare = {}, onSendShare = {}, onCopyShare = {},
                        modifier = Modifier.size(52.dp)
                    )
                }
            }
        }
        composeRule.onNodeWithContentDescription(strings.sharePin).performClick()
        composeRule.waitForIdle()

        val out = File("build/live-share-renders").apply { mkdirs() }
        for (isDark in listOf(false, true)) for (count in listOf(0, 3)) {
            dark = isDark; viewers = count
            composeRule.waitForIdle()
            val picture = drawWindows()
            val sampled = (0 until picture.width step 24).flatMap { x -> (0 until picture.height step 24).map { y -> picture.getPixel(x, y) } }
            assertTrue("the capture is a picture, not a blank window", sampled.toSet().size > 8)
            val name = "speed-dial_${if (isDark) "dark" else "light"}_${count}-viewers_font-$font.png"
            FileOutputStream(File(out, name)).use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /**
     * The activity window with the speed-dial's popup window drawn on top at its own position.
     * `captureToImage` would wait for a frame Robolectric never gives a popup window.
     */
    private fun drawWindows(): Bitmap {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        @Suppress("UNCHECKED_CAST")
        val params = (global.getDeclaredField("mParams").apply { isAccessible = true }.get(instance) as List<WindowManager.LayoutParams>).toList()
        assertEquals("the activity window and the speed-dial's popup", 2, views.size)
        val main = views.first()
        val bitmap = Bitmap.createBitmap(main.width, main.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        main.draw(canvas)
        val popup = views.last()
        val location = IntArray(2).also { popup.getLocationOnScreen(it) }
        canvas.save()
        canvas.translate(maxOf(params.last().x, location[0]).toFloat(), maxOf(params.last().y, location[1]).toFloat())
        popup.draw(canvas)
        canvas.restore()
        return bitmap
    }
}
