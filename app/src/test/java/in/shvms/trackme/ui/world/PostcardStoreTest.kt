package `in`.shvms.trackme.ui.world

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import java.io.File
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PostcardStoreTest {

    private fun loadTrail(): WorldTrail {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val json = app.assets.open("world/checkpoints.json").bufferedReader().use { JSONObject(it.readText()) }
        return WorldTrail(json)
    }

    @Test
    fun `derive unlocks Marina from day 0 without phantom badge and tracks next progress`() {
        val trail = loadTrail()
        val day0 = Postcards.derive(trail, progressMinutes = 0.0, seenIds = emptySet())
        assertEquals(23, day0.size)
        assertTrue(day0[0].unlocked)
        assertTrue("Marina should not trigger phantom New postcard dot", day0[0].seen)
        assertTrue(Postcards.unseenUnlocked(day0).isEmpty())
        assertTrue(day0[1].isNext)
        assertEquals(10, day0[1].minutesToGo)

        val mid = Postcards.derive(trail, progressMinutes = 20.0, seenIds = emptySet())
        assertTrue(mid[0].unlocked && mid[1].unlocked)
        assertFalse(mid[2].unlocked)
        assertEquals(listOf("lighthouse"), Postcards.unseenUnlocked(mid).map { it.id })
        assertTrue(mid[2].isNext)
        assertEquals(10, mid[2].minutesToGo)
        assertEquals(0.5f, mid[2].progressToNext, 0.01f)
    }

    @Test
    fun `seen state and unlock date persist cleanly in dedicated prefs`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("test_postcards_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val dir = File(app.cacheDir, "test_postcards_cache").apply { deleteRecursively() }
        val store = PostcardStore(prefs, dir)

        assertTrue(store.seenIds().isEmpty())
        store.markSeen("lighthouse")
        store.recordUnlockIfAbsent("lighthouse", 1_766_700_000_000L)
        store.recordUnlockIfAbsent("lighthouse", 1_766_999_999_999L)

        assertEquals(setOf("lighthouse"), store.seenIds())
        assertEquals(1_766_700_000_000L, store.unlockDates()["lighthouse"])
    }

    @Test
    fun `all 24 checkpoint names and postcard strings are present across 7 languages`() {
        val ids = listOf(
            "marina", "lighthouse", "park", "oldtown", "gate", "sunflower", "windmill", "orchard",
            "bridge", "millpond", "pines", "waterfall", "fort", "canyon", "desertgate", "mesa",
            "dryfalls", "camp", "switchback", "eagle", "glacier", "ridge", "summit", "launch",
        )
        for (lang in SUPPORTED_LANGUAGE_CODES) {
            val s = getAppStrings(lang)
            for (id in ids) {
                val name = Postcards.checkpointName(id, s)
                assertTrue("Blank checkpoint $id in $lang", name.isNotBlank())
                assertFalse("Fallback raw id $id in $lang", name == id)
            }
            val fake = PostcardState(4, "gate", 120, unlocked = true, seen = false, unlockDateMillis = null, isNext = false, minutesToGo = 0, progressToNext = 1f)
            assertTrue(Postcards.countLabel(fake, 23, s, Locale.forLanguageTag(lang)).contains("5"))
            assertTrue(Postcards.lockedA11yLabel(fake, s, Locale.forLanguageTag(lang)).contains("5"))
            assertTrue(Postcards.passedText(RidePersona.WALK, "Lighthouse", s, Locale.forLanguageTag(lang)).contains("Lighthouse"))
            assertTrue(Postcards.passedText(RidePersona.RUN, "Lighthouse", s, Locale.forLanguageTag(lang)).contains("Lighthouse"))
            assertTrue(Postcards.passedText(RidePersona.CYCLING, "Lighthouse", s, Locale.forLanguageTag(lang)).contains("Lighthouse"))
            assertTrue(Postcards.passedText(RidePersona.CAR_DRIVE, "Lighthouse", s, Locale.forLanguageTag(lang)).contains("Lighthouse"))
        }
    }

    @Test
    fun `share link uses exact UTM campaign and activity wording maps Cycle Bike Auto to Ride`() {
        assertEquals("https://trackme.shvms.in/get?utm_campaign=postcard", POSTCARD_SHARE_LINK)
        val en = getAppStrings("en")
        assertEquals("You passed Lighthouse on your walk.", Postcards.passedText(RidePersona.WALK, "Lighthouse", en, Locale.US))
        assertEquals("You passed Lighthouse on your run.", Postcards.passedText(RidePersona.RUN, "Lighthouse", en, Locale.US))
        assertEquals("You passed Lighthouse on your ride.", Postcards.passedText(RidePersona.CYCLING, "Lighthouse", en, Locale.US))
        assertEquals("You passed Lighthouse on your ride.", Postcards.passedText(RidePersona.BIKE_DRIVE, "Lighthouse", en, Locale.US))
        assertEquals("You passed Lighthouse on your ride.", Postcards.passedText(RidePersona.AUTO, "Lighthouse", en, Locale.US))
        assertEquals("You passed Lighthouse on your drive.", Postcards.passedText(RidePersona.CAR_DRIVE, "Lighthouse", en, Locale.US))
    }

    @Test
    fun `renderFramedBitmap returns portrait postcard with expected dimensions even without cached photo`() {
        val samplePhoto = Bitmap.createBitmap(360, 450, Bitmap.Config.ARGB_8888)
        val framed = Postcards.renderFramedBitmap(
            photo = samplePhoto,
            title = "Lighthouse",
            countText = "Postcard 2 of 23",
            unlockDateMillis = 1_766_700_000_000L,
            locale = Locale.US,
            width = 720,
            height = 900,
        )
        assertNotNull(framed)
        assertEquals(720, framed.width)
        assertEquals(900, framed.height)

        val fallback = Postcards.renderFramedBitmap(
            photo = null,
            title = "Summit",
            countText = "Postcard 23 of 23",
            unlockDateMillis = null,
            locale = Locale.US,
            width = 720,
            height = 900,
        )
        assertEquals(720, fallback.width)
        assertEquals(900, fallback.height)
    }

    @Test
    fun `saveSnapshotDataUrl rejects non-PNG input and caches valid PNG`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("test_postcards_cache_prefs", Context.MODE_PRIVATE)
        val dir = File(app.cacheDir, "test_postcards_png").apply { deleteRecursively() }
        val store = PostcardStore(prefs, dir)
        assertFalse(store.saveSnapshotDataUrl("lighthouse", "not-a-data-url"))
        assertNull(store.loadCachedBitmap("lighthouse"))

        val bmp = Bitmap.createBitmap(40, 50, Bitmap.Config.ARGB_8888)
        val baos = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        val encoded = "data:image/png;base64," + android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
        assertTrue(store.saveSnapshotDataUrl("lighthouse", encoded))
        assertTrue(store.hasCachedImage("lighthouse"))
        assertNotNull(store.loadCachedBitmap("lighthouse"))
    }
}
