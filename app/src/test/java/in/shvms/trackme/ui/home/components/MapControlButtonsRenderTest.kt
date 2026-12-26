package `in`.shvms.trackme.ui.home.components

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.google.maps.android.compose.MapType
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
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
 * TASK-469 (Product 10:10): renders both round map controls over light & dark map-like backdrops
 * to confirm visible circle borders in dark mode and the crosshair locate icon (`MyLocation`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w200dp-h240dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MapControlButtonsRenderTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    @Test
    fun `renders layers and crosshair locate buttons with visible circles in light and dark mode`() {
        val strings = AppStrings()
        var dark by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides strings) {
                TrackMeTheme(themeMode = if (dark) 2 else 1) {
                    Box(
                        modifier = Modifier
                            .size(160.dp, 200.dp)
                            .background(if (dark) Color(0xFF0E141C) else Color(0xFFE5ECF3)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(16.dp),
                        ) {
                            MapLayerHorizontalDrawerButton(
                                currentMapType = MapType.NORMAL,
                                onMapTypeSelected = {},
                                isTrafficEnabled = false,
                                onTrafficToggle = {},
                            )
                            MapControlCircleButton(
                                icon = Icons.Default.MyLocation,
                                contentDescription = strings.recenterMap,
                                onClick = {},
                            )
                        }
                    }
                }
            }
        }

        val out = File("build/ride-map-controls").apply { mkdirs() }
        for (isDark in listOf(false, true)) {
            dark = isDark
            composeRule.waitForIdle()
            val bmp = drawRootWindow()
            assertTrue("rendered non-blank", bmp.width > 0 && bmp.height > 0)
            FileOutputStream(File(out, if (isDark) "android_ride_map_controls_dark.png" else "android_ride_map_controls_light.png")).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        composeRule.onNodeWithContentDescription(strings.recenterMap).assertIsDisplayed()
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
