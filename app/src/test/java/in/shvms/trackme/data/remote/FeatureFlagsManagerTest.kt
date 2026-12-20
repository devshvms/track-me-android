package `in`.shvms.trackme.data.remote

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.analytics.TelemetryEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FeatureFlagsManagerTest {

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(FeatureFlagsManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `offline first launch defaults every flag fail-closed to false without touching trackme_prefs`() {
        val manager = FeatureFlagsManager(context)
        FeatureFlag.entries.forEach { flag ->
            assertFalse("${flag.key} must default false", manager.isEnabled(flag))
        }
        val mainPrefs = context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE)
        assertTrue("FeatureFlagsManager must never write to trackme_prefs", mainPrefs.all.isEmpty())
    }

    @Test
    fun `parser rejects non-boolean and unknown values cleanly`() {
        val parsed = FeatureFlagsManager.parseFeatureFlagPayload(
            mapOf(
                FeatureFlag.RX_JOIN_RIDES.key to true,
                FeatureFlag.RX_LIVE_IDLE_CADENCE.key to "true",
                FeatureFlag.RX_PATH_MATCHING.key to 1,
                FeatureFlag.RX_FASTEST_SPLITS.key to mapOf("enabled" to true),
                FeatureFlag.RX_WALK_DEPARTURE.key to null,
                "unknown_flag" to true,
            )
        )
        assertTrue(parsed[FeatureFlag.RX_JOIN_RIDES] == true)
        assertFalse(parsed[FeatureFlag.RX_LIVE_IDLE_CADENCE] == true)
        assertFalse(parsed[FeatureFlag.RX_PATH_MATCHING] == true)
        assertFalse(parsed[FeatureFlag.RX_FASTEST_SPLITS] == true)
        assertFalse(parsed[FeatureFlag.RX_WALK_DEPARTURE] == true)
        assertEquals(FeatureFlag.entries.size, parsed.size)
    }

    @Test
    fun `cached remote values survive offline restart and flip back on remote disable or missing doc`() {
        val prefs = context.getSharedPreferences(FeatureFlagsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val first = FeatureFlagsManager(prefs, clockMillis = { 1_700_000_000_000L })
        first.applyRemoteDocument(
            mapOf(
                FeatureFlag.RX_JOIN_RIDES.key to true,
                FeatureFlag.RX_RIDE_INSPECTION.key to true,
            )
        )
        assertTrue(first.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertNotNull(first.lastRemoteSyncEpochMillis())

        // Offline restart reads persisted dedicated prefs without network
        val restarted = FeatureFlagsManager(prefs, clockMillis = { 1_700_000_005_000L })
        assertTrue(restarted.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertTrue(restarted.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))
        assertFalse(restarted.isEnabled(FeatureFlag.RX_SHARE_STUDIO))

        // Remote disable flips cached true -> false
        restarted.applyRemoteDocument(mapOf(FeatureFlag.RX_JOIN_RIDES.key to false))
        assertFalse(restarted.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertFalse(restarted.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))

        // Missing doc clears overrides back to baked-in defaults
        restarted.applyRemoteDocument(mapOf(FeatureFlag.RX_SHARE_STUDIO.key to true))
        assertTrue(restarted.isEnabled(FeatureFlag.RX_SHARE_STUDIO))
        restarted.clearRemoteOverrides()
        assertFalse(restarted.isEnabled(FeatureFlag.RX_SHARE_STUDIO))

        // Verify trackme_prefs stayed completely untouched throughout
        assertTrue(context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `offline relaunch with persisted override ignores empty cache snapshot and clears only on server-confirmed deletion`() {
        val prefs = context.getSharedPreferences(FeatureFlagsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val first = FeatureFlagsManager(prefs, clockMillis = { 1_700_000_000_000L })
        first.handleSnapshot(
            exists = true,
            isFromCache = false,
            data = mapOf(
                FeatureFlag.RX_JOIN_RIDES.key to true,
                FeatureFlag.RX_RIDE_INSPECTION.key to true,
            ),
        )
        assertTrue(first.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertTrue(first.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))
        assertEquals(1_700_000_000_000L, first.lastRemoteSyncEpochMillis())

        // Offline relaunch reads persisted overrides before any server snapshot arrives.
        val restarted = FeatureFlagsManager(prefs, clockMillis = { 1_700_000_005_000L })
        assertTrue(restarted.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertTrue(restarted.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))

        // Empty Firestore cache reports missing doc: must NOT clear persisted overrides or timestamp.
        restarted.handleSnapshot(exists = false, isFromCache = true, data = null)
        assertTrue(restarted.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertTrue(restarted.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))
        assertEquals(1_700_000_000_000L, restarted.lastRemoteSyncEpochMillis())

        val afterCacheMissRestart = FeatureFlagsManager(prefs, clockMillis = { 1_700_000_006_000L })
        assertTrue(afterCacheMissRestart.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertTrue(afterCacheMissRestart.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))

        // Real server-confirmed deletion clears overrides and persists cleared state.
        restarted.handleSnapshot(exists = false, isFromCache = false, data = null)
        assertFalse(restarted.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertFalse(restarted.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))
        assertEquals(1_700_000_005_000L, restarted.lastRemoteSyncEpochMillis())

        val afterServerDeleteRestart = FeatureFlagsManager(prefs, clockMillis = { 1_700_000_010_000L })
        assertFalse(afterServerDeleteRestart.isEnabled(FeatureFlag.RX_JOIN_RIDES))
        assertFalse(afterServerDeleteRestart.isEnabled(FeatureFlag.RX_RIDE_INSPECTION))

        assertTrue(context.getSharedPreferences("trackme_prefs", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `feature flags remain decoupled from telemetry delivery suppression`() {
        val prefs = context.getSharedPreferences(FeatureFlagsManager.PREFS_NAME, Context.MODE_PRIVATE)
        val manager = FeatureFlagsManager(prefs)
        manager.applyRemoteDocument(mapOf(FeatureFlag.RX_ACHIEVEMENTS.key to true))
        assertTrue(manager.isEnabled(FeatureFlag.RX_ACHIEVEMENTS))
        // Guard from source that FeatureFlagsManager never imports or checks TelemetryEnvironment/AnalyticsManager
        var dir: java.io.File? = java.io.File("").absoluteFile
        var sourceText: String? = null
        while (dir != null && sourceText == null) {
            val candidate = java.io.File(dir, "app/src/main/java/in/shvms/trackme/data/remote/FeatureFlagsManager.kt")
            val alt = java.io.File(dir, "src/main/java/in/shvms/trackme/data/remote/FeatureFlagsManager.kt")
            sourceText = candidate.takeIf { it.exists() }?.readText() ?: alt.takeIf { it.exists() }?.readText()
            dir = dir.parentFile
        }
        assertNotNull("FeatureFlagsManager.kt must be readable", sourceText)
        assertFalse(sourceText!!.contains("TelemetryEnvironment"))
        assertFalse(sourceText.contains("AnalyticsManager"))
        assertFalse(sourceText.contains("telemetry_settings"))
        assertTrue(sourceText.contains("MetadataChanges.INCLUDE"))
        assertTrue(sourceText.contains("snapshot.metadata.isFromCache"))
    }
}
