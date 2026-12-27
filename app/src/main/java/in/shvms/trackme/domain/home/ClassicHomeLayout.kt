package `in`.shvms.trackme.domain.home

import android.content.Context
import android.content.SharedPreferences
import `in`.shvms.trackme.BuildConfig
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

enum class AppTab(val route: String) {
    HOME("home"),
    HISTORY("history"),
    COMMUNITY("community"),
    SETTINGS("settings"),
}

/**
 * TASK-470 (SCOPE_1.9.8 §6, §14): Classic Home's navigation layout — `Home · History · You`.
 *
 * - While `rx_home_world` is off (and nothing is forced in debug QA), Settings keeps its label and icon.
 * - When enabled (or debug-forced), the Settings tab reads `"You"` with a person icon.
 * - Community disappears behind `rx_live_ride` (§14), independent of the layout toggle.
 */
object ClassicHomeLayout {
    internal const val WORLD_PREFS = "trackme_world"
    internal const val FORCE_HOME_VIEW_KEY = "rx_home_world_force"
    internal const val WEEKLY_GOAL_KEY = "goal"
    internal const val DEFAULT_WEEKLY_GOAL = 3

    fun isOn(
        homeWorldFlagOn: Boolean,
        forcedHomeView: String?,
        isDebugBuild: Boolean = BuildConfig.DEBUG,
    ): Boolean = homeWorldFlagOn || (isDebugBuild && (forcedHomeView == "world" || forcedHomeView == "control"))

    fun readForcedHomeView(context: Context): String? {
        if (!BuildConfig.DEBUG) return null
        return context.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE)
            .getString(FORCE_HOME_VIEW_KEY, null)
    }

    fun readWeeklyGoal(context: Context): Int =
        context.applicationContext.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE)
            .getInt(WEEKLY_GOAL_KEY, DEFAULT_WEEKLY_GOAL)
            .coerceIn(1, 7)

    fun saveWeeklyGoal(context: Context, goal: Int) {
        context.applicationContext.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(WEEKLY_GOAL_KEY, goal.coerceIn(1, 7))
            .apply()
    }

    fun observeWeeklyGoal(context: Context): Flow<Int> = callbackFlow {
        val prefs = context.applicationContext.getSharedPreferences(WORLD_PREFS, Context.MODE_PRIVATE)
        trySend(readWeeklyGoal(context))
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == WEEKLY_GOAL_KEY || key == null) {
                trySend(readWeeklyGoal(context))
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun tabs(liveRideOn: Boolean): List<AppTab> = if (liveRideOn) {
        listOf(AppTab.HOME, AppTab.HISTORY, AppTab.SETTINGS)
    } else {
        listOf(AppTab.HOME, AppTab.HISTORY, AppTab.COMMUNITY, AppTab.SETTINGS)
    }

    fun reachable(tab: AppTab, liveRideOn: Boolean): AppTab =
        if (tab in tabs(liveRideOn)) tab else AppTab.HOME
}
