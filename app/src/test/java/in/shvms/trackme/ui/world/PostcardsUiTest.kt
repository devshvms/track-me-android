package `in`.shvms.trackme.ui.world

import android.app.Application
import android.content.Context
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
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h740dp")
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
        rule.onNodeWithText("Marina").assertIsDisplayed()
        rule.onNodeWithText("Lighthouse").assertIsDisplayed()
        rule.onNodeWithText("Seaside Park").assertDoesNotExist()
        rule.onNodeWithText("Summit").assertDoesNotExist()
        rule.onNodeWithContentDescription("Postcard 3, locked").assertExists()
        rule.onNodeWithText("10 min to go").assertIsDisplayed()

        rule.onNodeWithText("Lighthouse").performClick()
        rule.onNodeWithText(strings.postcardShare).assertIsDisplayed()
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
}
