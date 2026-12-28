package `in`.shvms.trackme.data.local

import android.content.Context
import android.content.SharedPreferences
import `in`.shvms.trackme.domain.recap.RecapPeriod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dedicated preferences for Recap v1 (SCOPE_1.9.8 §13).
 *
 * Stored in `"trackme_recap_prefs"` (never `"trackme_prefs"`) so nothing here touches
 * `OnboardingGate.resolve()`'s emptiness check.
 */
class RecapPreferencesStore internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    // Process-local only. Home never reads tracks or starts geocoding.
    internal val preparedStats = MutableStateFlow<`in`.shvms.trackme.domain.home.HomeRecapStats?>(null)

    private val _remindersEnabled = MutableStateFlow(prefs.getBoolean(KEY_REMINDERS_ENABLED, true))
    val remindersEnabled: StateFlow<Boolean> = _remindersEnabled.asStateFlow()

    fun setRemindersEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMINDERS_ENABLED, enabled).apply()
        _remindersEnabled.value = enabled
    }

    fun lastNotifiedKey(period: RecapPeriod): String? =
        prefs.getString(KEY_LAST_NOTIFIED_PREFIX + period.key, null)

    fun recordNotified(period: RecapPeriod, periodKey: String) {
        prefs.edit().putString(KEY_LAST_NOTIFIED_PREFIX + period.key, periodKey).apply()
    }

    fun lastReadyKey(period: RecapPeriod): String? =
        prefs.getString(KEY_LAST_READY_PREFIX + period.key, null)

    fun recordReady(period: RecapPeriod, periodKey: String) {
        prefs.edit().putString(KEY_LAST_READY_PREFIX + period.key, periodKey).apply()
    }

    // Product 28 Dec: Home's recap card shows only while that recap is new. Opening it or its X
    // closes it for that recap (`ClassicRecapAvailability.homeCardKey`); the next recap shows again.
    private val _homeCardClosedKey = MutableStateFlow(prefs.getString(KEY_HOME_CARD_CLOSED, null))
    val homeCardClosedKey: StateFlow<String?> = _homeCardClosedKey.asStateFlow()

    fun closeHomeCard(recapKey: String) {
        prefs.edit().putString(KEY_HOME_CARD_CLOSED, recapKey).apply()
        _homeCardClosedKey.value = recapKey
    }

    companion object {
        internal const val PREFS_NAME = "trackme_recap_prefs"
        private const val KEY_REMINDERS_ENABLED = "recap_reminders_enabled"
        private const val KEY_LAST_NOTIFIED_PREFIX = "last_notified_"
        private const val KEY_LAST_READY_PREFIX = "last_ready_"
        private const val KEY_HOME_CARD_CLOSED = "home_card_closed"
    }
}
