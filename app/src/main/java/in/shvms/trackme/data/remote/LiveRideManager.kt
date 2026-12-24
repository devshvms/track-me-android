package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.domain.live.LiveRideLeaveReason
import `in`.shvms.trackme.domain.live.LiveRideLink
import `in`.shvms.trackme.domain.live.LiveRideStartSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class LiveRideStatus {
    IDLE,
    STARTING,
    ACTIVE,
    ERROR,
}

enum class LiveRideRole {
    NONE,
    HOST,
    JOINED_RIDER,
}

data class LiveRideState(
    val status: LiveRideStatus = LiveRideStatus.IDLE,
    val role: LiveRideRole = LiveRideRole.NONE,
    val sessionId: String? = null,
    val groupId: String? = null,
    val activity: LiveRideActivity = LiveRideActivity.CYCLE,
    val shareLink: String? = null,
    val joinCode: String? = null,
    val ridersCount: Int? = null,
    val watchersCount: Int? = null,
    val expiresAtMillis: Long = 0L,
    val notifiedWatchersCount: Int = 0,
    val sharedWatcherNames: List<String> = emptyList(),
) {
    val isActive: Boolean get() = status == LiveRideStatus.ACTIVE
}

/**
 * Backend seam for TASK-468.
 *
 * Defaults to [LegacyCoupledLiveRideBackend] (using existing `/api/track/...` and `/api/group/...`
 * relays) until Codex's paired TASK-467 backend contract lands on `feat/1.9.8`.
 */
interface LiveRideBackend {
    /**
     * True when this backend delegates to [LiveShareManager] and [GroupSessionManager] so
     * [LiveRideManager] should end the active session when those relays stop or expire.
     */
    val tracksLocalRelays: Boolean get() = false

    suspend fun startHostSession(
        activity: LiveRideActivity,
        durationMinutes: Int,
        username: String?,
        photoUrl: String?,
        watcherUids: List<String>,
        sharedWatcherNames: List<String>,
        notifyWatchersOnEnd: Boolean,
        isLiveSharePrimary: Boolean,
    ): Result<StartedLiveRide>

    suspend fun joinSession(
        invite: LiveRideDeepLink,
        displayName: String?,
        photoUrl: String?,
    ): Result<JoinedLiveRide>

    suspend fun stopHostSession(reason: String, stopKind: LiveShareStopKind): Result<Unit>

    suspend fun leaveJoinedSession(): Result<Unit>

    data class StartedLiveRide(
        val sessionId: String,
        val groupId: String?,
        val shareLink: String,
        val joinCode: String?,
        val expiresAtMillis: Long,
        val notifiedWatchersCount: Int,
        val sharedWatcherNames: List<String>,
    )

    data class JoinedLiveRide(
        val sessionId: String?,
        val groupId: String,
        val shareLink: String,
        val joinCode: String?,
        val expiresAtMillis: Long,
    )
}

