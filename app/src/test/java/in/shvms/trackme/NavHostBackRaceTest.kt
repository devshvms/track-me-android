package `in`.shvms.trackme

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.Text
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Production crash in 1.9.6 (136), Crashlytics a34175e5: `IndexOutOfBoundsException: Index -1 out of
 * bounds for length 1` in `NavHost`'s predictive back handler (navigation-compose 2.8.4). The handler
 * stays enabled until the next recomposition, so a back that arrives in the same frame as a pop finds
 * one entry and reads `backStack[size - 2]`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class NavHostBackRaceTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private lateinit var nav: NavHostController
    private lateinit var dispatcher: OnBackPressedDispatcher

    private fun showDetail() {
        composeRule.setContent {
            nav = rememberNavController()
            dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            NavHost(nav, startDestination = "home") {
                composable("home") { Text("home") }
                composable("detail") { Text("detail") }
            }
        }
        composeRule.runOnUiThread { nav.navigate("detail") }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("detail").assertExists()
    }

    @Test
    fun `a system back in the same frame as a screen's own pop does not crash`() {
        showDetail()
        // A top-bar back arrow, or a screen that pops itself, and the system back at once.
        composeRule.runOnUiThread {
            nav.popBackStack()
            dispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("home").assertExists()
        assertEquals("home", nav.currentDestination?.route)
    }

    @Test
    fun `two system backs in one frame do not crash`() {
        showDetail()
        composeRule.runOnUiThread {
            dispatcher.onBackPressed()
            dispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("home").assertExists()
    }
}
