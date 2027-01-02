package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.domain.group.GroupPresencePolicy
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.ui.localization.AppStrings
import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

enum class LiveShareStatus {
    IDLE,
    STARTING,
    ACTIVE,
    EXPIRED,
    ERROR
}

enum class LiveShareStopKind(val wireValue: String) {
    RIDER_CONFIRMED("rider_confirmed"),
    AUTO_DWELL_ENDED("auto_dwell_ended"),
    EXPIRED("expired"),
}

data class LiveShareState(
    val status: LiveShareStatus = LiveShareStatus.IDLE,
    val sessionId: String? = null,
    val shareLink: String? = null,
    val expiresAt: Instant? = null,
    val startedAt: Instant? = null,
    val stopOnRideEnd: Boolean = false,
    val notifyWatchersOnEnd: Boolean = true,
    val activeViewers: Int = 0,
    val isLiveSharePrimary: Boolean = false,
    val notifiedWatchersCount: Int = 0,
    val sharedWatcherNames: List<String> = emptyList(),
    val zeroViewersSinceEpochMs: Long? = null,
    val isZeroViewerHibernating: Boolean = false,
    val pairedGroupId: String? = null,
    val pairedJoinCode: String? = null,
    val liveRideRiders: Int? = null,
    val liveRideSyncRiders: Boolean? = null,
    val pairedRelayGone: Boolean = false,
    val allowsJoining: Boolean = true,
    val lastSuccessfulLocationElapsed: Long? = null,
    val locationDegradedSinceElapsed: Long? = null,
    val lastLocationFailureKind: GroupPresencePolicy.FailureKind? = null,
)

class LiveShareHttpException(
    val statusCode: Int,
    val retryAfterSeconds: Int? = null,
    val serverMessage: String? = null,
    val errorCode: String? = null,
) : Exception(
    serverMessage?.takeIf { it.isNotBlank() }
        ?: errorCode?.takeIf { it.isNotBlank() }?.let { "Live share request failed ($it, HTTP $statusCode)" }
        ?: "Live share request failed with HTTP $statusCode"
)

data class PairedStartRequest(
    val activity: LiveRideActivity,
    val tokenHash: String,
    val joinCode: String,
    val wrappedToken: String,
    val meta: String,
    val roster: String,
)

internal data class PairedLocationHint(
    val riders: Int?,
    val syncRiders: Boolean?,
)

internal data class PendingLiveShareStop(
    val sessionId: String,
    val reason: String?,
    val stopKind: LiveShareStopKind,
    val notifyWatchersOnEnd: Boolean,
    val distanceKm: Double?,
    val durationSecs: Long,
    val notifiedWatchersCount: Int,
    val expiresAtMillis: Long,
)

internal interface PendingLiveShareStopStore {
    fun loadAll(nowMillis: Long = System.currentTimeMillis()): List<PendingLiveShareStop>
    fun upsert(stop: PendingLiveShareStop)
    fun remove(sessionId: String)
    fun contains(sessionId: String): Boolean = loadAll().any { it.sessionId == sessionId }
}

internal class InMemoryPendingLiveShareStopStore : PendingLiveShareStopStore {
    private val entries = LinkedHashMap<String, PendingLiveShareStop>()

    @Synchronized
    override fun loadAll(nowMillis: Long): List<PendingLiveShareStop> {
        val expiredKeys = entries.values
            .filter { nowMillis > it.expiresAtMillis + MAX_PENDING_STOP_RETENTION_MS }
            .map { it.sessionId }
        expiredKeys.forEach { entries.remove(it) }
        return entries.values.toList()
    }

    @Synchronized
    override fun upsert(stop: PendingLiveShareStop) {
        entries[stop.sessionId] = stop
    }

    @Synchronized
    override fun remove(sessionId: String) {
        entries.remove(sessionId)
    }

    @Synchronized
    override fun contains(sessionId: String): Boolean = entries.containsKey(sessionId)

    private companion object {
        const val MAX_PENDING_STOP_RETENTION_MS = 86_400_000L
    }
}

internal class SharedPreferencesPendingLiveShareStopStore(
    context: Context,
) : PendingLiveShareStopStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun loadAll(nowMillis: Long): List<PendingLiveShareStop> {
        val raw = prefs.getString(KEY_PENDING_STOPS, null) ?: return emptyList()
        val parsed = runCatching { JSONArray(raw) }.getOrNull() ?: run {
            prefs.edit().remove(KEY_PENDING_STOPS).commit()
            return emptyList()
        }
        val kept = mutableListOf<PendingLiveShareStop>()
        var changed = false
        for (i in 0 until parsed.length()) {
            val obj = parsed.optJSONObject(i) ?: continue
            val item = fromJson(obj)
            if (item == null || nowMillis > item.expiresAtMillis + MAX_PENDING_STOP_RETENTION_MS) {
                changed = true
                continue
            }
            kept += item
        }
        if (changed) {
            writeAll(kept)
        }
        return kept
    }

    @Synchronized
    override fun upsert(stop: PendingLiveShareStop) {
        val list = loadAll().filterNot { it.sessionId == stop.sessionId }.toMutableList()
        list.add(stop)
        writeAll(list)
    }

    @Synchronized
    override fun remove(sessionId: String) {
        val list = loadAll()
        val filtered = list.filterNot { it.sessionId == sessionId }
        if (filtered.size != list.size) {
            writeAll(filtered)
        }
    }

    private fun writeAll(stops: List<PendingLiveShareStop>) {
        if (stops.isEmpty()) {
            prefs.edit().remove(KEY_PENDING_STOPS).commit()
            return
        }
        val array = JSONArray()
        stops.forEach { stop ->
            array.put(
                JSONObject().apply {
                    put("sessionId", stop.sessionId)
                    if (stop.reason != null) put("reason", stop.reason)
                    put("stopKind", stop.stopKind.wireValue)
                    put("notifyWatchersOnEnd", stop.notifyWatchersOnEnd)
                    if (stop.distanceKm != null) put("distanceKm", stop.distanceKm)
                    put("durationSecs", stop.durationSecs)
                    put("notifiedWatchersCount", stop.notifiedWatchersCount)
                    put("expiresAtMillis", stop.expiresAtMillis)
                },
            )
        }
        prefs.edit().putString(KEY_PENDING_STOPS, array.toString()).commit()
    }

    private fun fromJson(obj: JSONObject): PendingLiveShareStop? {
        val sid = obj.optString("sessionId").takeIf { it.isNotBlank() } ?: return null
        val rawKind = obj.optString("stopKind")
        val kind = LiveShareStopKind.entries.firstOrNull { it.wireValue == rawKind }
            ?: LiveShareStopKind.RIDER_CONFIRMED
        val distanceKm = if (obj.has("distanceKm") && !obj.isNull("distanceKm")) {
            obj.optDouble("distanceKm", Double.NaN).takeIf { it.isFinite() && it >= 0.0 }
        } else {
            null
        }
        return PendingLiveShareStop(
            sessionId = sid,
            reason = obj.optString("reason").takeIf { obj.has("reason") && !obj.isNull("reason") },
            stopKind = kind,
            notifyWatchersOnEnd = obj.optBoolean("notifyWatchersOnEnd", false),
            distanceKm = distanceKm,
            durationSecs = obj.optLong("durationSecs", 0L).coerceAtLeast(0L),
            notifiedWatchersCount = obj.optInt("notifiedWatchersCount", 0).coerceAtLeast(0),
            expiresAtMillis = obj.optLong("expiresAtMillis", 0L),
        )
    }

    internal companion object {
        internal const val PREFS_NAME = "trackme_live_share_pending_stops"
        const val KEY_PENDING_STOPS = "pending"
        const val MAX_PENDING_STOP_RETENTION_MS = 86_400_000L
    }
}

internal data class PersistedLiveShareSession(
    val sessionId: String,
    val shareLink: String,
    val expiresAtMillis: Long,
    val startedAtMillis: Long,
    val stopOnRideEnd: Boolean,
    val notifyWatchersOnEnd: Boolean,
    val isLiveSharePrimary: Boolean,
    val notifiedWatchersCount: Int,
    val sharedWatcherNames: List<String>,
    val pairedGroupId: String?,
    val pairedJoinCode: String?,
    val allowsJoining: Boolean = false,
)

internal interface ActiveLiveShareSessionStore {
    fun load(nowMillis: Long = System.currentTimeMillis()): PersistedLiveShareSession?
    fun save(session: PersistedLiveShareSession)
    fun clear()
}

internal class InMemoryActiveLiveShareSessionStore : ActiveLiveShareSessionStore {
    private var entry: PersistedLiveShareSession? = null

    @Synchronized
    override fun load(nowMillis: Long): PersistedLiveShareSession? {
        val current = entry ?: return null
        if (current.expiresAtMillis <= nowMillis) {
            entry = null
            return null
        }
        return current
    }

    @Synchronized
    override fun save(session: PersistedLiveShareSession) {
        entry = session
    }

