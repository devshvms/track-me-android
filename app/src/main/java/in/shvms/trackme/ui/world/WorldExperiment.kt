package `in`.shvms.trackme.ui.world

import android.content.Context
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.posthog.PostHog
import `in`.shvms.trackme.BuildConfig
import `in`.shvms.trackme.TrackMeApp
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.analytics.InstallEventPolicy
import `in`.shvms.trackme.data.remote.FeatureFlag
import kotlin.random.Random

internal const val WORLD_PREFS = "trackme_world"

internal fun chooseWorldArm(fresh: Boolean, randomWorld: Boolean): String =
    if (!fresh) "existing" else if (randomWorld) "world" else "control"

internal fun worldEvent(name: String, vararg values: Pair<String, Any>) {
    if (AnalyticsManager.isTelemetryEnabled.value) PostHog.capture(name, properties = mapOf(*values))
}

@Composable
internal fun worldEnabled(app: TrackMeApp): Boolean {
    val flags by app.featureFlagsManager.flags.collectAsStateWithLifecycle()
    val prefs = remember { app.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE) }
    if (BuildConfig.DEBUG) {
        when (prefs.getString("rx_home_world_force", null)) {
            "world" -> return true
            "control" -> return false
        }
    }
    if (flags[FeatureFlag.RX_HOME_WORLD] != true) return false
    val arm = remember {
        prefs.getString("arm", null) ?: run {
            val fresh = runCatching {
                @Suppress("DEPRECATION")
                val info = app.packageManager.getPackageInfo(app.packageName, 0)
                info.firstInstallTime > 0 && info.lastUpdateTime - info.firstInstallTime in
                    0L..InstallEventPolicy.FRESH_INSTALL_TOLERANCE_MS
            }.getOrDefault(false)
            chooseWorldArm(fresh, Random.nextBoolean()).also { prefs.edit().putString("arm", it).apply() }
        }
    }
    val consent by AnalyticsManager.isTelemetryEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(arm, consent) {
        if (consent && arm in setOf("world", "control") && !prefs.getBoolean("assigned", false)) {
            worldEvent("experiment_assigned", "name" to "home_world", "arm" to arm)
            prefs.edit().putBoolean("assigned", true).apply()
        }
    }
    return arm == "world"
}
