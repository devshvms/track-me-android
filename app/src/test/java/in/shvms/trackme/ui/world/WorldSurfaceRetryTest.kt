package `in`.shvms.trackme.ui.world

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h740dp")
class WorldSurfaceRetryTest {
    @get:Rule val rule = createRobolectricComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `fallback fires only after third escalating timeout and ON_START clears sticky failure`() {
        val owner = FakeLifecycleOwner()
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        val reasons = mutableListOf<String?>()
        val tiers = mutableListOf<String>()

        rule.mainClock.autoAdvance = false
        rule.setContent {
            val context = LocalContext.current
            val assets = remember { WorldAssets(context, "en") }
            val bridge = remember { WorldBridge(assets.trail.checkpoints.map { it.id }.toSet()) }
            val progress = remember { assets.trail.at(0.0) }
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                WorldSurface(
                    assets = assets,
                    progress = progress,
                    bridge = bridge,
                    motion = true,
                    resolved = true,
                    onTap = {},
                    onTier = { tiers.add(it) },
                    onFallbackReason = { reasons.add(it) },
                )
            }
        }

        // Initial frame: no fallback yet.
        rule.mainClock.advanceTimeBy(1_000L)
        rule.waitForIdle()
        assertEquals(listOf<String?>(null), reasons)
        assertEquals(emptyList<String>(), tiers)

        // First timeout (5s) triggers retry 1 instead of sticky fallback.
        rule.mainClock.advanceTimeBy(4_500L)
        rule.waitForIdle()
        assertEquals(listOf<String?>(null), reasons)
        assertEquals(emptyList<String>(), tiers)

        // Second timeout (10s) triggers retry 2 instead of sticky fallback.
        rule.mainClock.advanceTimeBy(10_500L)
        rule.waitForIdle()
        assertEquals(listOf<String?>(null), reasons)
        assertEquals(emptyList<String>(), tiers)

        // Third timeout (15s) exhausts retries and settles on fallback.
        rule.mainClock.advanceTimeBy(15_500L)
        rule.waitForIdle()
        assertEquals(listOf(null, "no_webgl"), reasons)
        assertEquals(listOf("fallback"), tiers)

        // Returning to foreground clears sticky failure and retries.
        rule.runOnIdle {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.runOnIdle {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        rule.mainClock.advanceTimeBy(500L)
        rule.waitForIdle()
        assertEquals(listOf(null, "no_webgl", null), reasons)

        // Still retrying after first 5s timeout of the new cycle.
        rule.mainClock.advanceTimeBy(5_500L)
        rule.waitForIdle()
        assertEquals(listOf(null, "no_webgl", null), reasons)
    }
}
