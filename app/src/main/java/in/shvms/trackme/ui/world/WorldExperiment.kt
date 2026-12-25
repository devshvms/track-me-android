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

// Persist the draw on first launch, even offline or before rollout. No exposure or
// analytics event is produced until Home is enabled. User selection has a separate key.
internal fun loadHomeDefault(context: Context): String {
    val prefs = context.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE)
    return storedHomeArm(prefs, {
        runCatching {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            isFreshHomeInstall(info.firstInstallTime, info.lastUpdateTime)
        }.getOrDefault(false)
    }, Random::nextBoolean)
}

internal fun isFreshHomeInstall(first: Long, updated: Long): Boolean =
    first > 0 && updated - first in 0L..InstallEventPolicy.FRESH_INSTALL_TOLERANCE_MS

internal fun storedHomeArm(
    prefs: android.content.SharedPreferences,
    fresh: () -> Boolean,
    draw: () -> Boolean,
): String {
    prefs.getString("arm", null)?.let { return it }
    val newInstall = fresh()
    return chooseWorldArm(newInstall, newInstall && draw()).also {
        prefs.edit().putString("arm", it).apply()
    }
}

@Composable
internal fun rememberHomeChoice(app: TrackMeApp): HomeChoice {
    val flags by app.featureFlagsManager.flags.collectAsStateWithLifecycle()
    val prefs = remember { app.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE) }
    if (BuildConfig.DEBUG) {
        when (prefs.getString("rx_home_world_force", null)) {
            "world" -> return HomeChoice(true)
            "control" -> return HomeChoice(false)
        }
    }
    if (flags[FeatureFlag.RX_HOME_WORLD] != true) return HomeChoice(false)
    val arm = app.homeDefaultArm
    val default = arm == "world"
    var selected by remember { mutableStateOf(prefs.getBoolean("gamified", default)) }
    var hint by remember { mutableStateOf(arm == "existing" && !prefs.getBoolean("hintShown", false)) }
    val consent by AnalyticsManager.isTelemetryEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(arm, consent) {
        if (consent && !prefs.getBoolean("assigned_view", false)) {
            worldEvent("experiment_assigned", "name" to "home_view",
                "default" to viewName(default), "cohort" to if (arm == "existing") "existing" else "new")
            prefs.edit().putBoolean("assigned_view", true).apply()
        }
    }
    return HomeChoice(selected, hint, {
        hint = false
        prefs.edit().putBoolean("hintShown", true).apply()
    }) { next ->
        if (selected != next) {
            worldEvent("home_view_switched", "from" to viewName(selected), "to" to viewName(next))
            selected = next
            hint = false
            prefs.edit().putBoolean("gamified", next).putBoolean("hintShown", true).apply()
        }
    }
}

internal fun viewName(gamified: Boolean) = if (gamified) "gamified" else "classic"

internal data class HomeChoice(
    val gamified: Boolean,
    val hint: Boolean = false,
    val dismiss: () -> Unit = {},
    val select: ((Boolean) -> Unit)? = null,
)

// One instance per application process, including activity recreation and tab changes.
internal class HomeExposure {
    private var launched = false
    private var pendingSelection: Boolean? = null

    fun selected(world: Boolean) { pendingSelection = world }

    fun shown(world: Boolean): String? {
        val source = when {
            pendingSelection == world -> "toggle"
            !launched -> "launch"
            else -> null
        }
        launched = true
        pendingSelection = null
        return source
    }
}
