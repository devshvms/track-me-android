package `in`.shvms.trackme.ui.world

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.config.AppConfig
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

    @Test
    fun `sharePostcardIntent writes to configured export dir and returns chooser with content uri`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("test_postcards_share_prefs", Context.MODE_PRIVATE)
        val dir = File(app.cacheDir, "test_postcards_share").apply { deleteRecursively() }
        val store = PostcardStore(prefs, dir)
        val state = PostcardState(
            index = 1,
            id = "lighthouse",
            thresholdMinutes = 10,
            unlocked = true,
            seen = true,
            unlockDateMillis = 1_766_700_000_000L,
            isNext = false,
            minutesToGo = 0,
            progressToNext = 1f,
        )
        val bmp = Bitmap.createBitmap(108, 135, Bitmap.Config.ARGB_8888)

        val chooser = store.sharePostcardIntent(app, state, bmp, "Share postcard")

        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals("Share postcard", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE)?.toString())
        val send = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        }
        assertNotNull(send)
        assertEquals(Intent.ACTION_SEND, send!!.action)
        assertEquals("image/png", send.type)
        assertEquals(POSTCARD_SHARE_LINK, send.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue((send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        val stream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        }
        assertNotNull(stream)
        assertEquals("content", stream!!.scheme)
        assertEquals("${app.packageName}.provider", stream.authority)
        assertTrue(File(File(app.cacheDir, AppConfig.EXPORT_DIR_NAME), "postcard_lighthouse.png").isFile)
    }

    @Test
    fun `four 1208 board texts present in 7 languages and card date omits year`() {
        val en = getAppStrings("en")
        assertEquals("One for each place you pass in TrackMe World.", en.postcardsAlbumSub)
        assertEquals("See all postcards", en.postcardsSeeAll)
        assertEquals("Imaginary places only. The picture never shows where you really went.", en.postcardsPrivacy)
        assertEquals("New", en.postcardsNewTag)

        for (lang in SUPPORTED_LANGUAGE_CODES) {
            val s = getAppStrings(lang)
            assertTrue("postcardsAlbumSub blank in $lang", s.postcardsAlbumSub.isNotBlank())
            assertTrue("postcardsSeeAll blank in $lang", s.postcardsSeeAll.isNotBlank())
            assertTrue("postcardsPrivacy blank in $lang", s.postcardsPrivacy.isNotBlank())
            assertTrue("postcardsNewTag blank in $lang", s.postcardsNewTag.isNotBlank())
            if (lang != "en") {
                assertFalse("postcardsAlbumSub English in $lang", s.postcardsAlbumSub == en.postcardsAlbumSub)
                assertFalse("postcardsSeeAll English in $lang", s.postcardsSeeAll == en.postcardsSeeAll)
                assertFalse("postcardsPrivacy English in $lang", s.postcardsPrivacy == en.postcardsPrivacy)
                assertFalse("worldLastTrip English in $lang", s.worldLastTrip == en.worldLastTrip)
                assertFalse("dashboardThisWeek English in $lang", s.dashboardThisWeek == en.dashboardThisWeek)
                assertFalse("personaWalk English in $lang", s.personaLabel(RidePersona.WALK) == en.personaLabel(RidePersona.WALK))
            }
        }

        // Dec 25, 2026 UTC
        val dec25 = java.time.LocalDate.of(2026, 12, 25)
            .atTime(12, 0)
            .toInstant(java.time.ZoneOffset.UTC)
            .toEpochMilli()
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val us = Postcards.formatCardDate(dec25, Locale.US, utc)
        val gb = Postcards.formatCardDate(dec25, Locale.UK, utc)
        val de = Postcards.formatCardDate(dec25, Locale.GERMANY, utc)
        assertTrue("Expected Dec & 25 without year in en-US, got $us", us.contains("Dec") && us.contains("25") && !us.contains("2026"))
        assertTrue("Expected 25 & Dec without year in en-GB, got $gb", gb.contains("25") && gb.contains("Dec") && !gb.contains("2026"))
        assertTrue("Expected 25 & Dez without year in de, got $de", de.contains("25") && de.contains("Dez") && !de.contains("2026"))
    }

    @Test
    fun `seedExistingUnlockedIfNeeded marks all prior checkpoints seen except newest and is idempotent`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("test_postcards_seed_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val dir = File(app.cacheDir, "test_postcards_seed_cache").apply { deleteRecursively() }
        val store = PostcardStore(prefs, dir)
        val trail = loadTrail()
        val pastDesertGate = trail.checkpoints.take(15).map { it.id }

        assertTrue(store.seedExistingUnlockedIfNeeded(pastDesertGate))
        val seededStates = Postcards.derive(trail, progressMinutes = 3000.0, seenIds = store.seenIds())
        assertEquals(listOf("desertgate"), Postcards.unseenUnlocked(seededStates).map { it.id })

        // Subsequent launch with a newly earned checkpoint must NOT auto-mark desertgate or mesa seen.
        val afterMesa = trail.checkpoints.take(16).map { it.id }
        assertFalse(store.seedExistingUnlockedIfNeeded(afterMesa))
        val laterStates = Postcards.derive(trail, progressMinutes = 3600.0, seenIds = store.seenIds())
        assertEquals(listOf("desertgate", "mesa"), Postcards.unseenUnlocked(laterStates).map { it.id })
    }

    @Test
    fun `all 23 bundled checkpoint fallback webps exist and unknown id returns null`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("test_postcards_bundled_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val dir = File(app.cacheDir, "test_postcards_bundled_cache").apply { deleteRecursively() }
        val store = PostcardStore(prefs, dir)
        val trail = loadTrail()

        assertEquals(23, trail.checkpoints.size)
        val hashes = mutableSetOf<String>()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        for (cp in trail.checkpoints) {
            val bytes = app.assets.open("world/fallback/checkpoints/${cp.id}.webp").use { it.readBytes() }
            assertTrue("Empty WebP for ${cp.id}", bytes.size > 1000)
            val hash = md.digest(bytes).joinToString("") { "%02x".format(it) }
            assertTrue("Duplicate WebP for ${cp.id}", hashes.add(hash))
        }
        assertNull(store.loadBundledCheckpointBitmap(app, "does_not_exist"))
        assertNull(store.loadBundledCheckpointBitmap(app, "../marina"))
    }

    @Test
    fun `world pause banner strings exist and are localized across 7 languages`() {
        val en = getAppStrings("en")
        assertEquals("3D is paused while power saving is on", en.worldPausedBattery)
        assertEquals("3D is paused because animations are off", en.worldPausedMotion)
        assertEquals("Show 3D", en.worldShow3d)
        for (lang in SUPPORTED_LANGUAGE_CODES) {
            val s = getAppStrings(lang)
            assertTrue("worldPausedBattery blank in $lang", s.worldPausedBattery.isNotBlank())
            assertTrue("worldPausedMotion blank in $lang", s.worldPausedMotion.isNotBlank())
            assertTrue("worldShow3d blank in $lang", s.worldShow3d.isNotBlank())
            if (lang != "en") {
                assertFalse("worldPausedBattery English in $lang", s.worldPausedBattery == en.worldPausedBattery)
                assertFalse("worldPausedMotion English in $lang", s.worldPausedMotion == en.worldPausedMotion)
                assertFalse("worldShow3d English in $lang", s.worldShow3d == en.worldShow3d)
            }
        }
    }
}
