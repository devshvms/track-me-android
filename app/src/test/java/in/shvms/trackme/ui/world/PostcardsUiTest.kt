package `in`.shvms.trackme.ui.world

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.domain.gamification.GamificationEngine
import `in`.shvms.trackme.domain.gamification.GamificationFacts
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.gamification.GamificationCollectionScreen
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h740dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostcardsUiTest {
    @get:Rule val rule = createRobolectricComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.getSharedPreferences(POSTCARD_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        File(app.cacheDir, "postcards").deleteRecursively()
    }

    private fun loadTrail(): WorldTrail {
        val json = app.assets.open("world/checkpoints.json").bufferedReader().use { JSONObject(it.readText()) }
        return WorldTrail(json)
    }

    @Test
    fun `album shows unlocked names hides locked names and opens detail dialog`() {
        val strings = AppStrings()
        val trail = loadTrail()
        val store = PostcardStore(app)

        rule.setContent {
            var version by remember { mutableIntStateOf(0) }
            var selected by remember { mutableStateOf<PostcardState?>(null) }
            val states = remember(version) {
                Postcards.derive(
                    trail = trail,
                    progressMinutes = 20.0,
                    seenIds = store.seenIds(),
                    unlockDates = store.unlockDates(),
                )
            }
            PostcardAlbumSection(
                states = states,
                strings = strings,
                store = store,
                fallbackBitmap = null,
                refreshVersion = version,
                formatMinutesToGo = { "$it min to go" },
                onSelect = { selected = it },
            )
            selected?.let { card ->
                PostcardDetailDialog(
                    state = card,
                    total = states.size,
                    strings = strings,
                    store = store,
                    fallbackBitmap = null,
                    passedPersona = RidePersona.WALK,
                    showPassedLine = !card.seen,
                    onSeenMarked = { version++ },
                    onDismiss = { selected = null },
                )
            }
        }

        rule.onNodeWithText(strings.postcardsTitle).assertIsDisplayed()
        rule.onNodeWithText(strings.postcardsAlbumSub).assertIsDisplayed()
        rule.onNodeWithText(strings.postcardsNewTag).assertIsDisplayed()
        rule.onNodeWithText(strings.postcardLine_marina).assertDoesNotExist()
        rule.onNodeWithText(strings.postcardLine_lighthouse).assertDoesNotExist()
        rule.onNodeWithText("Marina").assertIsDisplayed()
        rule.onNodeWithText("Lighthouse").assertIsDisplayed()
        rule.onNodeWithText("Seaside Park").assertDoesNotExist()
        rule.onNodeWithText("Summit").assertDoesNotExist()
        rule.onNodeWithContentDescription("Postcard 3, locked").assertExists()
        rule.onNodeWithText("10 min to go").assertIsDisplayed()

        rule.onNodeWithText("Lighthouse").performClick()
        rule.onNodeWithText(strings.postcardShare).assertIsDisplayed()
        // The framed card renders on Dispatchers.IO (a spinner shows until then), which the
        // Compose test clock does not wait for, so wait for the card before asserting on it.
        rule.waitUntil(5_000) {
            rule.onAllNodesWithContentDescription(strings.postcardLine_lighthouse, substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithContentDescription(strings.postcardLine_lighthouse, substring = true).assertExists()
        rule.onNodeWithText(strings.postcardsSeeAll).assertIsDisplayed()
        rule.onNodeWithText(strings.postcardsPrivacy).assertIsDisplayed()
        rule.onNodeWithText(strings.close).assertIsDisplayed()
        rule.waitUntil(5_000) { "lighthouse" in store.seenIds() }
        assertTrue("lighthouse" in store.seenIds())

        rule.onNodeWithText(strings.close).performClick()
        rule.onNodeWithText(strings.postcardShare).assertDoesNotExist()
        rule.onNodeWithText(strings.postcardsNewTag).assertDoesNotExist()
    }

    @Test
    fun `world home badge shows new postcard dot and opens postcard before progress`() {
        val strings = AppStrings()
        var progressTaps = 0
        val summary = HomeDashboardSummary.empty(0).copy(
            gamificationActiveDurationMillis = 20 * 60_000L,
            gamificationActivityCount = 2,
        )

        rule.setContent {
            WorldHomeScreen(
                summary = summary,
                resolved = true,
                language = "en",
                motion = false,
                mode = "Walk",
                onStart = {},
                onMode = {},
                onHistory = {},
                onSelectWorld = {},
                imperial = false,
                onSettings = {},
                onProgress = { progressTaps++ },
            )
        }

        rule.waitUntil(10_000) { rule.onAllNodesWithContentDescription(strings.postcardNew, substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription(strings.postcardNew, substring = true).assertIsDisplayed().performClick()

        rule.onNodeWithText(strings.postcardShare).assertIsDisplayed()
        rule.onNodeWithText(strings.close).assertIsDisplayed()
        assertEquals(0, progressTaps)

        rule.onNodeWithText(strings.close).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(strings.postcardNew, substring = true).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithContentDescription(strings.postcardNew, substring = true).assertDoesNotExist()

        rule.onNodeWithContentDescription(strings.gamificationLevel1, substring = true).performClick()
        assertEquals(1, progressTaps)
    }

    @Test
    fun `gamification collection screen hides postcards when rx_home_world flag is off`() {
        val strings = AppStrings()
        val snapshot = GamificationEngine.deriveSnapshot(
            GamificationFacts(
                lifetimeActivityCount = 3,
                lifetimeActiveDurationMillis = 45 * 60_000L,
            ),
        )

        rule.setContent {
            GamificationCollectionScreen(
                snapshot = snapshot,
                achievements = emptyList(),
                strings = strings,
                onNavigateBack = {},
            )
        }

        rule.onNodeWithText(strings.gamificationMyProgress).assertIsDisplayed()
        rule.onNodeWithText(strings.postcardsTitle).assertDoesNotExist()
    }

    @Test
    fun `all 24 postcard lines exist in all 7 languages and respect script italics`() {
        val ids = listOf(
            "marina", "lighthouse", "park", "oldtown", "gate", "sunflower", "windmill", "orchard",
            "bridge", "millpond", "pines", "waterfall", "fort", "canyon", "desertgate", "mesa",
            "dryfalls", "camp", "switchback", "eagle", "glacier", "ridge", "summit", "launch",
        )
        for (code in SUPPORTED_LANGUAGE_CODES) {
            val s = getAppStrings(code)
            val loc = Locale.forLanguageTag(code)
            for (id in ids) {
                val line = Postcards.postcardLine(id, s)
                assertTrue("$code:$id blank", line.isNotBlank())
                val expectedItalic = code in setOf("en", "es", "fr", "de")
                assertEquals("$code:$id italic", expectedItalic, Postcards.isItalicLine(line, loc))
                // Script check also catches in-app picker when device locale is English
                assertEquals("$code:$id italic(en)", expectedItalic, Postcards.isItalicLine(line, Locale.ENGLISH))
            }
        }
    }

    @Test
    fun `render open postcard bitmaps for en and longest de Plains Gate line`() {
        val photo = Bitmap.createBitmap(720, 720, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawColor(android.graphics.Color.parseColor("#B8E0F7"))
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.parseColor("#E3C26E") }
            c.drawRect(0f, 440f, 720f, 720f, p)
        }
        val outDir = File("../qa/1.9.8/task-458").apply { mkdirs() }
        val en = getAppStrings("en")
        val enBmp = Postcards.renderFramedBitmap(
            photo = photo,
            title = en.checkpointGate,
            countText = "Postcard 5 of 23",
            unlockDateMillis = 1766620800000L, // 25 Dec 2025
            locale = Locale.UK,
            line = en.postcardLine_gate,
        )
        FileOutputStream(File(outDir, "android_postcard_open_en.png")).use {
            enBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val de = getAppStrings("de")
        val deBmp = Postcards.renderFramedBitmap(
            photo = photo,
            title = de.checkpointGate,
            countText = "Postkarte 5 von 23",
            unlockDateMillis = 1766620800000L,
            locale = Locale.GERMANY,
            line = de.postcardLine_gate,
        )
        FileOutputStream(File(outDir, "android_postcard_open_de_gate.png")).use {
            deBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        assertTrue(enBmp.width == 1080 && deBmp.height == 1350)
    }
}