    @Synchronized
    override fun clear() {
        entry = null
    }
}

internal class SharedPreferencesActiveLiveShareSessionStore(
    context: Context,
) : ActiveLiveShareSessionStore {
    private val prefs = context.getSharedPreferences(
        SharedPreferencesPendingLiveShareStopStore.PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    @Synchronized
    override fun load(nowMillis: Long): PersistedLiveShareSession? {
        val raw = prefs.getString(KEY_ACTIVE_SESSION, null) ?: return null
        val parsed = runCatching { fromJson(JSONObject(raw)) }.getOrNull() ?: run {
            clear()
            return null
        }
        if (parsed.expiresAtMillis <= nowMillis) {
            clear()
            return null
        }
        return parsed
    }

    @Synchronized
    override fun save(session: PersistedLiveShareSession) {
        val namesArray = JSONArray().apply {
            session.sharedWatcherNames.forEach { put(it) }
        }
        val json = JSONObject().apply {
            put("sessionId", session.sessionId)
            put("shareLink", session.shareLink)
            put("expiresAtMillis", session.expiresAtMillis)
            put("startedAtMillis", session.startedAtMillis)
            put("stopOnRideEnd", session.stopOnRideEnd)
            put("notifyWatchersOnEnd", session.notifyWatchersOnEnd)
            put("isLiveSharePrimary", session.isLiveSharePrimary)
            put("notifiedWatchersCount", session.notifiedWatchersCount)
            put("sharedWatcherNames", namesArray)
            if (session.pairedGroupId != null) put("pairedGroupId", session.pairedGroupId)
            if (session.pairedJoinCode != null) put("pairedJoinCode", session.pairedJoinCode)
            put("allowsJoining", session.allowsJoining)
        }
        // commit(), not apply(): written on the live-share start/update path so it survives a sudden kill.
        prefs.edit().putString(KEY_ACTIVE_SESSION, json.toString()).commit()
    }

    @Synchronized
    override fun clear() {
        prefs.edit().remove(KEY_ACTIVE_SESSION).commit()
    }

    private fun fromJson(obj: JSONObject): PersistedLiveShareSession? {
        val sessionId = obj.optString("sessionId").takeIf { it.isNotBlank() } ?: return null
        val shareLink = obj.optString("shareLink").takeIf { it.isNotBlank() } ?: return null
        val expiresAtMillis = obj.optLong("expiresAtMillis", 0L)
        if (expiresAtMillis <= 0L) return null
        val startedAtMillis = obj.optLong("startedAtMillis", 0L).coerceAtLeast(0L)
        val namesArray = obj.optJSONArray("sharedWatcherNames")
        val names = buildList {
            if (namesArray != null) {
                for (i in 0 until namesArray.length()) {
                    val value = namesArray.optString(i)
                    if (value.isNotBlank()) add(value)
                }
            }
        }
        return PersistedLiveShareSession(
            sessionId = sessionId,
            shareLink = shareLink,
            expiresAtMillis = expiresAtMillis,
            startedAtMillis = startedAtMillis,
            stopOnRideEnd = obj.optBoolean("stopOnRideEnd", false),
            notifyWatchersOnEnd = obj.optBoolean("notifyWatchersOnEnd", true),
            isLiveSharePrimary = obj.optBoolean("isLiveSharePrimary", false),
            notifiedWatchersCount = obj.optInt("notifiedWatchersCount", 0).coerceAtLeast(0),
            sharedWatcherNames = names,
            pairedGroupId = obj.optString("pairedGroupId").takeIf {
                obj.has("pairedGroupId") && !obj.isNull("pairedGroupId") && it.isNotBlank()
            },
            pairedJoinCode = obj.optString("pairedJoinCode").takeIf {
                obj.has("pairedJoinCode") && !obj.isNull("pairedJoinCode") && it.isNotBlank()
            },
            // Fail closed to watch-only when restoring a legacy record written before this field existed.
            allowsJoining = obj.optBoolean("allowsJoining", false),
        )
    }

    private companion object {
        const val KEY_ACTIVE_SESSION = "active_session"
    }
}

/** The ride ended while its share was still starting, so the share was ended instead of shown. */
class RideEndedBeforeShareException : Exception("The ride ended before sharing started.")

private data class LatestLocationAttempt(
    val generation: Long,
    val seq: Long,
    val bodyJson: String,
)

private data class PostResponse(
    val statusCode: Int,
    val body: String,
    val retryAfterSeconds: Int? = null,
)

internal data class ParsedLiveShareStartResponse(
    val sessionId: String,
    val shareLink: String,
    val expiresAt: Instant,
    val notifiedWatchersCount: Int,
    val groupId: String? = null,
    val joinCode: String? = null,
    val resumed: Boolean = false,
)

class LiveShareManager internal constructor(
    private val baseUrl: String,
    private val tokenProvider: suspend (Boolean) -> String,
    private val pendingStopStore: PendingLiveShareStopStore = InMemoryPendingLiveShareStopStore(),
    private val activeSessionStore: ActiveLiveShareSessionStore = InMemoryActiveLiveShareSessionStore(),
    private val retryScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    constructor(context: Context) : this(
        baseUrl = AppConfig.LIVE_SHARE_BASE_URL,
        tokenProvider = { forceRefresh ->
            FirebaseAuth.getInstance().currentUser
                ?.getIdToken(forceRefresh)
                ?.await()
                ?.token
                ?: throw Exception("You must be signed in to start live sharing.")
        },
        pendingStopStore = SharedPreferencesPendingLiveShareStopStore(context),
        activeSessionStore = SharedPreferencesActiveLiveShareSessionStore(context),
    )

    constructor() : this(
        baseUrl = AppConfig.LIVE_SHARE_BASE_URL,
        tokenProvider = { forceRefresh ->
            FirebaseAuth.getInstance().currentUser
                ?.getIdToken(forceRefresh)
                ?.await()
                ?.token
                ?: throw Exception("You must be signed in to start live sharing.")
        },
        pendingStopStore = InMemoryPendingLiveShareStopStore(),
        activeSessionStore = InMemoryActiveLiveShareSessionStore(),
    )

    private val _state = MutableStateFlow(LiveShareState())

    /** TASK-426: monotonic clock for presence aging; replaced in tests. */
    internal var elapsedClock: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    /**
     * TASK-426: viewer presence learned from upload replies, kept with the session it belongs to so
     * a new session, a stop or a restart starts with nothing known. Not in [LiveShareState]: it
     * changes on every reply, and nothing on screen shows it.
     */
    @Volatile private var presence: Pair<String, PresenceTrack>? = null

    internal fun presenceTrack(sessionId: String?): PresenceTrack =
        presence?.takeIf { sessionId != null && it.first == sessionId }?.second ?: PresenceTrack()
    val state: StateFlow<LiveShareState> = _state.asStateFlow()
    /**
     * Guards the on-device half of every end, and the moment a new share becomes active. A plain lock,
     * because a ride end cannot wait for a coroutine: see [closeForRideEnd].
     */
    private val stopLock = Any()
    private val rideEnds = AtomicLong(0L)
    private val pendingRetryMutex = Mutex()
    private val activeSessionGeneration = AtomicLong(0L)
    private val locationSequence = AtomicLong(0L)
    private val locationSyncLock = Any()
    @Volatile private var latestAttempt: LatestLocationAttempt? = null
    @Volatile private var latestSucceededLocation: Pair<Long, Long>? = null
    private val inFlightStops = ConcurrentHashMap<String, CompletableDeferred<Result<Unit>>>()
    @Volatile private var lastStoppedSessionId: String? = null
    private val stopAckListeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val retryLoopLock = Any()
    private var retryLoopJob: Job? = null
    // True after restore() brings back a ride-tied share (stopOnRideEnd = true), until
    // TrackingService confirms the persisted ride resumed. Blocks pushLocation so a new ride can
    // never leak coordinates onto an old link's watchers if the previous ride didn't resume.
    @Volatile private var restoredPendingRideAttachment: Boolean = false

    internal var stopConflictBackoff: suspend (Int) -> Unit = { attempt -> delay(100L * (1 shl attempt)) }
    internal var locationConflictBackoff: suspend (Int) -> Unit = { attempt -> delay(100L * (1 shl attempt)) }
    internal var pendingStopRetryBackoffMillis: (Int) -> Long = { attempt ->
        when (attempt) {
            0 -> 2_000L
            1 -> 4_000L
            2 -> 8_000L
            3 -> 15_000L
            else -> 30_000L
        }
    }
    internal var onSessionStartedTelemetry: (String, Int) -> Unit = { sid, count ->
        AnalyticsManager.trackLiveShareStarted(sid, count)
    }
    internal var onTripAssuranceEnabledTelemetry: (Int) -> Unit = { count ->
        AnalyticsManager.trackTripAssuranceEnabled(count)
    }
    internal var onSessionEndedTelemetry: (String, Long) -> Unit = { sid, durationSecs ->
        AnalyticsManager.trackLiveShareEnded(sid, durationSecs)
    }
    internal var onTripAssuranceEndSentTelemetry: (String, Int) -> Unit = { kind, count ->
        AnalyticsManager.trackTripAssuranceEndSent(stopKind = kind, watcherCount = count)
    }

    internal fun addStopAckListener(listener: (String) -> Unit) {
        stopAckListeners.add(listener)
    }

    internal fun hasPendingStop(sessionId: String?): Boolean =
        !sessionId.isNullOrBlank() && pendingStopStore.contains(sessionId)

    internal fun pendingStopSessionIds(): List<String> =
        pendingStopStore.loadAll().map { it.sessionId }

    /**
     * Restores an active live share session after process death and resumes background delivery
     * for any pending offline stops.
     *
     * For ride-tied shares (`stopOnRideEnd = true`), passing `hasPersistedActiveRide = false`
     * queues a durable pending stop immediately instead of resurrecting the share. When
     * `hasPersistedActiveRide = true`, the share is restored in a gated state that refuses
     * `pushLocation()` until [confirmRideResumed] is called (or [abandonRestoredRideTiedShare]
     * ends it if the ride fails to resume). Standalone shares (`stopOnRideEnd = false`) restore
     * immediately.
     *
     * Returns `true` iff an active session was restored.
     */
    fun restore(
        nowMillis: Long = System.currentTimeMillis(),
        hasPersistedActiveRide: Boolean = true,
    ): Boolean {
        var restored = false
        val persisted = activeSessionStore.load(nowMillis)
        if (persisted != null) {
            when {
                pendingStopStore.contains(persisted.sessionId) -> {
                    activeSessionStore.clear()
                    restoredPendingRideAttachment = false
                }
                persisted.stopOnRideEnd && !hasPersistedActiveRide -> {
                    enqueuePendingStopThenClearActive(
                        pending = buildPendingStopFromPersisted(
                            persisted = persisted,
                            reason = "Ride did not resume after relaunch.",
                            nowMillis = nowMillis,
                        ),
                    )
                    restoredPendingRideAttachment = false
                }
                _state.value.status == LiveShareStatus.IDLE -> {
                    activeSessionGeneration.incrementAndGet()
                    val isPaired = persisted.pairedGroupId != null
                    restoredPendingRideAttachment = persisted.stopOnRideEnd
                    _state.value = LiveShareState(
                        status = LiveShareStatus.ACTIVE,
                        sessionId = persisted.sessionId,
                        shareLink = persisted.shareLink,
                        expiresAt = Instant.ofEpochMilli(persisted.expiresAtMillis),
                        startedAt = Instant.ofEpochMilli(persisted.startedAtMillis),
                        stopOnRideEnd = persisted.stopOnRideEnd,
                        notifyWatchersOnEnd = persisted.notifyWatchersOnEnd,
                        activeViewers = 0,
                        isLiveSharePrimary = persisted.isLiveSharePrimary,
                        notifiedWatchersCount = persisted.notifiedWatchersCount,
                        sharedWatcherNames = persisted.sharedWatcherNames,
                        zeroViewersSinceEpochMs = nowMillis,
                        isZeroViewerHibernating = false,
                        pairedGroupId = persisted.pairedGroupId,
                        pairedJoinCode = persisted.pairedJoinCode,
                        liveRideRiders = if (isPaired) 1 else null,
                        liveRideSyncRiders = if (isPaired) false else null,
                        pairedRelayGone = false,
                        allowsJoining = persisted.allowsJoining,
                    )
                    restored = true
                }
            }
        }
        if (pendingStopStore.loadAll(nowMillis).isNotEmpty()) {
            schedulePendingStopRetry()
        }
        return restored
    }

    /**
     * Releases the post-restore upload gate once `TrackingService.restorePersistedRide()` confirms
     * the original unfinished ride is running again.
     */
    fun confirmRideResumed() {
        restoredPendingRideAttachment = false
    }

    internal fun isAwaitingRideResumeConfirmation(): Boolean = restoredPendingRideAttachment

    /**
     * Ends a restored ride-tied share (`stopOnRideEnd = true`) through the durable pending-stop
     * path if its ride failed to resume before a new ride can push locations to the old link.
     * No-op for brand-new shares or standalone shares (`stopOnRideEnd = false`).
     */
    fun abandonRestoredRideTiedShare(
        reason: String = "Ride did not resume.",
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!restoredPendingRideAttachment) return false
        val current = _state.value
        val activeSessionId = current.sessionId
        val shouldStop = current.status == LiveShareStatus.ACTIVE &&
            activeSessionId != null &&
            current.stopOnRideEnd
        restoredPendingRideAttachment = false
        if (!shouldStop || activeSessionId == null) {
            return false
        }
        val durationSecs = current.startedAt?.let {
            java.time.Duration.between(it, Instant.ofEpochMilli(nowMillis)).seconds.coerceAtLeast(0L)
        } ?: 0L
        val pending = PendingLiveShareStop(
            sessionId = activeSessionId,
            reason = reason,
            stopKind = LiveShareStopKind.RIDER_CONFIRMED,
            notifyWatchersOnEnd = false,
            distanceKm = null,
            durationSecs = durationSecs,
            notifiedWatchersCount = current.notifiedWatchersCount,
            expiresAtMillis = current.expiresAt?.toEpochMilli() ?: (nowMillis + 86_400_000L),
        )
        enqueuePendingStopThenClearActive(pending)
        schedulePendingStopRetry()
        return true
    }

    private fun buildPendingStopFromPersisted(
        persisted: PersistedLiveShareSession,
        reason: String,
        nowMillis: Long,
    ): PendingLiveShareStop {
        val durationSecs = ((nowMillis - persisted.startedAtMillis) / 1000L).coerceAtLeast(0L)
        return PendingLiveShareStop(
            sessionId = persisted.sessionId,
            reason = reason,
            stopKind = LiveShareStopKind.RIDER_CONFIRMED,
            notifyWatchersOnEnd = false,
            distanceKm = null,
            durationSecs = durationSecs,
            notifiedWatchersCount = persisted.notifiedWatchersCount,
            expiresAtMillis = persisted.expiresAtMillis,
        )
    }

    /**
     * Crash-safe stop transition ordering:
     * 1. Durably upsert the pending stop FIRST.
     * 2. Only THEN clear `active_session`.
     * A process kill between (1) and (2) leaves both records on disk, and `restore()` always
     * gives `pendingStopStore` precedence so the watch link is still stopped and no uploads resume.
     */
    private fun enqueuePendingStopThenClearActive(pending: PendingLiveShareStop) {
        activeSessionGeneration.incrementAndGet()
        clearPresenceIfSession(pending.sessionId)
        pendingStopStore.upsert(pending)
        activeSessionStore.clear()
        lastStoppedSessionId = pending.sessionId
        _state.value = LiveShareState(status = LiveShareStatus.IDLE)
    }

    private fun persistActiveSession(state: LiveShareState) {
        val sid = state.sessionId ?: return
        val link = state.shareLink ?: return
        val expiresAt = state.expiresAt ?: return
        val startedAt = state.startedAt ?: Instant.now()
        activeSessionStore.save(
            PersistedLiveShareSession(
                sessionId = sid,
                shareLink = link,
                expiresAtMillis = expiresAt.toEpochMilli(),
                startedAtMillis = startedAt.toEpochMilli(),
                stopOnRideEnd = state.stopOnRideEnd,
                notifyWatchersOnEnd = state.notifyWatchersOnEnd,
                isLiveSharePrimary = state.isLiveSharePrimary,
                notifiedWatchersCount = state.notifiedWatchersCount,
                sharedWatcherNames = state.sharedWatcherNames,
                pairedGroupId = state.pairedGroupId,
                pairedJoinCode = state.pairedJoinCode,
                allowsJoining = state.allowsJoining,
            ),
        )
    }

    private fun schedulePendingStopRetry() {
        synchronized(retryLoopLock) {
            if (retryLoopJob?.isActive == true) return
            retryLoopJob = retryScope.launch {
                var attempt = 0
                while (pendingStopStore.loadAll().isNotEmpty()) {
                    delay(pendingStopRetryBackoffMillis(attempt))
                    if (pendingStopStore.loadAll().isEmpty()) break
                    retryPendingStops()
                    if (pendingStopStore.loadAll().isEmpty()) break
                    attempt++
                }
            }
        }
    }

    private suspend fun firebaseIdToken(forceRefresh: Boolean = false): String {
        return tokenProvider(forceRefresh)
    }

    private fun HttpURLConnection.setBearerToken(token: String) {
        setRequestProperty("Authorization", "Bearer $token")
    }

    suspend fun startSession(
        durationMinutes: Int,
        username: String? = null,
        stopOnRideEnd: Boolean = false,
        watcherUids: List<String> = emptyList(),
        isLiveSharePrimary: Boolean = false,
        sharedWatcherNames: List<String> = emptyList(),
        notifyWatchersOnEnd: Boolean = true,
        liveRide: PairedStartRequest? = null,
        rideEndMark: Long = rideEndMark(),
    ): Result<LiveShareState> = withContext(Dispatchers.IO) {
        if (stopOnRideEnd && rideEnds.get() != rideEndMark) {
            return@withContext Result.failure(RideEndedBeforeShareException())
        }
        _state.value = _state.value.copy(
            status = LiveShareStatus.STARTING,
            isLiveSharePrimary = isLiveSharePrimary,
            pairedRelayGone = false,
        )
        try {
            val requestBody = buildStartRequestBody(
                durationMinutes = durationMinutes,
                username = username,
                watcherUids = watcherUids,
                notifyWatchersOnEnd = notifyWatchersOnEnd,
                liveRide = liveRide,
            )
            var token = firebaseIdToken(forceRefresh = false)
            var response = executePost(
                url = baseUrl + AppConfig.LIVE_SHARE_START_ENDPOINT,
                token = token,
                jsonBody = requestBody.toString(),
            )
            if (response.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                token = firebaseIdToken(forceRefresh = true)
                response = executePost(
                    url = baseUrl + AppConfig.LIVE_SHARE_START_ENDPOINT,
                    token = token,
                    jsonBody = requestBody.toString(),
                )
            }
            val statusCode = response.statusCode
            val body = response.body

            if (statusCode == HttpURLConnection.HTTP_OK) {
                val parsed = parseStartResponse(body)
                activeSessionGeneration.incrementAndGet()
                val nowInstant = Instant.now()
                val isPaired = parsed.groupId != null || liveRide != null
                val newState = LiveShareState(
                    status = LiveShareStatus.ACTIVE,
                    sessionId = parsed.sessionId,
                    shareLink = parsed.shareLink,
                    expiresAt = parsed.expiresAt,
                    startedAt = nowInstant,
                    stopOnRideEnd = stopOnRideEnd,
                    notifyWatchersOnEnd = notifyWatchersOnEnd,
                    activeViewers = 0,
                    isLiveSharePrimary = isLiveSharePrimary,
                    notifiedWatchersCount = parsed.notifiedWatchersCount,
                    sharedWatcherNames = sharedWatcherNames,
                    zeroViewersSinceEpochMs = nowInstant.toEpochMilli(),
                    isZeroViewerHibernating = false,
                    pairedGroupId = parsed.groupId,
                    pairedJoinCode = parsed.joinCode ?: liveRide?.joinCode,
                    liveRideRiders = if (isPaired) 1 else null,
                    liveRideSyncRiders = if (isPaired) false else null,
                    // Codex 27 Dec (TASK-468): this is saved before LiveRideManager writes the rider's
                    // "Let friends join", so a paired start is saved watch-only first. A kill in between
                    // then restores watch-only, never a joinable link; the rider's choice opens it.
                    allowsJoining = !isPaired,
                    pairedRelayGone = false,
                )
                val lateStop = synchronized(stopLock) {
                    restoredPendingRideAttachment = false
                    persistActiveSession(newState)
                    _state.value = newState
                    // The ride this share belongs to ended while the server was answering.
                    if (stopOnRideEnd && rideEnds.get() != rideEndMark) {
                        storeStopLocked(
                            reason = "Ride ended while sharing was starting.",
                            stopKind = LiveShareStopKind.RIDER_CONFIRMED,
                        )
                    } else {
                        null
                    }
                }
                if (lateStop != null) {
                    deliverStop(lateStop)
                    return@withContext Result.failure(RideEndedBeforeShareException())
                }

                onSessionStartedTelemetry(parsed.sessionId, 0)
                if (notifyWatchersOnEnd && parsed.notifiedWatchersCount > 0) {
                    onTripAssuranceEnabledTelemetry(parsed.notifiedWatchersCount)
                }

                Result.success(newState)
            } else {
                _state.value = LiveShareState(status = LiveShareStatus.IDLE)
                val parsedBody = runCatching { JSONObject(body) }.getOrNull()
                val errorCode = parsedBody?.optString("code")?.takeIf { it.isNotBlank() }
                val serverMessage = parsedBody?.optString("error")?.takeIf { it.isNotBlank() }
                val error = when (statusCode) {
                    HttpURLConnection.HTTP_UNAUTHORIZED -> LiveShareHttpException(statusCode, errorCode = errorCode)
                    HTTP_TOO_MANY_REQUESTS -> {
                        val retrySec = response.retryAfterSeconds
                            ?: parsedBody?.optInt("retryAfterSec", -1)?.takeIf { it > 0 }
                        LiveShareHttpException(
                            statusCode = statusCode,
                            retryAfterSeconds = retrySec,
                            serverMessage = serverMessage,
                            errorCode = errorCode,
                        )
                    }
                    HTTP_CONFLICT -> LiveShareHttpException(
                        statusCode = statusCode,
                        serverMessage = serverMessage,
                        errorCode = errorCode,
                    )
                    else -> Exception("Live sharing service is temporarily unavailable (Error $statusCode). Please try again later.")
                }
                Result.failure(error)
            }
        } catch (e: Exception) {
            _state.value = LiveShareState(status = LiveShareStatus.IDLE)
            Result.failure(Exception(formatGracefulError(e)))
        }
    }

    /** Pushes the current location snapshot to `/api/track/[sessionId]/location`. [speed] is in km/h. */
    suspend fun pushLocation(
        lat: Double,
        lon: Double,
        batteryLevel: Int?,
        speed: Float?,
        heading: Float?,
        powerSaveMode: Boolean = false,
        isPaused: Boolean = false,
        pauseReason: String? = null,
        sampledAtMs: Long? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val currentState = _state.value
        val activeSessionId = currentState.sessionId
        if (currentState.status != LiveShareStatus.ACTIVE || activeSessionId == null) {
            return@withContext Result.failure(Exception("No active session"))
        }
        if (restoredPendingRideAttachment) {
            return@withContext Result.failure(Exception("Waiting for ride resume confirmation"))
        }

        if (currentState.expiresAt != null && Instant.now().isAfter(currentState.expiresAt)) {
            val requestGeneration = activeSessionGeneration.get()
            stopSession(
                reason = "Max ride duration reached, stopping.",
                stopKind = LiveShareStopKind.EXPIRED,
                expectedSessionId = activeSessionId,
                expectedGeneration = requestGeneration,
            )
            return@withContext Result.failure(Exception("Session expired"))
        }

        val requestGeneration = activeSessionGeneration.get()
        val mySeq = locationSequence.incrementAndGet()
        val effectivePowerSave = isEffectivePowerSave(powerSaveMode, batteryLevel)

        try {
            val requestBody = buildPushLocationBody(
                lat = lat,
                lon = lon,
                batteryLevel = batteryLevel,
                speed = speed,
                heading = heading,
                effectivePowerSave = effectivePowerSave,
                isPaused = isPaused,
                pauseReason = pauseReason,
                sampledAtMs = sampledAtMs,
            ).toString()
            synchronized(locationSyncLock) {
                val prev = latestAttempt
                if (prev == null || prev.generation != requestGeneration || mySeq >= prev.seq) {
                    latestAttempt = LatestLocationAttempt(
                        generation = requestGeneration,
                        seq = mySeq,
                        bodyJson = requestBody,
                    )
                }
            }

            val endpoint = String.format(AppConfig.LIVE_SHARE_LOCATION_ENDPOINT_TEMPLATE, activeSessionId)
            val fullUrl = baseUrl + endpoint
            var token = firebaseIdToken(forceRefresh = false)
            var response = executePost(fullUrl, token, requestBody)
            if (response.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                token = firebaseIdToken(forceRefresh = true)
                response = executePost(fullUrl, token, requestBody)
            }

            var conflictAttempt = 0
            while (response.statusCode == HTTP_CONFLICT &&
                parseErrorCode(response.body) == "LIVE_SESSION_CHANGED" &&
                conflictAttempt < MAX_LOCATION_CONFLICT_RETRIES
            ) {
                if (!isGenerationStillActive(activeSessionId, requestGeneration)) {
                    return@withContext Result.failure(
                        LiveShareHttpException(HTTP_CONFLICT, errorCode = "LIVE_SESSION_CHANGED"),
                    )
                }
                val newerFixSucceeded = synchronized(locationSyncLock) {
                    latestSucceededLocation?.let { (gen, seq) ->
                        gen == requestGeneration && seq > mySeq
                    } == true
                }
                if (newerFixSucceeded) {
                    return@withContext Result.success(Unit)
                }
                locationConflictBackoff(conflictAttempt)
                conflictAttempt++
                if (!isGenerationStillActive(activeSessionId, requestGeneration)) {
                    return@withContext Result.failure(
                        LiveShareHttpException(HTTP_CONFLICT, errorCode = "LIVE_SESSION_CHANGED"),
                    )
                }
                val retryBody = synchronized(locationSyncLock) {
                    latestAttempt
                        ?.takeIf { it.generation == requestGeneration }
                        ?.bodyJson
                        ?: requestBody
                }
                response = executePost(fullUrl, token, retryBody)
                if (response.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    token = firebaseIdToken(forceRefresh = true)
                    response = executePost(fullUrl, token, retryBody)
                }
            }

            val statusCode = response.statusCode
            val body = response.body

            when (statusCode) {
                HttpURLConnection.HTTP_OK -> {
                    synchronized(locationSyncLock) {
                        val currentLatest = latestSucceededLocation
                        if (currentLatest == null || currentLatest.first != requestGeneration || mySeq > currentLatest.second) {
                            latestSucceededLocation = requestGeneration to mySeq
                        }
                    }
                    applySuccessfulLocationBody(activeSessionId, requestGeneration, currentState, body)
                    Result.success(Unit)
                }
                HttpURLConnection.HTTP_GONE -> {
                    val code = parseErrorCode(body) ?: "LIVE_GROUP_GONE"
                    if (isGenerationStillActive(activeSessionId, requestGeneration)) {
                        stopSession(
                            reason = "Paired group relay unavailable, stopping live sharing.",
                            stopKind = LiveShareStopKind.RIDER_CONFIRMED,
                            notifyWatchersOnEndOverride = false,
                            expectedSessionId = activeSessionId,
                            expectedGeneration = requestGeneration,
                            markPairedRelayGone = true,
                        )
                    }
                    Result.failure(LiveShareHttpException(statusCode, errorCode = code))
                }
                HTTP_CONFLICT -> {
                    val code = parseErrorCode(body)
                    if (code == "LIVE_SESSION_CHANGED" && isGenerationStillActive(activeSessionId, requestGeneration)) {
                        reconcileSessionAfterLocationConflict(
                            sessionId = activeSessionId,
                            requestGeneration = requestGeneration,
                            fallbackState = currentState,
                            fullUrl = fullUrl,
                            initialToken = token,
                        )
                    } else {
                        recordLocationFailure(
                            activeSessionId = activeSessionId,
                            requestGeneration = requestGeneration,
                            kind = GroupPresencePolicy.FailureKind.SERVICE_UNAVAILABLE,
                        )
                        Result.failure(LiveShareHttpException(statusCode, errorCode = code))
                    }
                }
                HttpURLConnection.HTTP_NOT_FOUND -> {
                    if (isGenerationStillActive(activeSessionId, requestGeneration)) {
                        activeSessionGeneration.incrementAndGet()
                        clearPresenceIfSession(activeSessionId)
                        activeSessionStore.clear()
                        _state.value = _state.value.copy(status = LiveShareStatus.EXPIRED)
                    }
                    Result.failure(Exception("Session not found or expired (404)"))
                }
                HttpURLConnection.HTTP_UNAUTHORIZED -> {
                    if (isGenerationStillActive(activeSessionId, requestGeneration)) {
                        _state.value = _state.value.copy(status = LiveShareStatus.ERROR)
                    }
                    Result.failure(LiveShareHttpException(statusCode))
                }
                else -> {
                    recordLocationFailure(
                        activeSessionId = activeSessionId,
                        requestGeneration = requestGeneration,
                        kind = if (statusCode == HttpURLConnection.HTTP_UNAUTHORIZED ||
                            statusCode == HttpURLConnection.HTTP_FORBIDDEN
                        ) {
                            GroupPresencePolicy.FailureKind.AUTH
                        } else {
                            GroupPresencePolicy.FailureKind.SERVICE_UNAVAILABLE
                        },
                    )
                    Result.failure(Exception("Failed to push location: $statusCode"))
                }
            }
        } catch (e: Exception) {
            recordLocationFailure(
                activeSessionId = activeSessionId,
                requestGeneration = requestGeneration,
                kind = if (e is java.io.IOException) {
                    GroupPresencePolicy.FailureKind.NO_INTERNET
                } else {
                    GroupPresencePolicy.FailureKind.SERVICE_UNAVAILABLE
                },
            )
            Result.failure(e)
        }
    }

    private fun recordLocationFailure(
        activeSessionId: String,
        requestGeneration: Long,
        kind: GroupPresencePolicy.FailureKind,
    ) {
        val latest = _state.value
        if (latest.status == LiveShareStatus.ACTIVE &&
            latest.sessionId == activeSessionId &&
            activeSessionGeneration.get() == requestGeneration
        ) {
            val nowElapsed = elapsedClock()
            _state.value = latest.copy(
                locationDegradedSinceElapsed = latest.locationDegradedSinceElapsed ?: nowElapsed,
                lastLocationFailureKind = kind,
            )
        }
    }

    private fun isGenerationStillActive(sessionId: String, requestGeneration: Long): Boolean {
        val current = _state.value
        return current.status == LiveShareStatus.ACTIVE &&
            current.sessionId == sessionId &&
            activeSessionGeneration.get() == requestGeneration
    }

    private fun clearPresenceIfSession(sessionId: String) {
        if (presence?.first == sessionId) {
            presence = null
        }
    }

    private fun applySuccessfulLocationBody(
        activeSessionId: String,
        requestGeneration: Long,
        fallbackState: LiveShareState,
        body: String,
    ) {
        val viewers = parseActiveViewers(body, fallback = fallbackState.activeViewers)
        val hostHint = parseLiveRideHostHint(body)
        val latest = _state.value
        if (latest.status == LiveShareStatus.ACTIVE &&
            latest.sessionId == activeSessionId &&
            activeSessionGeneration.get() == requestGeneration
        ) {
            val nowElapsed = elapsedClock()
            presence = activeSessionId to presenceTrack(activeSessionId)
                .after(LivePresence.parse(body, nowElapsed))
            val nowMs = System.currentTimeMillis()
            val nextSyncRiders = hostHint?.syncRiders ?: latest.liveRideSyncRiders
            val nextRiders = hostHint?.riders ?: latest.liveRideRiders
            val nextZeroSince = if (viewers > 0 || nextSyncRiders == true) {
                null
            } else {
                latest.zeroViewersSinceEpochMs ?: latest.startedAt?.toEpochMilli() ?: nowMs
            }
            val hibernation = evaluateZeroViewerHibernation(
                activeViewers = resolveEffectiveViewerCount(viewers, nextSyncRiders == true || (nextRiders ?: 1) > 1),
                zeroViewersSinceEpochMs = nextZeroSince,
                nowEpochMs = nowMs,
            )
            _state.value = latest.copy(
                activeViewers = viewers,
                zeroViewersSinceEpochMs = hibernation.zeroViewersSinceEpochMs,
                isZeroViewerHibernating = hibernation.isHibernating,
                liveRideRiders = nextRiders,
                liveRideSyncRiders = nextSyncRiders,
                lastSuccessfulLocationElapsed = nowElapsed,
                locationDegradedSinceElapsed = null,
                lastLocationFailureKind = null,
            )
        }
    }

    private suspend fun reconcileSessionAfterLocationConflict(
        sessionId: String,
        requestGeneration: Long,
        fallbackState: LiveShareState,
        fullUrl: String,
        initialToken: String,
    ): Result<Unit> {
        val getResp = runCatching {
            var resp = executeGet(fullUrl, initialToken)
            if (resp.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                val refreshed = firebaseIdToken(forceRefresh = true)
                resp = executeGet(fullUrl, refreshed)
            }
            resp
        }.getOrNull()

        if (!isGenerationStillActive(sessionId, requestGeneration)) {
            return Result.failure(LiveShareHttpException(HTTP_CONFLICT, errorCode = "LIVE_SESSION_CHANGED"))
        }

        when (getResp?.statusCode) {
            HttpURLConnection.HTTP_OK -> {
                val json = runCatching { JSONObject(getResp.body) }.getOrNull()
                val serverStatus = json?.optString("status")?.trim()?.lowercase()
                when (serverStatus) {
                    "stopped", "ended" -> {
                        activeSessionGeneration.incrementAndGet()
                        clearPresenceIfSession(sessionId)
                        activeSessionStore.clear()
                        val isPaired = _state.value.pairedGroupId != null || fallbackState.pairedGroupId != null
                        _state.value = LiveShareState(
                            status = LiveShareStatus.IDLE,
                            pairedRelayGone = isPaired,
                        )
                    }
                    "active" -> {
                        val lr = json.optJSONObject("liveRide")
                        val watchers = if (lr != null && lr.has("watchers") && !lr.isNull("watchers")) {
                            lr.optInt("watchers", -1).takeIf { it >= 0 }
                        } else null
                        val riders = if (lr != null && lr.has("riders") && !lr.isNull("riders")) {
                            lr.optInt("riders", -1).takeIf { it >= 1 }
                        } else null
                        val latest = _state.value
                        if (isGenerationStillActive(sessionId, requestGeneration) &&
                            (watchers != null || riders != null)
                        ) {
                            _state.value = latest.copy(
                                activeViewers = watchers ?: latest.activeViewers,
                                liveRideRiders = riders ?: latest.liveRideRiders,
                            )
                        }
                    }
                }
            }
            HttpURLConnection.HTTP_NOT_FOUND -> {
                activeSessionGeneration.incrementAndGet()
                clearPresenceIfSession(sessionId)
                activeSessionStore.clear()
                _state.value = _state.value.copy(status = LiveShareStatus.EXPIRED)
            }
        }
        return Result.failure(LiveShareHttpException(HTTP_CONFLICT, errorCode = "LIVE_SESSION_CHANGED"))
    }

    internal fun syncZeroViewerHibernation(
        sessionId: String,
        isHibernating: Boolean,
        zeroViewersSinceEpochMs: Long?,
    ) {
        val current = _state.value
        if (current.status == LiveShareStatus.ACTIVE &&
            current.sessionId == sessionId &&
            (current.isZeroViewerHibernating != isHibernating ||
                current.zeroViewersSinceEpochMs != zeroViewersSinceEpochMs)
        ) {
            _state.value = current.copy(
                isZeroViewerHibernating = isHibernating,
                zeroViewersSinceEpochMs = zeroViewersSinceEpochMs,
            )
        }
    }

    /**
     * Promotes a Direct Share recording into a standard standalone ride UI state (e.g., if user
     * switches back to full telemetry or keeps recording after stopping live share).
     */
    fun demotePrimaryToRideOnly() {
        val current = _state.value
        if (current.isLiveSharePrimary) {
            _state.value = current.copy(isLiveSharePrimary = false)
        }
    }

    /**
     * Toggles whether trusted watchers receive a notice when the active live session stops.
     * Takes effect on the subsequent stop request; existing links keep working until then.
     */
    fun setNotifyWatchersOnEnd(enabled: Boolean) {
        val current = _state.value
        if (current.status == LiveShareStatus.ACTIVE && current.notifyWatchersOnEnd != enabled) {
            val updated = current.copy(notifyWatchersOnEnd = enabled)
            _state.value = updated
            if (updated.sessionId != null) {
                persistActiveSession(updated)
            }
        }
    }

    /** Persists the host's "Let friends join" toggle across process death for the active session. */
    fun setAllowsJoining(enabled: Boolean) {
        val current = _state.value
        if (current.status == LiveShareStatus.ACTIVE && current.allowsJoining != enabled) {
            val updated = current.copy(allowsJoining = enabled)
            _state.value = updated
            if (updated.sessionId != null) {
                persistActiveSession(updated)
            }
        }
    }

    /** What ending a share on this phone left for the network; [deliverStop] sends it. */
    internal class StoredStop(
        val pending: PendingLiveShareStop?,
        val inFlight: CompletableDeferred<Result<Unit>>?,
    )

    suspend fun stopSession(
        reason: String? = null,
        stopKind: LiveShareStopKind = LiveShareStopKind.RIDER_CONFIRMED,
        notifyWatchersOnEndOverride: Boolean? = null,
        distanceKm: Double? = null,
        expectedSessionId: String? = null,
        expectedGeneration: Long? = null,
        markPairedRelayGone: Boolean = false,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val stored = synchronized(stopLock) {
            if (expectedSessionId != null && _state.value.sessionId != expectedSessionId) {
                return@withContext Result.failure(IllegalStateException("Stale session"))
            }
            if (expectedGeneration != null && activeSessionGeneration.get() != expectedGeneration) {
                return@withContext Result.failure(IllegalStateException("Stale session generation"))
            }
            storeStopLocked(reason, stopKind, notifyWatchersOnEndOverride, distanceKm, markPairedRelayGone)
        }
        deliverStop(stored)
    }

    /** Taken before a share starts; a later ride end makes it stale and the start is undone. */
    internal fun rideEndMark(): Long = rideEnds.get()

    /**
     * The ride has ended: ends its share on this phone, now and without the network, so it can run
     * before the ride is saved. Pass the result to [deliverStop] once the ride is safe. If the app
     * dies in between, [restore] finds the stored stop and sends it.
     *
     * Returns null when nothing was being shared.
     */
    internal fun closeForRideEnd(
        reason: String,
        stopKind: LiveShareStopKind,
        distanceKm: Double? = null,
        notifyWatchersOnEndOverride: Boolean? = null,
    ): StoredStop? = synchronized(stopLock) {
        rideEnds.incrementAndGet()
        val current = _state.value
        val sharing = current.status == LiveShareStatus.ACTIVE ||
            current.status == LiveShareStatus.STARTING ||
            current.stopOnRideEnd
        if (sharing) storeStopLocked(reason, stopKind, notifyWatchersOnEndOverride, distanceKm) else null
    }

    /** The on-device half of [stopSession], for a caller with more to end before the network. */
    internal fun storeStop(reason: String?, stopKind: LiveShareStopKind): StoredStop =
        synchronized(stopLock) { storeStopLocked(reason, stopKind) }

    private fun storeStopLocked(
        reason: String?,
        stopKind: LiveShareStopKind,
        notifyWatchersOnEndOverride: Boolean? = null,
        distanceKm: Double? = null,
        markPairedRelayGone: Boolean = false,
    ): StoredStop {
        val currentState = _state.value
        val activeSessionId = currentState.sessionId
        if (activeSessionId == null ||
            (currentState.status != LiveShareStatus.ACTIVE && currentState.status != LiveShareStatus.ERROR)
        ) {
            activeSessionStore.clear()
            _state.value = LiveShareState(
                status = LiveShareStatus.IDLE,
                pairedRelayGone = markPairedRelayGone || currentState.pairedRelayGone,
            )
            return StoredStop(pending = null, inFlight = lastStoppedSessionId?.let { inFlightStops[it] })
        }

        val effectiveNotifyOnEnd = (notifyWatchersOnEndOverride ?: currentState.notifyWatchersOnEnd) &&
            stopKind == LiveShareStopKind.RIDER_CONFIRMED
        val durationSecs = currentState.startedAt?.let {
            java.time.Duration.between(it, Instant.now()).seconds.coerceAtLeast(0L)
        } ?: 0L
        val expiresAtMillis = currentState.expiresAt?.toEpochMilli()
            ?: (System.currentTimeMillis() + 86_400_000L)

        val created = PendingLiveShareStop(
            sessionId = activeSessionId,
            reason = reason,
            stopKind = stopKind,
            notifyWatchersOnEnd = effectiveNotifyOnEnd,
            distanceKm = distanceKm,
            durationSecs = durationSecs,
            notifiedWatchersCount = currentState.notifiedWatchersCount,
            expiresAtMillis = expiresAtMillis,
        )
        // Crash-safe ordering: durably persist the pending stop handle BEFORE clearing
        // active_session so a process kill between writes leaves both records on disk
        // (where restore() gives pendingStopStore precedence) rather than losing both.
        activeSessionGeneration.incrementAndGet()
        restoredPendingRideAttachment = false
        clearPresenceIfSession(activeSessionId)
        pendingStopStore.upsert(created)
        activeSessionStore.clear()
        lastStoppedSessionId = activeSessionId
        _state.value = LiveShareState(
            status = LiveShareStatus.IDLE,
            pairedRelayGone = markPairedRelayGone,
        )
        return StoredStop(pending = created, inFlight = null)
    }

    /** Sends a stop that is already stored on this phone, and keeps retrying it if it does not get through. */
    internal suspend fun deliverStop(stored: StoredStop): Result<Unit> = withContext(Dispatchers.IO) {
        val pending = stored.pending
            ?: return@withContext stored.inFlight?.await() ?: Result.success(Unit)
        try {
            executeStopWithDeduplication(pending)
        } finally {
            if (pendingStopStore.contains(pending.sessionId)) {
                schedulePendingStopRetry()
            }
        }
    }

    suspend fun retryPendingStops(): Result<Unit> = withContext(Dispatchers.IO) {
        pendingRetryMutex.withLock {
            val pendingList = pendingStopStore.loadAll()
            if (pendingList.isEmpty()) return@withContext Result.success(Unit)
            var firstFailure: Throwable? = null
            for (pending in pendingList) {
                val activeNow = _state.value
                if (activeNow.status == LiveShareStatus.ACTIVE && activeNow.sessionId == pending.sessionId) {
                    continue
                }
                val res = executeStopWithDeduplication(pending)
                if (res.isFailure && firstFailure == null) {
                    firstFailure = res.exceptionOrNull()
                }
            }
            if (firstFailure != null && pendingStopStore.loadAll().isNotEmpty()) {
                schedulePendingStopRetry()
            }
            firstFailure?.let { Result.failure(it) } ?: Result.success(Unit)
        }
    }

    private suspend fun executeStopWithDeduplication(pending: PendingLiveShareStop): Result<Unit> {
        val existing = inFlightStops[pending.sessionId]
        if (existing != null) {
            return existing.await()
        }
        val deferred = CompletableDeferred<Result<Unit>>()
        val prior = inFlightStops.putIfAbsent(pending.sessionId, deferred)
        if (prior != null) {
            return prior.await()
        }
        val result = try {
            executePendingStop(pending)
        } catch (t: Throwable) {
            Result.failure(Exception(formatGracefulError(t as? Exception ?: Exception(t))))
        } finally {
            inFlightStops.remove(pending.sessionId, deferred)
        }
        deferred.complete(result)
        return result
    }

    private suspend fun executePendingStop(pending: PendingLiveShareStop): Result<Unit> {
        try {
            var token = firebaseIdToken(forceRefresh = false)
            val endpoint = String.format(AppConfig.LIVE_SHARE_STOP_ENDPOINT_TEMPLATE, pending.sessionId)
            val requestBody = buildStopRequestBody(
                reason = pending.reason,
                stopKind = pending.stopKind,
                notifyWatchersOnEnd = pending.notifyWatchersOnEnd,
                distanceKm = pending.distanceKm,
            ).toString()
            var response = executePost(baseUrl + endpoint, token, requestBody)
            if (response.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                val refreshed = firebaseIdToken(forceRefresh = true)
                if (refreshed != token) {
                    token = refreshed
                    response = executePost(baseUrl + endpoint, token, requestBody)
                }
            }
            var conflictAttempt = 0
            while (response.statusCode == HTTP_CONFLICT &&
                parseErrorCode(response.body) == "LIVE_SESSION_CHANGED" &&
                conflictAttempt < MAX_STOP_CONFLICT_RETRIES
            ) {
                stopConflictBackoff(conflictAttempt)
                conflictAttempt++
                response = executePost(baseUrl + endpoint, token, requestBody)
                if (response.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    val refreshed = firebaseIdToken(forceRefresh = true)
                    if (refreshed != token) {
                        token = refreshed
                        response = executePost(baseUrl + endpoint, token, requestBody)
                    }
                }
            }
            val statusCode = response.statusCode
            return when (statusCode) {
                HttpURLConnection.HTTP_OK -> {
                    pendingStopStore.remove(pending.sessionId)
                    onSessionEndedTelemetry(pending.sessionId, pending.durationSecs)
                    if (pending.notifyWatchersOnEnd && pending.notifiedWatchersCount > 0) {
                        onTripAssuranceEndSentTelemetry(
                            pending.stopKind.wireValue,
                            pending.notifiedWatchersCount,
                        )
                    }
                    stopAckListeners.forEach { it(pending.sessionId) }
                    Result.success(Unit)
                }
                HttpURLConnection.HTTP_NOT_FOUND, HttpURLConnection.HTTP_GONE -> {
                    pendingStopStore.remove(pending.sessionId)
                    Result.failure(LiveShareHttpException(statusCode))
                }
                HttpURLConnection.HTTP_UNAUTHORIZED -> Result.failure(LiveShareHttpException(statusCode))
                HTTP_CONFLICT -> Result.failure(
                    LiveShareHttpException(statusCode, errorCode = parseErrorCode(response.body)),
                )
                else -> Result.failure(Exception("Failed to stop session on server: $statusCode"))
            }
        } catch (e: Exception) {
            return Result.failure(Exception(formatGracefulError(e)))
        }
    }

    private fun executeGet(url: String, token: String): PostResponse =
        executeRequest(method = "GET", url = url, token = token, jsonBody = null)

    private fun executePost(url: String, token: String, jsonBody: String): PostResponse =
        executeRequest(method = "POST", url = url, token = token, jsonBody = jsonBody)

    private fun executeRequest(
        method: String,
        url: String,
        token: String,
        jsonBody: String?,
    ): PostResponse {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.requestMethod = method
            conn.setBearerToken(token)
            if (jsonBody != null) {
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                OutputStreamWriter(conn.outputStream).use { writer ->
                    writer.write(jsonBody)
                }
            }

            val code = conn.responseCode
            val retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            PostResponse(code, body, retryAfter)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val MAX_AUTO_WATCHERS = 5
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_CONFLICT = 409
        const val MAX_STOP_CONFLICT_RETRIES = 3
        const val MAX_LOCATION_CONFLICT_RETRIES = 2

        internal fun buildStartRequestBody(
            durationMinutes: Int,
            username: String?,
            watcherUids: List<String>,
            notifyWatchersOnEnd: Boolean = true,
            liveRide: PairedStartRequest? = null,
        ): JSONObject {
            val cleanedWatchers = watcherUids
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_AUTO_WATCHERS)
            return JSONObject().apply {
                put("durationMinutes", durationMinutes)
                if (!username.isNullOrBlank()) {
                    put("username", username)
                }
                if (cleanedWatchers.isNotEmpty()) {
                    put("watcherUids", JSONArray(cleanedWatchers))
                    put("notifyWatchersOnEnd", notifyWatchersOnEnd)
                }
                if (liveRide != null) {
                    put(
                        "liveRide",
                        JSONObject().apply {
                            put("activity", liveRide.activity.wireValue)
                            put("tokenHash", liveRide.tokenHash)
                            put("joinCode", liveRide.joinCode)
                            put("wrappedToken", liveRide.wrappedToken)
                            put("meta", liveRide.meta)
                            put("roster", liveRide.roster)
                        },
                    )
                }
            }
        }

        internal fun buildStopRequestBody(
            reason: String?,
            stopKind: LiveShareStopKind = LiveShareStopKind.RIDER_CONFIRMED,
            notifyWatchersOnEnd: Boolean = true,
            distanceKm: Double? = null,
        ): JSONObject {
            val gatedNotify = notifyWatchersOnEnd && stopKind == LiveShareStopKind.RIDER_CONFIRMED
            return JSONObject().apply {
                if (reason != null) {
                    put("stopReason", reason)
                }
                put("stopKind", stopKind.wireValue)
                put("notifyWatchersOnEnd", gatedNotify)
                if (distanceKm != null && distanceKm.isFinite() && distanceKm >= 0.0) {
                    put("distanceKm", distanceKm)
                }
            }
        }

        internal fun buildPushLocationBody(
            lat: Double,
            lon: Double,
            batteryLevel: Int?,
            speed: Float?,
            heading: Float?,
            effectivePowerSave: Boolean,
            isPaused: Boolean = false,
            pauseReason: String? = null,
            timestampIso: String = DateTimeFormatter.ISO_INSTANT.format(Instant.now()),
            sampledAtMs: Long? = null,
        ): JSONObject {
            val sanitizedSpeed = if (isPaused) 0f else speed
            val sanitizedHeading = if (isPaused) null else heading
            val normalizedReason = if (isPaused) {
                when (pauseReason?.trim()?.lowercase()) {
                    "auto" -> "auto"
                    "manual" -> "manual"
                    else -> null
                }
            } else {
                null
            }
            return JSONObject().apply {
                put("lat", lat)
                put("lng", lon)
                if (batteryLevel != null) put("batteryLevel", batteryLevel)
                if (sanitizedSpeed != null) put("speed", sanitizedSpeed)
                if (sanitizedHeading != null) put("heading", sanitizedHeading)
                put("powerSaveMode", effectivePowerSave)
                put("isPaused", isPaused)
                if (normalizedReason != null) put("pauseReason", normalizedReason)
                put("timestamp", timestampIso)
                if (!isPaused && sampledAtMs != null && sampledAtMs > 0) put("sampledAtMs", sampledAtMs)
            }
        }

        internal fun parseStartResponse(body: String): ParsedLiveShareStartResponse {
            val json = JSONObject(body)
            return ParsedLiveShareStartResponse(
                sessionId = json.getString("sessionId"),
                shareLink = json.getString("shareLink"),
                expiresAt = Instant.parse(json.getString("expiresAt")),
                notifiedWatchersCount = json.optInt("notifiedWatchersCount", 0).coerceAtLeast(0),
                groupId = json.optString("groupId").takeIf { it.isNotEmpty() },
                joinCode = json.optString("joinCode").takeIf { it.isNotEmpty() },
                resumed = json.optBoolean("resumed", false),
            )
        }

        internal fun parseLiveRideHostHint(body: String): PairedLocationHint? {
            if (body.isBlank()) return null
            return runCatching {
                val liveRideObj = JSONObject(body).optJSONObject("liveRide") ?: return null
                val riders = if (liveRideObj.has("riders") && !liveRideObj.isNull("riders")) {
                    liveRideObj.optInt("riders", -1).takeIf { it >= 1 }
                } else {
                    null
                }
                val syncRiders = if (liveRideObj.has("syncRiders") && !liveRideObj.isNull("syncRiders")) {
                    liveRideObj.opt("syncRiders") as? Boolean
                } else {
                    null
                }
                PairedLocationHint(riders = riders, syncRiders = syncRiders)
            }.getOrNull()
        }

        internal fun parseErrorCode(body: String?): String? {
            if (body.isNullOrBlank()) return null
            return runCatching {
                JSONObject(body).optString("code").takeIf { it.isNotBlank() }
            }.getOrNull()
        }

        /**
         * While another rider has joined, spectator-only idle backoff must stay overridden even if
         * activeViewers is 0 (TASK-467 contract).
         */
        internal fun resolveEffectiveViewerCount(activeViewers: Int, hasJoinedRiders: Boolean): Int =
            if (hasJoinedRiders) maxOf(activeViewers, 1) else activeViewers

        internal fun parseActiveViewers(body: String, fallback: Int = 0): Int {
            if (body.isBlank()) return fallback
            return runCatching {
                val json = JSONObject(body)
                if (json.has("activeViewers")) json.optInt("activeViewers", fallback).coerceAtLeast(0)
                else fallback
            }.getOrDefault(fallback)
        }

        /** Battery level threshold (percentage) at or below which power save cadence is enforced. */
        const val LOW_BATTERY_THRESHOLD_PERCENT = 15

        /** Minimum broadcast interval (15s) enforced when device is in low battery or power save mode. */
        const val POWER_SAVE_MIN_INTERVAL_MS = 15_000L

        /** Duration with zero active viewers (10 minutes) before broadcaster steps down to eco cadence (CIE-046). */
        const val ZERO_VIEWER_HIBERNATION_THRESHOLD_MS = 600_000L

        /** Minimum broadcast interval (30s) enforced during zero-viewer hibernation (CIE-046). */
        const val ZERO_VIEWER_HIBERNATION_INTERVAL_MS = 30_000L

        data class ZeroViewerHibernationEvaluation(
            val isHibernating: Boolean,
            val zeroViewersSinceEpochMs: Long?,
            val idleDurationMs: Long,
            val effectiveIntervalMs: Long,
        )

        /**
         * Resolves whether power save mode should be active based on OS power save mode
         * and low battery threshold (<= 15%).
         */
        fun isEffectivePowerSave(isOsPowerSave: Boolean, batteryLevel: Int?): Boolean {
            if (isOsPowerSave) return true
            if (batteryLevel != null && batteryLevel in 0..LOW_BATTERY_THRESHOLD_PERCENT) return true
            return false
        }

        /**
         * Computes the adaptive base interval for location pushes (CIE-015).
         * When in power saving mode or low battery (<= 15%), updates are throttled
         * to at least [POWER_SAVE_MIN_INTERVAL_MS] (15s) to defend the rider's remaining battery.
         */
        fun computeAdaptiveBaseIntervalMs(
            configuredIntervalMs: Long,
            isPowerSaveOrLowBattery: Boolean
        ): Long {
            return if (isPowerSaveOrLowBattery) {
                maxOf(configuredIntervalMs, POWER_SAVE_MIN_INTERVAL_MS)
            } else {
                configuredIntervalMs
            }
        }

        /**
         * CIE-046: Evaluates whether broadcaster has remained at 0 active viewers for >= 10 minutes
         * and steps push cadence to at least [ZERO_VIEWER_HIBERNATION_INTERVAL_MS] (30s), resuming
         * normal/power-save cadence immediately once any viewer connects.
         */
        fun evaluateZeroViewerHibernation(
            activeViewers: Int,
            zeroViewersSinceEpochMs: Long?,
            nowEpochMs: Long,
            configuredIntervalMs: Long = 5_000L,
            isPowerSaveOrLowBattery: Boolean = false,
            thresholdMs: Long = ZERO_VIEWER_HIBERNATION_THRESHOLD_MS,
            hibernationIntervalMs: Long = ZERO_VIEWER_HIBERNATION_INTERVAL_MS,
        ): ZeroViewerHibernationEvaluation {
            val normalBaseIntervalMs = computeAdaptiveBaseIntervalMs(
                configuredIntervalMs = maxOf(1_000L, configuredIntervalMs),
                isPowerSaveOrLowBattery = isPowerSaveOrLowBattery,
            )
            if (activeViewers > 0) {
                return ZeroViewerHibernationEvaluation(
                    isHibernating = false,
                    zeroViewersSinceEpochMs = null,
                    idleDurationMs = 0L,
                    effectiveIntervalMs = normalBaseIntervalMs,
                )
            }
            val effectiveStartMs = zeroViewersSinceEpochMs ?: nowEpochMs
            val idleDurationMs = maxOf(0L, nowEpochMs - effectiveStartMs)
            val isHibernating = idleDurationMs >= maxOf(1_000L, thresholdMs)
            val effectiveIntervalMs = if (isHibernating) {
                maxOf(normalBaseIntervalMs, maxOf(1_000L, hibernationIntervalMs))
            } else {
                normalBaseIntervalMs
            }
            return ZeroViewerHibernationEvaluation(
                isHibernating = isHibernating,
                zeroViewersSinceEpochMs = effectiveStartMs,
                idleDurationMs = idleDurationMs,
                effectiveIntervalMs = effectiveIntervalMs,
            )
        }

        /**
         * CIE-046: Builds sanitized non-PII telemetry properties for zero-viewer hibernation transitions.
         */
        fun buildZeroViewerHibernationTelemetryPayload(
            sessionId: String,
            isHibernating: Boolean,
            idleDurationMs: Long,
            intervalMs: Long,
            platform: String = "android",
        ): Map<String, Any> {
            return mapOf(
                "session_id" to sessionId,
                "sessionId" to sessionId,
                "is_hibernating" to isHibernating,
                "idle_seconds" to maxOf(0L, idleDurationMs / 1_000L),
                "interval_seconds" to maxOf(1L, intervalMs / 1_000L),
                "platform" to platform,
            )
        }

        /**
         * Calculates an adaptive, jittered exponential backoff delay for location pushes during live sharing (CIE-003).
         * Progression:
         * - 0 failures: [baseIntervalMs] (standard broadcast cadence, e.g. 5,000ms)
         * - 1 failure:  base + 1,000ms + jitter
         * - 2 failures: base + 3,000ms + jitter
         * - 3 failures: base + 6,000ms + jitter
         * - 4+ failures: capped at maxOf(baseIntervalMs, [maxIntervalMs]) (default 15,000ms)
         */
        fun computePushBackoffDelay(
            consecutiveFailures: Int,
            baseIntervalMs: Long = 5_000L,
            maxIntervalMs: Long = 15_000L,
            randomProvider: () -> Double = { Math.random() },
        ): Long {
            if (consecutiveFailures <= 0) return baseIntervalMs
            val effectiveMaxMs = maxOf(baseIntervalMs, maxIntervalMs)
            val stepIncrements = longArrayOf(1_000L, 3_000L, 6_000L, 10_000L)
            val stepIndex = (consecutiveFailures - 1).coerceIn(0, stepIncrements.lastIndex)
            val step = stepIncrements[stepIndex]
            val jitter = (randomProvider() * 500L).toLong()
            return (baseIntervalMs + step + jitter).coerceAtMost(effectiveMaxMs)
        }

        fun isAuthenticationError(e: Throwable?): Boolean {
            return e is LiveShareHttpException && e.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED
        }

        fun isRateLimitError(e: Throwable?): Boolean {
            return e is LiveShareHttpException && e.statusCode == HTTP_TOO_MANY_REQUESTS
        }

        fun formatRateLimitedMessage(
            strings: AppStrings = AppStrings(),
            retryAfterSeconds: Int? = null,
        ): String {
            return if (retryAfterSeconds != null && retryAfterSeconds >= 3600) {
                strings.liveShareRateLimitDaily
            } else {
                strings.liveShareRateLimitShort
            }
        }

        fun formatGracefulError(e: Throwable?, strings: AppStrings = AppStrings()): String {
            val msg = e?.message ?: return "Live share service is temporarily unreachable. Please try again."
            return when {
                isAuthenticationError(e) || msg.contains("HTTP 401", ignoreCase = true) || msg.contains("401 Unauthorized", ignoreCase = true) ->
                    strings.liveShareAuthExpired
                e is LiveShareHttpException && e.statusCode == HTTP_TOO_MANY_REQUESTS ->
                    formatRateLimitedMessage(strings, e.retryAfterSeconds)
                msg.contains("HTTP 429", ignoreCase = true) ->
                    formatRateLimitedMessage(strings, null)
                msg.contains("Unable to resolve host", ignoreCase = true) ||
                msg.contains("No address associated with hostname", ignoreCase = true) ||
                msg.contains("UnknownHostException", ignoreCase = true) ||
                msg.contains("shvms.in", ignoreCase = true) ->
                    "Unable to reach live share server. Please verify your internet connection and try again."
                msg.contains("ConnectException", ignoreCase = true) ||
                msg.contains("SocketTimeoutException", ignoreCase = true) ||
                msg.contains("Failed to connect", ignoreCase = true) ||
                msg.contains("timeout", ignoreCase = true) ||
                msg.contains("Connection refused", ignoreCase = true) ->
                    "Connection timed out. Please check your internet connection and try again."
                msg.contains("SSLException", ignoreCase = true) ||
                msg.contains("SSLHandshakeException", ignoreCase = true) ->
                    "Secure connection to live sharing server failed. Please try again."
                msg.contains("Failed to start session", ignoreCase = true) ||
                msg.contains("500") || msg.contains("502") || msg.contains("503") || msg.contains("404") ->
                    "Live sharing service is temporarily unavailable. Please try again later."
                else -> "Unable to connect to live share service. Please check your network connection."
            }
        }
    }
}