class LegacyCoupledLiveRideBackend(
    private val liveShareManager: LiveShareManager,
    private val groupSessionManager: GroupSessionManager,
) : LiveRideBackend {
    override val tracksLocalRelays: Boolean = true

    override suspend fun startHostSession(
        activity: LiveRideActivity,
        durationMinutes: Int,
        username: String?,
        photoUrl: String?,
        watcherUids: List<String>,
        sharedWatcherNames: List<String>,
        notifyWatchersOnEnd: Boolean,
        isLiveSharePrimary: Boolean,
    ): Result<LiveRideBackend.StartedLiveRide> {
        val clampedDuration = durationMinutes.coerceIn(1, LiveRideCopy.MAX_COUPLED_DURATION_MINUTES)
        val liveShareResult = liveShareManager.startSession(
            durationMinutes = clampedDuration,
            username = username,
            stopOnRideEnd = true,
            watcherUids = watcherUids,
            isLiveSharePrimary = isLiveSharePrimary,
            sharedWatcherNames = sharedWatcherNames,
            notifyWatchersOnEnd = notifyWatchersOnEnd,
        )
        val liveState = liveShareResult.getOrElse { return Result.failure(it) }
        val sessionId = liveState.sessionId
            ?: return Result.failure(IllegalStateException("Missing live session ID"))

        val groupName = username?.takeIf { it.isNotBlank() }?.let { "$it · ${activity.wireValue}" }
            ?: "TrackMe ${activity.wireValue}"
        val groupResult = groupSessionManager.createGroup(
            groupName = groupName,
            durationMinutes = clampedDuration,
            maxMembers = 5,
            displayName = username,
            photoUrl = photoUrl,
        )
        val groupState = groupResult.getOrNull()
        if (groupState != null) {
            // Immediately promote to LIVE so anyone opening the single link can join right away.
            groupSessionManager.startGroup()
        }

        val shareLink = LiveRideLink.buildShareUrl(
            sessionId = sessionId,
            inviteToken = groupState?.inviteToken,
        )
        val expiresAtMillis = groupState?.expiresAtMillis?.takeIf { it > 0L }
            ?: liveState.expiresAt?.toEpochMilli()
            ?: (System.currentTimeMillis() + clampedDuration * 60_000L)

        return Result.success(
            LiveRideBackend.StartedLiveRide(
                sessionId = sessionId,
                groupId = groupState?.groupId,
                shareLink = shareLink,
                joinCode = groupState?.joinCode,
                expiresAtMillis = expiresAtMillis,
                notifiedWatchersCount = liveState.notifiedWatchersCount,
                sharedWatcherNames = sharedWatcherNames,
            ),
        )
    }

    override suspend fun joinSession(
        invite: LiveRideDeepLink,
        displayName: String?,
        photoUrl: String?,
    ): Result<LiveRideBackend.JoinedLiveRide> {
        val joinResult = when {
            !invite.inviteToken.isNullOrBlank() ->
                groupSessionManager.joinByToken(invite.inviteToken, displayName, photoUrl)
            !invite.joinCode.isNullOrBlank() ->
                groupSessionManager.joinByCode(invite.joinCode, displayName, photoUrl)
            else -> Result.failure(IllegalArgumentException("Invite link cannot join without a token or code."))
        }
        val groupState = joinResult.getOrElse { return Result.failure(it) }
        val groupId = groupState.groupId
            ?: return Result.failure(IllegalStateException("Missing joined group ID"))
        val token = invite.inviteToken ?: groupState.inviteToken
        val shareLink = if (!invite.sessionId.isNullOrBlank()) {
            LiveRideLink.buildShareUrl(invite.sessionId, token)
        } else if (!token.isNullOrBlank()) {
            "${AppConfig.LIVE_SHARE_BASE_URL}${AppConfig.GROUP_INVITE_LINK_PREFIX}$token"
        } else {
            AppConfig.LIVE_SHARE_BASE_URL
        }
        return Result.success(
            LiveRideBackend.JoinedLiveRide(
                sessionId = invite.sessionId,
                groupId = groupId,
                shareLink = shareLink,
                joinCode = groupState.joinCode,
                expiresAtMillis = groupState.expiresAtMillis,
            ),
        )
    }

    override suspend fun stopHostSession(reason: String, stopKind: LiveShareStopKind): Result<Unit> {
        val shareStop = if (liveShareManager.state.value.status == LiveShareStatus.ACTIVE) {
            liveShareManager.stopSession(reason = reason, stopKind = stopKind)
        } else {
            Result.success(Unit)
        }
        if (groupSessionManager.state.value.isActive) {
            if (groupSessionManager.state.value.isLeader) {
                groupSessionManager.endGroup()
            } else {
                groupSessionManager.leaveGroup()
            }
        }
        return shareStop
    }

    override suspend fun leaveJoinedSession(): Result<Unit> {
        return if (groupSessionManager.state.value.isActive) {
            groupSessionManager.leaveGroup()
        } else {
            Result.success(Unit)
        }
    }
}

