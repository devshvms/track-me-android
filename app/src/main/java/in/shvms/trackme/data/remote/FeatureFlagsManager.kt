package `in`.shvms.trackme.data.remote

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * TASK-418 / SCOPE_1.9.6 §3 & §10.2 — strict allowlist of Firestore `config/feature_flags`
 * boolean switches.
 *
 * Every flag defaults fail-closed to `false` until its gate passes; each On slice flips its own
 * [bakedInDefault] only at release readiness while remote `false` always overrides it.
 */
enum class FeatureFlag(val key: String, val bakedInDefault: Boolean) {
    // §3 Switch-gated slices
    RX_JOIN_RIDES("rx_join_rides", false),
    RX_LIVE_IDLE_CADENCE("rx_live_idle_cadence", false),
    RX_PATH_MATCHING("rx_path_matching", false),
    RX_FASTEST_SPLITS("rx_fastest_splits", false),
    RX_WALK_DEPARTURE("rx_walk_departure", false),
    RX_PHOTO_STICKERS("rx_photo_stickers", false),

    // §10.2 On-slice kill switches (slip rule)
    RX_RIDE_INSPECTION("rx_ride_inspection", false),
    RX_SHARE_STUDIO("rx_share_studio", false),
    RX_ACHIEVEMENTS("rx_achievements", false),
    RX_PROGRESS_TRAIL("rx_progress_trail", false),
    RX_HOME_WORLD("rx_home_world", false),
    RX_ROUTE_MARKERS("rx_route_markers", false),
    RX_HIDDEN_MAP_WORK("rx_hidden_map_work", false),
    RX_LIVE_CONTROLS_V2("rx_live_controls_v2", false),
    // SCOPE_1.9.8 §13 — Recap videos v1 (fail-closed)
    RX_RECAP("rx_recap", false),
    RX_LIVE_RIDE("rx_live_ride", false),
}

/**
 * Reads `config/feature_flags` independently of telemetry delivery and user telemetry consent.
 *
 * **Storage invariant:** persists cached overrides in the dedicated [PREFS_NAME] file — NEVER in
 * `"trackme_prefs"`, so nothing here can affect `OnboardingGate.resolve()`'s emptiness check.
 */
class FeatureFlagsManager internal constructor(
    private val prefs: SharedPreferences,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {
    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    private val _flags = MutableStateFlow(loadCachedFlags(prefs))
    val flags: StateFlow<Map<FeatureFlag, Boolean>> = _flags.asStateFlow()

    @Volatile
    private var listenerRegistration: ListenerRegistration? = null

    fun isEnabled(flag: FeatureFlag): Boolean = _flags.value[flag] ?: flag.bakedInDefault

    fun lastRemoteSyncEpochMillis(): Long? =
        if (prefs.contains(KEY_LAST_SYNC_MILLIS)) prefs.getLong(KEY_LAST_SYNC_MILLIS, 0L).takeIf { it > 0L } else null

    /**
     * Attaches a non-blocking snapshot listener to `config/feature_flags`.
     * Call strictly **after** `OnboardingGate.resolve()`.
     */
    fun startRemoteSync(firestoreProvider: () -> FirebaseFirestore = { FirebaseFirestore.getInstance() }) {
        if (listenerRegistration != null) return
        val firestore = runCatching(firestoreProvider).getOrElse { error ->
            Log.w(TAG, "Feature flags Firestore unavailable: ${error.message}")
            return
        }
        listenerRegistration = firestore
            .collection(COLLECTION_CONFIG)
            .document(DOCUMENT_FEATURE_FLAGS)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "Feature flags listen failed; retaining cached values", error)
                    return@addSnapshotListener
                }
                if (snapshot == null) {
                    Log.w(TAG, "Feature flags snapshot was null; retaining cached values")
                    return@addSnapshotListener
                }
                handleSnapshot(
                    exists = snapshot.exists(),
                    isFromCache = snapshot.metadata.isFromCache,
                    data = snapshot.data,
                )
            }
    }

    internal fun handleSnapshot(exists: Boolean, isFromCache: Boolean, data: Map<String, Any?>?) {
        if (exists) {
            applyRemoteDocument(data, recordSyncTimestamp = !isFromCache)
        } else if (!isFromCache) {
            clearRemoteOverrides()
        } else {
            Log.d(TAG, "Ignoring cache-only missing feature_flags snapshot; retaining persisted overrides")
        }
    }

    fun stopRemoteSync() {
        listenerRegistration?.remove()
        listenerRegistration = null
    }

    internal fun applyRemoteDocument(raw: Map<String, Any?>?, recordSyncTimestamp: Boolean = true) {
        val resolved = parseFeatureFlagPayload(raw)
        val editor = prefs.edit()
        FeatureFlag.entries.forEach { flag ->
            val rawValue = raw?.get(flag.key)
            if (rawValue is Boolean) {
                editor.putBoolean(flag.key, rawValue)
            } else {
                editor.remove(flag.key)
            }
        }
        if (recordSyncTimestamp) {
            editor.putLong(KEY_LAST_SYNC_MILLIS, clockMillis())
        }
        editor.apply()
        _flags.value = resolved
    }

    internal fun clearRemoteOverrides() {
        val editor = prefs.edit()
        FeatureFlag.entries.forEach { flag -> editor.remove(flag.key) }
        editor.putLong(KEY_LAST_SYNC_MILLIS, clockMillis())
        editor.apply()
        _flags.value = defaultFlagMap()
    }

    companion object {
        internal const val PREFS_NAME = "trackme_feature_flags"
        internal const val COLLECTION_CONFIG = "config"
        internal const val DOCUMENT_FEATURE_FLAGS = "feature_flags"
        private const val KEY_LAST_SYNC_MILLIS = "_last_remote_sync_millis"
        private const val TAG = "FeatureFlagsManager"

        fun defaultFlagMap(): Map<FeatureFlag, Boolean> =
            FeatureFlag.entries.associateWith { it.bakedInDefault }

        /**
         * Strict boolean parser: accepts exact `Boolean` values only. Missing, null, unknown, or
         * non-boolean entries (e.g. `"true"`, `1`, maps) fall back to [FeatureFlag.bakedInDefault].
         */
        fun parseFeatureFlagPayload(raw: Map<String, Any?>?): Map<FeatureFlag, Boolean> =
            FeatureFlag.entries.associateWith { flag ->
                (raw?.get(flag.key) as? Boolean) ?: flag.bakedInDefault
            }

        private fun loadCachedFlags(prefs: SharedPreferences): Map<FeatureFlag, Boolean> =
            FeatureFlag.entries.associateWith { flag ->
                if (prefs.contains(flag.key)) {
                    prefs.getBoolean(flag.key, flag.bakedInDefault)
                } else {
                    flag.bakedInDefault
                }
            }
    }
}
