package `in`.shvms.trackme.ui.live

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.domain.live.LiveWatchLocationAccess
import `in`.shvms.trackme.domain.live.LiveWatchView
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h320dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchMapControlsOverlayTest {
    @get:Rule val rule = createRobolectricComposeRule()
    private val strings = AppStrings()

    @Test
    fun hostViewShowsOnlyGpsButtonWithoutPrivacyNoteOrFitRoute() {
        var clicks = 0
        rule.setContent {
            TrackMeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    WatchMapControlsOverlay(
                        watchView = LiveWatchView.HOST,
                        locationAccess = LiveWatchLocationAccess.ALLOWED,
                        hostName = "Neha",
                        showLocationDeniedNotice = false,
                        onLocateClick = { clicks++ },
                        modifier = Modifier.size(360.dp, 320.dp),
                    )
                }
            }
        }
        rule.onNodeWithContentDescription(strings.liveWatchLocateYou).assertIsDisplayed().performClick()
        assertEquals(1, clicks)
        rule.onNodeWithText(strings.liveWatchLocationNote).assertDoesNotExist()
        rule.onNodeWithText(strings.liveViewerFitRoute).assertDoesNotExist()
    }

    @Test
    fun youAndBothViewsShowPrivacyNoteAndRenderLightPreview() {
        rule.setContent {
            TrackMeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    Box(Modifier.size(360.dp, 320.dp).background(Color(0xFFEFF6FF))) {
                        WatchMapControlsOverlay(
                            watchView = LiveWatchView.YOU,
                            locationAccess = LiveWatchLocationAccess.ALLOWED,
                            hostName = "Neha",
                            showLocationDeniedNotice = false,
                            onLocateClick = {},
                            modifier = Modifier.size(360.dp, 320.dp),
                        )
                    }
                }
            }
        }
        rule.onNodeWithContentDescription(strings.liveWatchLocateEveryone).assertIsDisplayed()
        rule.onNodeWithText(strings.liveWatchLocationNote).assertIsDisplayed()
        saveSnapshot("android_watch_you_controls.png")
    }

    @Test
    fun bothViewShowsPrivacyNoteAndHostA11y() {
        rule.setContent {
            TrackMeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    Box(Modifier.size(360.dp, 320.dp).background(Color(0xFFEFF6FF))) {
                        WatchMapControlsOverlay(
                            watchView = LiveWatchView.BOTH,
                            locationAccess = LiveWatchLocationAccess.ALLOWED,
                            hostName = "Neha",
                            showLocationDeniedNotice = false,
                            onLocateClick = {},
                            modifier = Modifier.size(360.dp, 320.dp),
                        )
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("Show Neha").assertIsDisplayed()
        rule.onNodeWithText(strings.liveWatchLocationNote).assertIsDisplayed()
        saveSnapshot("android_watch_all_controls.png")
    }

    @Test
    fun deniedNoticeShowsOnHostView() {
        rule.setContent {
            TrackMeTheme(darkTheme = false) {
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    WatchMapControlsOverlay(
                        watchView = LiveWatchView.HOST,
                        locationAccess = LiveWatchLocationAccess.DENIED,
                        hostName = "Neha",
                        showLocationDeniedNotice = true,
                        onLocateClick = {},
                        modifier = Modifier.size(360.dp, 320.dp),
                    )
                }
            }
        }
        rule.onNodeWithContentDescription("Show Neha").assertIsDisplayed()
        rule.onNodeWithText(strings.liveWatchLocationOff).assertIsDisplayed()
    }

    private fun saveSnapshot(fileName: String) {
        rule.waitForIdle()
        val outDir = File("../qa/1.9.8/task-474")
        if (!outDir.exists()) outDir.mkdirs()
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        val root = views.last()
        val width = root.width.coerceAtLeast(1)
        val height = root.height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        FileOutputStream(File(outDir, fileName)).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }
}
