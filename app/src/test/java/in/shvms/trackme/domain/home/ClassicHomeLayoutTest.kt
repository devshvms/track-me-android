package `in`.shvms.trackme.domain.home

import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK-470 (SCOPE_1.9.8 §6, §14): Classic Home tab bar and rollout gating. */
class ClassicHomeLayoutTest {
    @Test
    fun `flag off and no debug force keeps legacy layout`() {
        assertFalse(ClassicHomeLayout.isOn(homeWorldFlagOn = false, forcedHomeView = null, isDebugBuild = true))
        assertFalse(ClassicHomeLayout.isOn(homeWorldFlagOn = false, forcedHomeView = "control", isDebugBuild = false))
    }

    @Test
    fun `flag on or debug force enables Classic Home layout`() {
        assertTrue(ClassicHomeLayout.isOn(homeWorldFlagOn = true, forcedHomeView = null, isDebugBuild = false))
        assertTrue(ClassicHomeLayout.isOn(homeWorldFlagOn = false, forcedHomeView = "control", isDebugBuild = true))
        assertTrue(ClassicHomeLayout.isOn(homeWorldFlagOn = false, forcedHomeView = "world", isDebugBuild = true))
    }

    @Test
    fun `tabs keep Community with rx_live_ride off and drop it with rx_live_ride on`() {
        assertEquals(
            listOf(AppTab.HOME, AppTab.HISTORY, AppTab.COMMUNITY, AppTab.SETTINGS),
            ClassicHomeLayout.tabs(liveRideOn = false),
        )
        assertEquals(
            listOf(AppTab.HOME, AppTab.HISTORY, AppTab.SETTINGS),
            ClassicHomeLayout.tabs(liveRideOn = true),
        )
    }

    @Test
    fun `removed Community tab routes back to Home`() {
        assertEquals(AppTab.HOME, ClassicHomeLayout.reachable(AppTab.COMMUNITY, liveRideOn = true))
        assertEquals(AppTab.SETTINGS, ClassicHomeLayout.reachable(AppTab.SETTINGS, liveRideOn = true))
    }

    @Test
    fun `You tab title and Classic card strings are localized across all 7 languages`() {
        val en = getAppStrings("en")
        assertEquals("You", en.navYou)
        assertEquals("Last trip", en.classicLastTripTitle)
        assertEquals("Recap ready", en.classicRecapReadyTitle)
        for (lang in SUPPORTED_LANGUAGE_CODES - "en") {
            val localized = getAppStrings(lang)
            assertNotEquals("$lang navYou falls back to English", en.navYou, localized.navYou)
            assertNotEquals("$lang classicLastTripTitle falls back", en.classicLastTripTitle, localized.classicLastTripTitle)
            assertNotEquals("$lang classicRecapReadyTitle falls back", en.classicRecapReadyTitle, localized.classicRecapReadyTitle)
        }
    }
}
