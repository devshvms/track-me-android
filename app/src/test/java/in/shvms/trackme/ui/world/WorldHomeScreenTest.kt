package `in`.shvms.trackme.ui.world

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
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

    @Test fun worldBackButtonUsesLocalizedAction() {
        var backs = 0
        rule.setContent { `in`.shvms.trackme.WorldBackButton { backs++ } }
        rule.onNodeWithContentDescription(AppStrings().back).performClick()
        assertEquals(1, backs)
    }

    @Test fun staticHomeSharesOnlyThroughModePicker() {
        var starts = 0
        var modes = 0
        var choice: Boolean? = null
        val strings = AppStrings()
        rule.setContent {
            WorldHomeScreen(
                summary = HomeDashboardSummary.empty(0), resolved = true, language = "en", motion = false,
                mode = "Walk", onStart = { starts++ }, onMode = { modes++ }, onHistory = {},
                onSelectWorld = { choice = it }, imperial = false,
                onSettings = {}, onProgress = {},
            )
        }
        rule.waitUntil(10000) { rule.onAllNodesWithText("2027").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("2027").assertIsSelected()
        rule.onNodeWithText(strings.navCommunity).assertDoesNotExist()
        rule.onNodeWithText(strings.liveRideTitle).assertDoesNotExist()
        rule.onNodeWithText(strings.liveShareButton).assertDoesNotExist()
        val play = rule.onNodeWithContentDescription(strings.notifReadyForNextTripStartAction).fetchSemanticsNode().boundsInRoot
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(root.center.x, play.center.x, 1f)
        val chip = rule.onNodeWithText("Walk").fetchSemanticsNode().boundsInRoot
        assertEquals(with(rule.density) { 14.dp.toPx() }, play.left - chip.right, 1f)
        rule.onNodeWithText("Walk").assertIsDisplayed().performClick()
        rule.onNodeWithText(strings.classicRecapReadyTitle).assertDoesNotExist()
        rule.onNodeWithContentDescription(strings.notifReadyForNextTripStartAction).assertIsDisplayed().performClick()
        rule.onNodeWithText("2026").performClick()
        assertEquals(1, starts)
        assertEquals(1, modes)
        assertEquals(false, choice)
    }

    @Test fun readyRecapOpensWithoutStartingARide() {
        var opens = 0
        rule.setContent {
            WorldHomeScreen(
                summary = HomeDashboardSummary.empty(0), resolved = true, language = "en", motion = false,
                mode = "Walk", onStart = { error("unexpected start") }, onMode = {}, onHistory = {},
                onSelectWorld = {}, imperial = false, onSettings = {}, onProgress = {},
                onRecap = { opens++ },
            )
        }
        val watch = AppStrings().liveRideWatchAction
        rule.waitUntil(10000) { rule.onAllNodesWithText(watch).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(watch).assertIsDisplayed().performClick()
        assertEquals(1, opens)
    }

    @Test fun resumeAndTabReturnDoNotCountAsLaunch() {
        val exposure = HomeExposure()
        assertEquals("launch", exposure.shown(false))
        repeat(3) { assertEquals(null, exposure.shown(false)) }
        exposure.selected(true)
        assertEquals("toggle", exposure.shown(true))
        assertEquals(null, exposure.shown(true))
        exposure.selected(false)
        assertEquals("toggle", exposure.shown(false))
    }

    @Test fun firstLaunchDrawSurvivesUpdateAndManualOverride() {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication()
            .getSharedPreferences("fresh-test", 0)
        assertEquals("world", storedHomeArm(prefs, { true }, { true }))
        prefs.edit().putBoolean("gamified", false).apply()
        assertEquals("world", storedHomeArm(prefs, { error("reclassified") }, { error("rerolled") }))
        assertEquals(false, prefs.getBoolean("gamified", true))
    }

    @Test fun upgradedInstallStaysClassicWithoutDrawing() {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication()
            .getSharedPreferences("upgrade-test", 0)
        assertEquals("existing", storedHomeArm(prefs, { false }, { error("unexpected draw") }))
        assertEquals("existing", storedHomeArm(prefs, { true }, { true }))
    }

    @Test fun installTimeRejectsInvalidAndUpdatedPackages() {
        assertEquals(false, isFreshHomeInstall(0, 0))
        assertEquals(false, isFreshHomeInstall(3000, 2000))
        assertEquals(true, isFreshHomeInstall(3000, 63000))
        assertEquals(false, isFreshHomeInstall(3000, 63001))
    }
}
