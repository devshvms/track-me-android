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

    @Test
    fun `ready for next trip body opens Home and only the Start button starts a ride`() {
        val context = RuntimeEnvironment.getApplication()
        val intents = `in`.shvms.trackme.service.TrackingService.readyForNextTripIntents(context)
        // Body: plain open of the app, carrying nothing QuickStartRequest would act on.
        assertEquals(null, intents.open.action)
        assertEquals(null, QuickStartRequest.parse(
            action = intents.open.action,
            personaName = intents.open.getStringExtra(QuickStartRequest.EXTRA_PERSONA),
            sourceName = intents.open.getStringExtra(QuickStartRequest.EXTRA_SOURCE),
            nowMillis = 1_000L,
        ))
        // Start button: the quick-start request, as before.
        val start = QuickStartRequest.parse(
            action = intents.start.action,
            personaName = intents.start.getStringExtra(QuickStartRequest.EXTRA_PERSONA),
            sourceName = intents.start.getStringExtra(QuickStartRequest.EXTRA_SOURCE),
            nowMillis = 1_000L,
        )
        assertNotNull(start)
        assertEquals(RidePersona.AUTO, start!!.persona)
        // Distinct PendingIntents: different request codes, and the intents differ by action.
        assertFalse(intents.open.filterEquals(intents.start))
        assertTrue(
            `in`.shvms.trackme.service.TrackingService.READY_FOR_NEXT_TRIP_OPEN_REQUEST_CODE !=
                `in`.shvms.trackme.service.TrackingService.READY_FOR_NEXT_TRIP_NOTIFICATION_ID,
        )
    }

    @Test
    fun `hands-free copy no longer promises auto-start, in all 7 locales`() {
        val en = getAppStrings("en")
        assertEquals(
            "Ends your ride automatically when you stop indoors. Start the next one with one tap from the notification.",
            en.autoTripChainingSubtitle,
        )
        assertEquals("Auto-stop trips indoors · one tap to start the next", en.handsFreeTipSubtitle)
        for (lang in listOf("es", "fr", "de", "hi", "ja", "zh")) {
            val s = getAppStrings(lang)
            assertTrue("$lang autoTripChainingSubtitle not translated", s.autoTripChainingSubtitle != en.autoTripChainingSubtitle)
            assertTrue("$lang handsFreeTipSubtitle not translated", s.handsFreeTipSubtitle != en.handsFreeTipSubtitle)
        }
    }

    @Test
    fun `the five remaining hands-free strings use Product's wording, in all 7 locales`() {
        val en = getAppStrings("en")
        val english = mapOf(
            "standbyBannerSubtitle" to en.standbyBannerSubtitle,
            "discardRideHandsFreeMessage" to en.discardRideHandsFreeMessage,
            "discardAndAutoStartNextTrip" to en.discardAndAutoStartNextTrip,
            "postRideHandsFreeChip" to en.postRideHandsFreeChip,
            "notifAutoTripStartedTitle" to en.notifAutoTripStartedTitle,
        )
        // SCOPE_1.9.6 §4, verbatim.
        assertEquals(
            "Ready for your next ride. Tap Start in the notification when you head out (stops after 2 hours).",
            english["standbyBannerSubtitle"],
        )
        assertEquals(
            "No movement detected (<50 m). Testing indoors? Discard this test. With hands-free on, TrackMe ends rides by itself and your next one starts with one tap.",
            english["discardRideHandsFreeMessage"],
        )
        assertEquals("Discard & get ready for next trip", english["discardAndAutoStartNextTrip"])
        assertEquals("Auto-stop rides · one-tap start next time", english["postRideHandsFreeChip"])
        assertEquals("Ride started", english["notifAutoTripStartedTitle"])
        // Android has no automatic start any more: no catalog may still promise one.
        val promises = listOf("auto-start", "automatically started", "autostart")
        for (lang in listOf("en", "es", "fr", "de", "hi", "ja", "zh")) {
            val s = getAppStrings(lang)
            val values = listOf(
                s.standbyBannerSubtitle, s.discardRideHandsFreeMessage, s.discardAndAutoStartNextTrip,
                s.postRideHandsFreeChip, s.notifAutoTripStartedTitle,
            )
            values.forEach { value ->
                assertFalse("$lang still promises auto-start: $value", promises.any { value.lowercase().contains(it) })
                if (lang != "en") assertFalse("$lang not translated: $value", value in english.values)
            }
        }
    }
}