/**
 * Coordinates the unified Live ride lifecycle behind `FeatureFlag.RX_LIVE_RIDE`.
 */
class LiveRideManager(
    private val liveShareManager: LiveShareManager,
    private val groupSessionManager: GroupSessionManager,
    private val backend: LiveRideBackend = LegacyCoupledLiveRideBackend(liveShareManager, groupSessionManager),
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val liveShareStateFlow: StateFlow<LiveShareState> = liveShareManager.state,
    private val groupStateFlow: StateFlow<GroupSessionState> = groupSessionManager.state,
    private val groupEndNoticeFlow: StateFlow<GroupEndNotice?> = groupSessionManager.endNotice,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val leaveReporter: (LiveRideLeaveReason, Int?, Int?) -> Unit = { reason, riders, watchers ->
        AnalyticsManager.trackLiveRideLeft(reason, riders, watchers)
    },
) {
    private val localState = MutableStateFlow(LiveRideState())
    private val _state = MutableStateFlow(LiveRideState())
    val state: StateFlow<LiveRideState> = _state.asStateFlow()

    init {
        scope.launch {
            combine(
                localState,
                liveShareStateFlow,
                groupStateFlow,
                groupEndNoticeFlow,
            ) { local, liveShare, group, endNotice ->
                RelaySnapshot(local, liveShare, group, endNotice)
            }.collect { snap ->
                val merged = mergeState(snap.local, snap.liveShare, snap.group, snap.endNotice)
                if (backend.tracksLocalRelays &&
                    snap.local.role != LiveRideRole.NONE &&
                    snap.local.status == LiveRideStatus.ACTIVE &&
                    merged.status == LiveRideStatus.IDLE
                ) {
                    if (localState.compareAndSet(snap.local, LiveRideState())) {
                        val reason = resolveRelayLeaveReason(snap.local, snap.liveShare, snap.endNotice)
                        leaveReporter(reason, snap.local.ridersCount, snap.local.watchersCount)
                    }
                }
                _state.value = merged
            }
        }
    }

    private data class RelaySnapshot(
        val local: LiveRideState,
        val liveShare: LiveShareState,
        val group: GroupSessionState,
        val endNotice: GroupEndNotice?,
    )

    private fun updateLocalState(next: LiveRideState) {
        localState.value = next
        _state.value = mergeState(
            next,
            liveShareStateFlow.value,
            groupStateFlow.value,
            groupEndNoticeFlow.value,
        )
    }

    private fun resolveRelayLeaveReason(
        local: LiveRideState,
        liveShare: LiveShareState,
        endNotice: GroupEndNotice?,
    ): LiveRideLeaveReason = when {
        endNotice?.reason == GroupEndReason.EXPIRED -> LiveRideLeaveReason.EXPIRED
        liveShare.status == LiveShareStatus.EXPIRED -> LiveRideLeaveReason.EXPIRED
        local.expiresAtMillis in 1..clockMillis() -> LiveRideLeaveReason.EXPIRED
        endNotice?.reason == GroupEndReason.REMOVED -> LiveRideLeaveReason.REMOVED
        else -> LiveRideLeaveReason.HOST_ENDED
    }

    private fun mergeState(
        local: LiveRideState,
        liveShare: LiveShareState,
        group: GroupSessionState,
        endNotice: GroupEndNotice?,
    ): LiveRideState {
        if (local.status == LiveRideStatus.STARTING) return local
        val now = clockMillis()
        val hostExpired = local.role == LiveRideRole.HOST && (
            liveShare.status == LiveShareStatus.EXPIRED ||
                (local.groupId != null && group.status == GroupSessionStatus.ENDED && endNotice?.reason == GroupEndReason.EXPIRED) ||
                (local.expiresAtMillis in 1..now)
            )
        val hasActiveHost = local.role == LiveRideRole.HOST &&
            !hostExpired &&
            (liveShare.status == LiveShareStatus.ACTIVE || group.isActive)
        val joinExpired = local.role == LiveRideRole.JOINED_RIDER && (local.expiresAtMillis in 1..now)
        val hasActiveJoin = local.role == LiveRideRole.JOINED_RIDER && !joinExpired && group.isActive

        return when {
            hasActiveHost -> local.copy(
                status = LiveRideStatus.ACTIVE,
                groupId = group.groupId ?: local.groupId,
                ridersCount = if (group.isActive) group.roster.size.coerceAtLeast(1) else (local.ridersCount ?: 1),
                watchersCount = if (liveShare.status == LiveShareStatus.ACTIVE) liveShare.activeViewers else local.watchersCount,
                expiresAtMillis = group.expiresAtMillis.takeIf { it > 0L } ?: local.expiresAtMillis,
            )
            hasActiveJoin -> local.copy(
                status = LiveRideStatus.ACTIVE,
                groupId = group.groupId ?: local.groupId,
                ridersCount = group.roster.size.coerceAtLeast(1),
                expiresAtMillis = group.expiresAtMillis.takeIf { it > 0L } ?: local.expiresAtMillis,
            )
            !backend.tracksLocalRelays && local.role != LiveRideRole.NONE && local.status == LiveRideStatus.ACTIVE -> {
                // Custom/test backend that does not drive local relay flows.
                local
            }
            backend.tracksLocalRelays && local.role != LiveRideRole.NONE && local.status == LiveRideStatus.ACTIVE -> {
                // Local relays ended, expired, or removed this active session.
                LiveRideState()
            }
            group.isActive &&
                liveShare.status != LiveShareStatus.EXPIRED &&
                !(group.expiresAtMillis in 1..now) -> {
                // Restored group session after process death or legacy active group.
                LiveRideState(
                    status = LiveRideStatus.ACTIVE,
                    role = if (group.isLeader) LiveRideRole.HOST else LiveRideRole.JOINED_RIDER,
                    sessionId = liveShare.sessionId,
                    groupId = group.groupId,
                    activity = local.activity,
                    shareLink = liveShare.sessionId?.let { LiveRideLink.buildShareUrl(it, group.inviteToken) }
                        ?: group.inviteToken?.let { "${AppConfig.LIVE_SHARE_BASE_URL}${AppConfig.GROUP_INVITE_LINK_PREFIX}$it" },
                    joinCode = group.joinCode,
                    ridersCount = group.roster.size.coerceAtLeast(1),
                    watchersCount = if (liveShare.status == LiveShareStatus.ACTIVE) liveShare.activeViewers else null,
                    expiresAtMillis = group.expiresAtMillis,
                )
            }
            else -> local
        }
    }

    suspend fun startAsHost(
        activity: LiveRideActivity,
        durationMinutes: Int,
        source: LiveRideStartSource,
        username: String?,
        photoUrl: String?,
        watcherUids: List<String> = emptyList(),
        sharedWatcherNames: List<String> = emptyList(),
        notifyWatchersOnEnd: Boolean = true,
        isLiveSharePrimary: Boolean = false,
    ): Result<LiveRideState> {
        updateLocalState(
            localState.value.copy(
                status = LiveRideStatus.STARTING,
                role = LiveRideRole.HOST,
                activity = activity,
            ),
        )
        val result = backend.startHostSession(
            activity = activity,
            durationMinutes = durationMinutes,
            username = username,
            photoUrl = photoUrl,
            watcherUids = watcherUids,
            sharedWatcherNames = sharedWatcherNames,
            notifyWatchersOnEnd = notifyWatchersOnEnd,
            isLiveSharePrimary = isLiveSharePrimary,
        )
        return result.fold(
            onSuccess = { started ->
                val activeState = LiveRideState(
                    status = LiveRideStatus.ACTIVE,
                    role = LiveRideRole.HOST,
                    sessionId = started.sessionId,
                    groupId = started.groupId,
                    activity = activity,
                    shareLink = started.shareLink,
                    joinCode = started.joinCode,
                    ridersCount = 1,
                    watchersCount = 0,
                    expiresAtMillis = started.expiresAtMillis,
                    notifiedWatchersCount = started.notifiedWatchersCount,
                    sharedWatcherNames = started.sharedWatcherNames,
                )
                updateLocalState(activeState)
                AnalyticsManager.trackLiveRideStarted(source)
                Result.success(activeState)
            },
            onFailure = { error ->
                updateLocalState(LiveRideState(status = LiveRideStatus.ERROR))
                Result.failure(error)
            },
        )
    }

    suspend fun joinFromInvite(
        invite: LiveRideDeepLink,
        activity: LiveRideActivity,
        displayName: String?,
        photoUrl: String?,
        watchersCount: Int? = null,
    ): Result<LiveRideState> {
        updateLocalState(
            localState.value.copy(
                status = LiveRideStatus.STARTING,
                role = LiveRideRole.JOINED_RIDER,
                activity = activity,
            ),
        )
        val result = backend.joinSession(
            invite = invite,
            displayName = displayName,
            photoUrl = photoUrl,
        )
        return result.fold(
            onSuccess = { joined ->
                val activeState = LiveRideState(
                    status = LiveRideStatus.ACTIVE,
                    role = LiveRideRole.JOINED_RIDER,
                    sessionId = joined.sessionId,
                    groupId = joined.groupId,
                    activity = activity,
                    shareLink = joined.shareLink,
                    joinCode = joined.joinCode,
                    ridersCount = groupStateFlow.value.roster.size.coerceAtLeast(1),
                    watchersCount = watchersCount,
                    expiresAtMillis = joined.expiresAtMillis,
                )
                updateLocalState(activeState)
                AnalyticsManager.trackLiveRideJoined(
                    activity = activity,
                    ridersCount = activeState.ridersCount,
                    watchersCount = activeState.watchersCount,
                )
                Result.success(activeState)
            },
            onFailure = { error ->
                updateLocalState(LiveRideState(status = LiveRideStatus.ERROR))
                Result.failure(error)
            },
        )
    }

    suspend fun stopOrLeave(
        reason: LiveRideLeaveReason = LiveRideLeaveReason.RIDER_STOPPED,
        stopKind: LiveShareStopKind = LiveShareStopKind.RIDER_CONFIRMED,
    ): Result<Unit> {
        val current = state.value
        if (!current.isActive && current.role == LiveRideRole.NONE) {
            return Result.success(Unit)
        }
        val riders = current.ridersCount
        val watchers = current.watchersCount
        val role = current.role
        updateLocalState(LiveRideState())
        val result = when (role) {
            LiveRideRole.HOST -> backend.stopHostSession(
                reason = "Live ride stopped ($reason)",
                stopKind = stopKind,
            )
            LiveRideRole.JOINED_RIDER -> backend.leaveJoinedSession()
            LiveRideRole.NONE -> Result.success(Unit)
        }
        leaveReporter(reason, riders, watchers)
        return result
    }
}

internal fun formatLiveRideErrorMessage(
    error: Throwable?,
    fallback: String,
    strings: `in`.shvms.trackme.ui.localization.AppStrings,
): String = when {
    LiveShareManager.isAuthenticationError(error) -> strings.liveShareAuthExpired
    error is GroupSignedOutException -> strings.liveShareAuthRequired
    LiveShareManager.isRateLimitError(error) -> {
        val retrySec = (error as? LiveShareHttpException)?.retryAfterSeconds
        if (retrySec != null && retrySec >= 3600) {
            strings.liveShareRateLimitDaily
        } else {
            strings.liveShareRateLimitShort
        }
    }
    error is GroupHttpException -> error.formatLocalizedMessage(strings)
        ?: when (error.code) {
            "GROUP_NOT_FOUND", "ENDED" -> strings.groupEnded
            "EXPIRED" -> strings.groupExpired
            else -> fallback
        }
    else -> fallback
}
