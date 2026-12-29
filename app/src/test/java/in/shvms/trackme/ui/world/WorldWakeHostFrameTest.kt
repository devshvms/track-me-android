package `in`.shvms.trackme.ui.world

import android.app.Application
import android.webkit.WebView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h740dp")
class WorldWakeHostFrameTest {
    @get:Rule val rule = createRobolectricComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `detach of replaced WebView does not clear newly attached WebView`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val bridge = WorldBridge(setOf("marina"))
        val oldWeb = WebView(app)
        val newWeb = WebView(app)
        bridge.attach(oldWeb)
        bridge.attach(newWeb)
        // Must NOT throw or clear newWeb; subsequent confirmFrame still targets newWeb.
        bridge.detach(oldWeb)
        val field = WorldBridge::class.java.getDeclaredField("view").apply { isAccessible = true }
        assertTrue(field.get(bridge) === newWeb)
        bridge.detach(newWeb)
        assertTrue(field.get(bridge) == null)
    }

    @Test
    fun `dead WebView after ON_STOP and ON_START triggers wake rebuild within 2s`() {
        val owner = FakeLifecycleOwner()
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        val reasons = mutableListOf<String?>()
        val tiers = mutableListOf<String>()
        lateinit var testBridge: WorldBridge

        rule.mainClock.autoAdvance = false
        rule.setContent {
            val context = LocalContext.current
            val assets = remember { WorldAssets(context, "en") }
            val bridge = remember {
                WorldBridge(assets.trail.checkpoints.map { it.id }.toSet()).also { testBridge = it }
            }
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

        // Simulate a live, rendered WebView with an initial confirmed frame.
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        val field = WorldBridge::class.java.getDeclaredField("view").apply { isAccessible = true }
        val firstWeb = field.get(testBridge) as WebView
        rule.runOnIdle {
            firstWeb.webViewClient.onPageFinished(firstWeb, "file:///android_asset/world/world.html")
            testBridge.postMessage("""{"type":"ready","tier":"medium","firstFrameMs":120}""")
            testBridge.postMessage("""{"type":"hostFrame"}""")
        }
        rule.mainClock.advanceTimeBy(500L)
        rule.waitForIdle()
        assertEquals(listOf("medium"), tiers)

        // Phone sleeps/locks (ON_STOP) and wakes (ON_START), but WebView silently stopped answering.
        rule.runOnIdle { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.runOnIdle { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START) }

        // After the 2s wake probe timeout, WorldSurface must rebuild with a brand new WebView instance.
        rule.mainClock.advanceTimeBy(WORLD_WAKE_FRAME_TIMEOUT_MS + 500L)
        rule.waitForIdle()
        val secondWeb = field.get(testBridge) as WebView
        assertTrue("Expected a rebuilt WebView after wake probe timeout", secondWeb !== firstWeb)
        assertEquals(listOf<String?>(null), reasons)
    }

    @Test
    fun `live WebView answering fresh hostFrame after wake is NOT rebuilt`() {
        val owner = FakeLifecycleOwner()
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lateinit var testBridge: WorldBridge

        rule.mainClock.autoAdvance = false
        rule.setContent {
            val context = LocalContext.current
            val assets = remember { WorldAssets(context, "en") }
            val bridge = remember {
                WorldBridge(assets.trail.checkpoints.map { it.id }.toSet()).also { testBridge = it }
            }
            val progress = remember { assets.trail.at(0.0) }
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                WorldSurface(
                    assets = assets,
                    progress = progress,
                    bridge = bridge,
                    motion = true,
                    resolved = true,
                    onTap = {},
                    onTier = {},
                )
            }
        }

        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        val field = WorldBridge::class.java.getDeclaredField("view").apply { isAccessible = true }
        val firstWeb = field.get(testBridge) as WebView
        rule.runOnIdle {
            firstWeb.webViewClient.onPageFinished(firstWeb, "file:///android_asset/world/world.html")
            testBridge.postMessage("""{"type":"ready","tier":"medium","firstFrameMs":100}""")
            testBridge.postMessage("""{"type":"hostFrame"}""")
        }
        rule.mainClock.advanceTimeBy(300L)
        rule.waitForIdle()

        rule.runOnIdle { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.runOnIdle { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START) }
        rule.mainClock.advanceTimeBy(300L)
        rule.runOnIdle { testBridge.postMessage("""{"type":"hostFrame"}""") }
        rule.mainClock.advanceTimeBy(WORLD_WAKE_FRAME_TIMEOUT_MS + 1_000L)
        rule.waitForIdle()

        val afterWakeWeb = field.get(testBridge) as WebView
        assertTrue("Healthy WebView should be kept after answering fresh hostFrame", afterWakeWeb === firstWeb)
    }
}
