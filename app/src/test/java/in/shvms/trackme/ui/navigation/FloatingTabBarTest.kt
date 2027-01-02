package `in`.shvms.trackme.ui.navigation

import android.app.Application
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import `in`.shvms.trackme.ClassicBottomNavigationBar
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.theme.TrackMeTheme
import `in`.shvms.trackme.ui.home.rideMapBottomPadding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** SCOPE 1.9.9 B: the Classic tab bar is a floating pill, and no screen loses anything under it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h740dp-xhdpi")
class FloatingTabBarTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val threeTabs = listOf("Home", "History", "You")
    private val fourTabs = listOf("Home", "History", "Community", "You")
    private val tapped = mutableListOf<String>()
    private var behindTaps = 0
    private var fontScale by mutableFloatStateOf(1f)
    private var items by mutableStateOf(threeTabs)
    private var selected by mutableIntStateOf(0)

    private fun showBar() = composeRule.setContent {
        TrackMeTheme(themeMode = 1) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Scaffold(
                    bottomBar = {
                        ClassicBottomNavigationBar(
                            items = items,
                            icons = listOf(Icons.Outlined.Home, Icons.Outlined.Schedule, Icons.Outlined.Group, Icons.Outlined.Person)
                                .filterIndexed { index, _ -> items.size == 4 || index != 2 },
                            routes = items.map { it.lowercase() },
                            selectedItem = selected,
                            showBulletinBadge = false,
                            onSelectRoute = { tapped += it },
                        )
                    },
                ) { space ->
                    Box(Modifier.fillMaxSize().clickable { behindTaps++ }) {
                        Box(Modifier.testTag("space").padding(space))
                    }
                }
            }
        }
    }

    private fun bounds(tag: String): DpRect = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
    private val DpRect.w: Dp get() = right - left
    private val DpRect.h: Dp get() = bottom - top
    private fun near(expected: Dp, actual: Dp, what: String) =
        assertTrue("$what: expected $expected, got $actual", abs((expected - actual).value) <= 1f)

    private fun labelsFitOnOneLine() = items.forEach { label ->
        val results = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        val text = results.single()
        assertEquals("$label wraps at font scale $fontScale", 1, text.lineCount)
        assertTrue(
            "$label is cut off at font scale $fontScale: ${text.size.width}px for ${text.multiParagraph.maxIntrinsicWidth}px",
            text.multiParagraph.maxIntrinsicWidth <= text.size.width + 1f && !text.isLineEllipsized(0),
        )
    }

    @Test
    fun `the pill is 56dp high, as wide as its tabs, centred and 8dp above the system buttons`() {
        showBar()
        val pill = bounds("classic_tab_bar")
        val screen = composeRule.onRoot().getUnclippedBoundsInRoot()
        near(56.dp, pill.h, "height")
        near(84.dp * 3 + 8.dp, pill.w, "width")
        near(screen.w, pill.left + pill.right, "centred")
        near(8.dp, screen.bottom - pill.bottom, "gap below")
        near(64.dp, bounds("space").h, "space the screens keep clear")
    }

    @Test
    fun `four tabs fit a 360dp phone`() {
        items = fourTabs
        showBar()
        val pill = bounds("classic_tab_bar")
        near(328.dp, pill.w, "width")
        near(56.dp, pill.h, "height")
        labelsFitOnOneLine()
    }

    @Test
    fun `at every text size the labels stay whole, on one line, inside the screen's margins`() {
        items = fourTabs
        showBar()
        for (tabs in listOf(threeTabs, fourTabs, listOf("Start", "Verlauf", "Community", "Du"), listOf("Accueil", "Historique", "Communauté", "Toi"))) {
            items = tabs
            for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
                fontScale = scale
                composeRule.waitForIdle()
                val pill = bounds("classic_tab_bar")
                assertTrue("$tabs at $scale: ${pill.w}", pill.w <= 328.5.dp)
                assertTrue("$tabs at $scale: ${pill.h}", pill.h >= 56.dp - 0.5.dp)
                labelsFitOnOneLine()
            }
        }
    }

    @Test
    fun `tabs take their taps, the pill's edge takes its own, and beside it the screen does`() {
        showBar()
        composeRule.onNodeWithText("History").performTouchInput { click() }
        assertEquals(listOf("history"), tapped)
        val pill = bounds("classic_tab_bar")
        val density = composeRule.density
        fun tapAt(x: Dp, y: Dp) = composeRule.onRoot().performTouchInput {
            with(density) { click(androidx.compose.ui.geometry.Offset(x.toPx(), y.toPx())) }
        }
        tapAt(pill.left + pill.w / 2, pill.top + 2.dp)
        assertEquals("the pill's own edge let a tap through", 0, behindTaps)
        val middle = pill.top + pill.h / 2
        tapAt(pill.left / 2, middle)
        tapAt(pill.right + pill.left / 2, middle)
        assertEquals("taps beside the pill must reach the screen behind", 2, behindTaps)
        assertEquals(listOf("history"), tapped)
    }

    @Test
    fun `each tab is a tab to TalkBack and says which one is selected`() {
        selected = 1
        showBar()
        composeRule.onNodeWithText("History").assertIsSelected()
        for (label in threeTabs) {
            composeRule.onNodeWithText(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            composeRule.onNodeWithText(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, label == "History"))
        }
    }

    @Test
    fun `a screen that is not a tab ends above the bar and is not told to add that space again`() {
        var inside: Dp? = null
        var space by mutableStateOf(64.dp)
        composeRule.setContent {
            Box(Modifier.fillMaxSize().testTag("window"), contentAlignment = Alignment.TopStart) {
                CompositionLocalProvider(LocalTabBarSpace provides space) {
                    AboveTabBar {
                        inside = LocalTabBarSpace.current
                        Box(Modifier.fillMaxSize().testTag("screen")) { Text("detail") }
                    }
                }
            }
        }
        near(bounds("window").bottom - 72.dp, bounds("screen").bottom, "screen end, 8 dp above the bar")
        assertEquals(0.dp, inside)
        space = 0.dp
        composeRule.waitForIdle()
        near(bounds("window").bottom, bounds("screen").bottom, "screen end with no floating bar")
    }

    @Test
    fun `nothing is painted behind the system buttons while the bar floats, also after a rotation`() {
        lateinit var activity: ComponentActivity
        var floats by mutableStateOf(true)
        composeRule.setContent {
            activity = LocalActivity.current as ComponentActivity
            DisposableEffect(Unit) {
                activity.enableEdgeToEdge()
                onDispose {}
            }
            TransparentSystemNavigation(active = floats, lightTheme = false)
        }
        fun darkButtons() = WindowCompat.getInsetsController(activity.window, activity.window.decorView).isAppearanceLightNavigationBars
        fun rotate() = activity.runOnUiThread { activity.window.decorView.dispatchConfigurationChanged(Configuration(activity.resources.configuration)) }
        composeRule.waitForIdle()
        assertFalse(activity.window.isNavigationBarContrastEnforced)
        rotate()
        composeRule.waitForIdle()
        assertFalse("the scrim came back with a configuration change", activity.window.isNavigationBarContrastEnforced)
        assertFalse("a dark app needs light buttons on a light phone too", darkButtons())
        floats = false
        composeRule.waitForIdle()
        assertTrue("other layouts keep the scrim they had", activity.window.isNavigationBarContrastEnforced)
        assertTrue(darkButtons())
    }

    @Test
    fun `the map logos stay above the ride card when the map runs behind the bar`() {
        assertEquals(249.dp, rideMapBottomPadding(rideCardHeight = 235.dp, tabBarSpace = 0.dp))
        assertEquals(361.dp, rideMapBottomPadding(rideCardHeight = 235.dp, tabBarSpace = 112.dp))
    }

    @Test
    fun `only Home, History and You run behind the bar`() {
        val source = File("src/main/java/in/shvms/trackme/Navigation.kt").takeIf { it.exists() }
            ?: File("app/src/main/java/in/shvms/trackme/Navigation.kt")
        val code = source.readText()
        val host = code.substring(code.indexOf("NavHost("), code.indexOf("activeViewingLiveSessionId?.let"))
        fun routes(builder: String) = Regex("""\b$builder\(\s*(?:route = )?"([^"]+)"""").findAll(host).map { it.groupValues[1] }.toList()
        assertEquals(listOf("home", "history", "settings"), routes("composable"))
        assertEquals(
            listOf(
                "gamification_progress", "progress_run_walk", "ride_compare/{rideIds}",
                "ride_detail/{rideId}?export={export}", "community", "bulletin", "account_management",
                "help_feedback", "debug_settings", "design_catalog",
            ),
            routes("screenAboveBar"),
        )
        assertEquals("a destination this test does not know", 13, Regex("""\b(composable|screenAboveBar)\(""").findAll(host).count())
    }
}
