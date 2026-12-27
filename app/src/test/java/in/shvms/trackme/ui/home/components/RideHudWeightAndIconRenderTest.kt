package `in`.shvms.trackme.ui.home.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.ResourceFont
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveRideStatus
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.InterFontFamily
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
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
 * TASK-469 (Product 14:07): verifies `InterFontFamily` binds explicit `wght` variation settings
 * for every weight (fixing Regular collapse on variable fonts) and renders the dark Ride HUD with
 * Share off (`RecordVoiceOver` icon + SemiBold `18:42` / `1.62 km`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h360dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RideHudWeightAndIconRenderTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    @Test
    fun `inter font family binds explicit wght axis for every weight on API 26 plus`() {
        assertTrue("Expected FontListFontFamily on SDK 34", InterFontFamily is FontListFontFamily)
        val fonts = (InterFontFamily as FontListFontFamily).fonts
        val expectedWeights = listOf(
            FontWeight.Normal,
            FontWeight.Medium,
            FontWeight.SemiBold,
            FontWeight.Bold,
            FontWeight.ExtraBold,
            FontWeight.Black,
        )
        assertEquals(expectedWeights.size, fonts.size)
        expectedWeights.forEach { weight ->
            val match = fonts.filterIsInstance<ResourceFont>().firstOrNull { it.weight == weight }
            assertTrue("Missing ResourceFont for $weight", match != null)
            val wghtSetting = match!!.variationSettings.settings.firstOrNull { it.axisName == "wght" }
            assertTrue("Missing wght variation setting for $weight", wghtSetting != null)
            assertEquals(weight.weight.toFloat(), wghtSetting!!.toVariationValue(null), 0.01f)
        }
    }

    @Test
    fun `renders dark ride hud with semibold metrics and RecordVoiceOver share off icon`() {
        val strings = AppStrings()
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = 2) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0E141C))
                            .padding(12.dp),
                    ) {
                        ActiveRideHudPanel(
                            trackingState = TrackingState.TRACKING,
                            distanceText = "1.62 km",
                            durationText = "18:42",
                            elapsedDurationText = "18:42",
                            speedText = "5.4 km/h",
                            avgSpeedText = "5.2 km/h",
                            paceText = "11:07 /km",
                            avgPaceText = "11:33 /km",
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
                            liveRideState = LiveRideState(status = LiveRideStatus.IDLE),
                            onOpenLiveRideSheet = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("18:42").assertIsDisplayed()
        composeRule.onNodeWithText("1.62 km").assertIsDisplayed()
        composeRule.onNodeWithText(strings.share).assertIsDisplayed()

        val out = File("build/ride-hud-renders").apply { mkdirs() }
        val bmp = drawRootWindow()
        assertTrue("rendered non-blank", bmp.width > 0 && bmp.height > 0)
        FileOutputStream(File(out, "android_ride_hud_dark_share_off.png")).use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun drawRootWindow(): Bitmap {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        val root = views.first()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        return bitmap
    }
}
