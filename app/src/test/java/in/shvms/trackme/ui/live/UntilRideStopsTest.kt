package `in`.shvms.trackme.ui.live

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.remote.LiveRideState
import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveShareDurations
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.home.components.LiveShareSetupSheetContent
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.ui.localization.getAppStrings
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
 * "Until ride stops" is the default share duration (shvm, 29 Dec 18:04;
 * `qa/1.9.8/until-ride-stops/SPEC.md`). It sends the server's own maximum: 240 for a Live
 * ride, 1440 for a plain share tied to a ride. Saves renders under `build/until-ride-stops-renders/`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h1600dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UntilRideStopsTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    @Test
    fun `options, defaults and what they send`() {
        assertEquals(listOf(240, 30, 60, 120), LiveShareDurations.LIVE_RIDE_OPTIONS)
        assertEquals(240, LiveShareDurations.LIVE_RIDE_DEFAULT_MINUTES)
        assertEquals(listOf(1440, 30, 60, 120), LiveShareDurations.plainShareOptions(stopsWithRide = true))
        assertEquals(1440, LiveShareDurations.plainShareDefaultMinutes(stopsWithRide = true))
        // A plain share not tied to a ride keeps today's choices and default.
        assertEquals(listOf(30, 60, 120, 1440), LiveShareDurations.plainShareOptions(stopsWithRide = false))
        assertEquals(30, LiveShareDurations.plainShareDefaultMinutes(stopsWithRide = false))
        assertTrue(LiveShareDurations.isPlainShareUntilRideStops(1440, stopsWithRide = true))
        assertTrue(!LiveShareDurations.isPlainShareUntilRideStops(1440, stopsWithRide = false))
        assertTrue(LiveShareDurations.isLiveRideUntilRideStops(240))
        assertTrue(!LiveShareDurations.isLiveRideUntilRideStops(120))
    }

    @Test
    fun `every language has the option and both notes`() {
        val en = AppStrings()
        for (lang in listOf("es", "fr", "de", "hi", "ja", "zh")) {
            val s = getAppStrings(lang)
            assertTrue("$lang option", s.liveShareUntilRideStops.isNotBlank() && s.liveShareUntilRideStops != en.liveShareUntilRideStops)
            assertTrue("$lang Live ride note", s.liveRideUntilRideStopsNote.contains("4"))
            assertTrue("$lang plain note", s.liveShareUntilRideStopsNote.contains("24"))
        }
        assertEquals("Bis zum Fahrtende", getAppStrings("de").liveShareUntilRideStops)
    }

    @Test
    fun `Live ride sheet defaults to Until ride stops and sends 240`() {
        val started = mutableListOf<Int>()
        setLiveRideSheet(AppStrings()) { minutes, _ -> started += minutes }

        composeRule.onNodeWithTag("live_ride_duration_240").assertTextEquals("Until ride stops")
        composeRule.onNodeWithTag("live_ride_duration_30").assertTextEquals("30 min")
        composeRule.onNodeWithTag("live_ride_duration_60").assertTextEquals("1 hr")
        composeRule.onNodeWithTag("live_ride_duration_120").assertTextEquals("2 hr")
        composeRule.onNodeWithText("4 hr").assertDoesNotExist()
        composeRule.onNodeWithTag("live_ride_duration_note")
            .assertTextEquals("Sharing stops when your ride ends, or after 4 hours.")

        composeRule.onNodeWithText("Start & share").performClick()
        composeRule.runOnIdle { assertEquals(listOf(240), started) }
    }

    @Test
    fun `Live ride sheet time option keeps today's note and sends its minutes`() {
        val started = mutableListOf<Int>()
        setLiveRideSheet(AppStrings()) { minutes, _ -> started += minutes }

        composeRule.onNodeWithTag("live_ride_duration_60").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("live_ride_duration_note")
            .assertTextEquals("Live ride links stay active for up to 4 hours.")
        composeRule.onNodeWithText("Start & share").performClick()
        composeRule.runOnIdle { assertEquals(listOf(60), started) }
    }

    @Test
    fun `plain share tied to a ride starts with 1440 by default`() {
        val started = mutableListOf<Int>()
        setPlainSheet(AppStrings(), stopsWithRide = true) { started += it }
        composeRule.onNodeWithTag("live_share_start_cta").performClick()
        composeRule.runOnIdle { assertEquals(listOf(1440), started) }
    }

    @Test
    fun `German at large text, chips stay inside the sheet, renders saved`() {
        val de = getAppStrings("de")
        val out = File("build/until-ride-stops-renders").apply { mkdirs() }

        setLiveRideSheet(de, fontScale = 1.5f) { _, _ -> }
        composeRule.onNodeWithTag("live_ride_duration_240").assertIsDisplayed().assertTextEquals("Bis zum Fahrtende")
        assertChipsInside(listOf(240, 30, 60, 120).map { "live_ride_duration_$it" })
        composeRule.onNodeWithTag("live_ride_duration_note")
            .assertTextEquals("Die Freigabe endet mit deiner Fahrt oder nach 4 Stunden.")
        save(File(out, "android-live-ride-sheet-de-1.5x.png"))
    }

    @Test
    fun `German plain share chips at large text`() {
        val de = getAppStrings("de")
        val out = File("build/until-ride-stops-renders").apply { mkdirs() }
        setPlainSheet(de, stopsWithRide = true, fontScale = 1.5f) {}
        composeRule.onNodeWithTag("live_share_time_limit_summary")
            .assertTextEquals("${de.liveShareDurationLabel} · Bis zum Fahrtende")
        composeRule.onNodeWithTag("live_share_time_limit_change").performClick()
        composeRule.waitForIdle()
        assertChipsInside(listOf(1440, 30, 60, 120).map { "live_share_duration_$it" })
        save(File(out, "android-plain-share-sheet-de-1.5x.png"))
    }

    @Test
    fun `English renders of both sheets`() {
        val out = File("build/until-ride-stops-renders").apply { mkdirs() }
        setLiveRideSheet(AppStrings()) { _, _ -> }
        save(File(out, "android-live-ride-sheet-en.png"))
    }

    @Test
    fun `English plain share render`() {
        val out = File("build/until-ride-stops-renders").apply { mkdirs() }
        setPlainSheet(AppStrings(), stopsWithRide = true) {}
        composeRule.onNodeWithTag("live_share_time_limit_change").performClick()
        composeRule.waitForIdle()
        save(File(out, "android-plain-share-sheet-en.png"))
    }

    private fun assertChipsInside(tags: List<String>) {
        val sheetRight = 360f
        tags.forEach { tag ->
            val b = composeRule.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$tag starts inside", b.left.value >= 0f)
            assertTrue("$tag ends inside the sheet (${b.right})", b.right.value <= sheetRight)
        }
    }

    private fun setLiveRideSheet(
        strings: AppStrings,
        fontScale: Float = 1f,
        onStart: (Int, Boolean) -> Unit,
    ) {
        composeRule.setContent {
            Wrap(strings, fontScale) {
                LiveRideShareSheetContent(
                    liveRideState = LiveRideState(),
                    activity = LiveRideActivity.CYCLE,
                    isAuthenticated = true,
                    isRecordingActive = false,
                    trustedWatchers = emptyList(),
                    onDismiss = {},
                    onStartLiveRide = onStart,
                    onStopOrLeave = {},
                    onShareLink = {},
                    onCopyLink = {},
                    onInviteWatcher = {},
                    onToggleWatcherAutoNotify = { _, _ -> },
                    onRemoveWatcher = {},
                )
            }
        }
    }

    private fun setPlainSheet(
        strings: AppStrings,
        stopsWithRide: Boolean,
        fontScale: Float = 1f,
        onStart: (Int) -> Unit,
    ) {
        composeRule.setContent {
            Wrap(strings, fontScale) {
                LiveShareSetupSheetContent(
                    liveShareState = LiveShareState(),
                    isAuthenticated = true,
                    groupActive = false,
                    trustedWatchers = emptyList(),
                    stopsWithRide = stopsWithRide,
                    onDismiss = {},
                    onStartDirectShare = onStart,
                    onStopShare = {},
                    onShareLink = {},
                    onCopyLink = {},
                    onInviteWatcher = {},
                    onToggleWatcherAutoNotify = { _, _ -> },
                    onRemoveWatcher = {},
                )
            }
        }
    }

    @Composable
    private fun Wrap(strings: AppStrings, fontScale: Float, content: @Composable () -> Unit) {
        val base = LocalDensity.current
        CompositionLocalProvider(
            LocalAppStrings provides strings,
            LocalDensity provides Density(base.density, fontScale = fontScale),
        ) {
            TrackMeTheme(themeMode = 1) {
                Surface(modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.width(360.dp)) { content() }
                }
            }
        }
    }

    private fun save(file: File) {
        composeRule.waitForIdle()
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        val root = views.first()
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
