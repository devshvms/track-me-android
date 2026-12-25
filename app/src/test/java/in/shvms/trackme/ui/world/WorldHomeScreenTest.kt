package `in`.shvms.trackme.ui.world

import android.app.Application
import androidx.compose.ui.test.*
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h740dp")
class WorldHomeScreenTest {
    @get:Rule val rule = createRobolectricComposeRule()

    @Test fun classicOffersGamifiedInTheSelectedAppLanguage() {
        var choice: Boolean? = null
        rule.setContent { ClassicSwitch("es", true, {}, { choice = it }) }
        rule.onNodeWithText("2026").assertIsSelected()
        rule.onNodeWithText("Prueba el inicio de 2027").assertIsDisplayed()
        rule.onNodeWithText("2027").performClick()
        assertEquals(true, choice)
    }

    @Test fun staticHomeKeepsStartLiveAndReturnToClassicAvailable() {
        var starts = 0
        var shares = 0
        var choice: Boolean? = null
        val strings = AppStrings()
        rule.setContent {
            WorldHomeScreen(
                summary = HomeDashboardSummary.empty(0), resolved = true, language = "en", motion = false,
                mode = "Walk", watchers = 0, onStart = { starts++ }, onMode = {}, onHistory = {},
                onSelectWorld = { choice = it }, liveRide = true, imperial = false, onLive = { shares++ },
                onSettings = {}, onProgress = {},
            )
        }
        rule.waitUntil(10000) { rule.onAllNodesWithText("2027").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("2027").assertIsSelected()
        rule.onNodeWithText(strings.navCommunity).assertDoesNotExist()
        rule.onNodeWithText(strings.liveRideTitle).assertIsDisplayed().performClick()
        rule.onNodeWithText(strings.notifReadyForNextTripStartAction).assertIsDisplayed().performClick()
        rule.onNodeWithText("2026").performClick()
        assertEquals(1, starts)
        assertEquals(1, shares)
        assertEquals(false, choice)
    }
}
