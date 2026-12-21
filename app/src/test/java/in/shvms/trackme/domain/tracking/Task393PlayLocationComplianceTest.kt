package `in`.shvms.trackme.domain.tracking

import android.app.Application
import android.content.Context
import `in`.shvms.trackme.data.local.AppPreferencesManager
import `in`.shvms.trackme.data.local.HandsFreePreferencesMigration
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.quickstart.QuickStartRequest
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class Task393PlayLocationComplianceTest {

    private fun freshPrefs(name: String) =
        RuntimeEnvironment.getApplication().getSharedPreferences(name, Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }

    @Test
    fun `one-tap standby notice stays hidden on fresh install even after enabling later`() {
        val prefs = freshPrefs("task393_fresh")
        assertFalse(AppPreferencesManager.resolveInitialStandbyOneTapNotice(prefs))

        // Simulate enabling hands-free after upgrading to 1.9.6.
        prefs.edit().putBoolean(HandsFreePreferencesMigration.KEY_STANDBY_AUTO_START_ENABLED, true).commit()
        assertFalse(AppPreferencesManager.resolveInitialStandbyOneTapNotice(prefs))
    }

    @Test
    fun `one-tap standby notice stays hidden for upgrades with standby off`() {
        val prefs = freshPrefs("task393_legacy_off")
        prefs.edit()
            .putBoolean("auto_trip_chaining_enabled", false)
            .putBoolean(HandsFreePreferencesMigration.KEY_STANDBY_AUTO_START_ENABLED, false)
            .commit()
        assertFalse(AppPreferencesManager.resolveInitialStandbyOneTapNotice(prefs))
    }

    @Test
    fun `one-tap standby notice shows once for upgrades with legacy standby on until dismissed`() {
        val prefs = freshPrefs("task393_legacy_on")
        prefs.edit()
            .putBoolean("auto_trip_chaining_enabled", true)
            .commit()
        assertTrue(AppPreferencesManager.resolveInitialStandbyOneTapNotice(prefs))
        // Still true on next restart before user dismisses.
        assertTrue(AppPreferencesManager.resolveInitialStandbyOneTapNotice(prefs))

        prefs.edit()
            .putBoolean(AppPreferencesManager.KEY_STANDBY_ONE_TAP_NOTICE_DISMISSED, true)
            .commit()
        assertFalse(AppPreferencesManager.resolveInitialStandbyOneTapNotice(prefs))
    }

    @Test
    fun `all 7 locales define TASK-393 ready notification, one-tap notice, and precise-location strings`() {
        val en = getAppStrings("en")
        for (lang in listOf("en", "es", "fr", "de", "hi", "ja", "zh")) {
            val s = getAppStrings(lang)
            assertTrue("$lang notifReadyForNextTripTitle blank", s.notifReadyForNextTripTitle.isNotBlank())
            assertTrue("$lang notifReadyForNextTripBody blank", s.notifReadyForNextTripBody.isNotBlank())
            assertTrue("$lang notifReadyForNextTripStartAction blank", s.notifReadyForNextTripStartAction.isNotBlank())
            assertTrue("$lang standbyOneTapNotice blank", s.standbyOneTapNotice.isNotBlank())
            assertTrue("$lang preciseLocationNeededTitle blank", s.preciseLocationNeededTitle.isNotBlank())
            assertTrue("$lang preciseLocationNeededBody blank", s.preciseLocationNeededBody.isNotBlank())
            assertTrue("$lang allowPreciseLocation blank", s.allowPreciseLocation.isNotBlank())
            assertTrue("$lang openSettings blank", s.openSettings.isNotBlank())
            if (lang != "en") {
                assertTrue("$lang notifReadyForNextTripTitle not translated", s.notifReadyForNextTripTitle != en.notifReadyForNextTripTitle)
                assertTrue("$lang preciseLocationNeededTitle not translated", s.preciseLocationNeededTitle != en.preciseLocationNeededTitle)
                assertTrue("$lang standbyOneTapNotice not translated", s.standbyOneTapNotice != en.standbyOneTapNotice)
            }
        }
    }

    @Test
    fun `ready for next trip notification action parses cleanly as quick-start request`() {
        val req = QuickStartRequest.parse(
            action = QuickStartRequest.ACTION,
            personaName = RidePersona.AUTO.name,
            sourceName = QuickStartRequest.Source.SHORTCUT.name,
            nowMillis = 1_000L,
        )
        assertNotNull(req)
        assertEquals(RidePersona.AUTO, req!!.persona)
        assertTrue(QuickStartRequest.shouldStart(req, nowMillis = 2_000L, isTrackingIdle = true))
        assertFalse(QuickStartRequest.shouldStart(req, nowMillis = 2_000L, isTrackingIdle = false))
    }
}
