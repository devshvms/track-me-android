package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.config.AppConfig
import `in`.shvms.trackme.data.crypto.GroupCrypto
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideCopy
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.domain.live.LiveRideLeaveReason
import `in`.shvms.trackme.domain.live.LiveRideLink
import `in`.shvms.trackme.domain.live.LiveRideStartSource
import com.google.firebase.auth.FirebaseAuth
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
    val syncRiders: Boolean = false,
    val allowsJoining: Boolean = true,
) {
    val isActive: Boolean get() = status == LiveRideStatus.ACTIVE
}

/**
 * Backend seam for TASK-468.
 *
 * Defaults to [PairedLiveRideBackend] wired to the paired `/api/track/start` + `/api/group/join`
 * TASK-467 contract.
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

/**
 * Paired TASK-467 backend:
 * - Host starts session + reserved solo LIVE group atomically via `POST /api/track/start` (`liveRide`),
 *   keeping group sync dormant until `POST /api/track/<id>/location` returns `syncRiders = true`.
 * - App appends `#<token>` strictly client-side; raw tokens never leave in API payloads or push notices.
 * - Join verifies `resolved.liveSessionId == invite.sessionId` and includes `liveSessionId` for paired groups.
 * - Host stop hits `POST /api/track/<id>/stop` (retrying `409 LIVE_SESSION_CHANGED`) and clears the local group.
 */
class PairedLiveRideBackend(
    private val liveShareManager: LiveShareManager,
    private val groupSessionManager: GroupSessionManager,
    private val currentUidProvider: () -> String? = { FirebaseAuth.getInstance().currentUser?.uid },
) : LiveRideBackend {
    override val tracksLocalRelays: Boolean = true

    private data class PairedAttempt(
        val token: String,
        val joinCode: String,
        val request: PairedStartRequest,
    )

    private fun buildAttempt(
        activity: LiveRideActivity,
        groupName: String,
        username: String?,
        photoUrl: String?,
        uid: String,
    ): PairedAttempt {
        val token = GroupCrypto.generateInviteToken()
        val key = GroupCrypto.deriveGroupKey(token)
        val joinCode = GroupCrypto.generateJoinCode()
        val meta = GroupCrypto.seal(
            key,
            GroupWire.encodeMeta(groupName, username),
            GroupCrypto.Purpose.Meta,
        )
        val roster = GroupCrypto.seal(
            key,
            GroupWire.encodeRoster(username, GroupSessionManager.initialsOf(username), photoUrl),
            GroupCrypto.Purpose.Roster(uid),
        )
        return PairedAttempt(
            token = token,
            joinCode = joinCode,
            request = PairedStartRequest(
                activity = activity,
                tokenHash = GroupCrypto.groupTokenHash(token),
                joinCode = joinCode,
                wrappedToken = GroupCrypto.wrapTokenForCode(joinCode, token),
                meta = meta,
                roster = roster,
            ),
        )
    }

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
        val uid = currentUidProvider() ?: return Result.failure(GroupSignedOutException())
        val clampedDuration = durationMinutes.coerceIn(1, LiveRideCopy.MAX_COUPLED_DURATION_MINUTES)
        // One mark for every attempt below, so a retry cannot start sharing after the ride has ended.
        val rideEndMark = liveShareManager.rideEndMark()
        val groupName = username?.takeIf { it.isNotBlank() }?.let { "$it · ${activity.wireValue}" }
            ?: "TrackMe ${activity.wireValue}"

        var attempt = buildAttempt(activity, groupName, username, photoUrl, uid)
        var result = liveShareManager.startSession(
            durationMinutes = clampedDuration,
            username = username,
            stopOnRideEnd = true,
            watcherUids = watcherUids,
            isLiveSharePrimary = isLiveSharePrimary,
            sharedWatcherNames = sharedWatcherNames,
            notifyWatchersOnEnd = notifyWatchersOnEnd,
            liveRide = attempt.request,
            rideEndMark = rideEndMark,
        )
        if (result.isFailure) {
            val err = result.exceptionOrNull()
            val code = (err as? LiveShareHttpException)?.errorCode
            val isLiveRideDisabled = err is LiveShareHttpException &&
                err.statusCode == LiveShareManager.HTTP_CONFLICT &&
                code == "LIVE_RIDE_DISABLED"
            val isCollision = err is LiveShareHttpException &&
                err.statusCode == LiveShareManager.HTTP_CONFLICT &&
                code in setOf("TOKEN_IN_USE", "CODE_IN_USE", "ID_IN_USE")
            val shouldSameMaterialRetry = err !is LiveShareHttpException &&
                err !is GroupSignedOutException &&
                err !is RideEndedBeforeShareException
            when {
                isLiveRideDisabled -> {
                    // TASK-468 E1: relay has Live ride switched off -> fall back once to a plain
                    // watch-only live share (no liveRide body, no error toast).
                    result = liveShareManager.startSession(
                        durationMinutes = clampedDuration,
                        username = username,
                        stopOnRideEnd = true,
                        watcherUids = watcherUids,
                        isLiveSharePrimary = isLiveSharePrimary,
                        sharedWatcherNames = sharedWatcherNames,
                        notifyWatchersOnEnd = notifyWatchersOnEnd,
                        liveRide = null,
                        rideEndMark = rideEndMark,
                    )
                }
                isCollision -> {
                    // Generate fresh token/code material on a rare code/token collision.
                    attempt = buildAttempt(activity, groupName, username, photoUrl, uid)
                    result = liveShareManager.startSession(
                        durationMinutes = clampedDuration,
                        username = username,
                        stopOnRideEnd = true,
                        watcherUids = watcherUids,
                        isLiveSharePrimary = isLiveSharePrimary,
                        sharedWatcherNames = sharedWatcherNames,
                        notifyWatchersOnEnd = notifyWatchersOnEnd,
                        liveRide = attempt.request,
                        rideEndMark = rideEndMark,
                    )
                }
                shouldSameMaterialRetry -> {
                    // Retry with the exact same encrypted material so the server resumes idempotently.
                    result = liveShareManager.startSession(
                        durationMinutes = clampedDuration,
                        username = username,
                        stopOnRideEnd = true,
                        watcherUids = watcherUids,
                        isLiveSharePrimary = isLiveSharePrimary,
                        sharedWatcherNames = sharedWatcherNames,
                        notifyWatchersOnEnd = notifyWatchersOnEnd,
                        liveRide = attempt.request,
                        rideEndMark = rideEndMark,
                    )
                }
            }
        }

        val liveState = result.getOrElse { return Result.failure(it) }
        val sessionId = liveState.sessionId
            ?: return Result.failure(IllegalStateException("Missing live session ID"))
        val expiresAtMillis = liveState.expiresAt?.toEpochMilli()
            ?: (System.currentTimeMillis() + clampedDuration * 60_000L)
        val groupId = liveState.pairedGroupId
        if (groupId == null) {
            // TASK-468 E1: either LIVE_RIDE_DISABLED fell back to a plain start, or a pre-TASK-467
            // relay ignored `liveRide` and returned a plain share. Keep it as watch-only.
            return Result.success(
                LiveRideBackend.StartedLiveRide(
                    sessionId = sessionId,
                    groupId = null,
                    shareLink = LiveRideLink.buildShareUrl(sessionId = sessionId, inviteToken = null),
                    joinCode = null,
                    expiresAtMillis = expiresAtMillis,
                    notifiedWatchersCount = liveState.notifiedWatchersCount,
                    sharedWatcherNames = sharedWatcherNames,
                ),
            )
        }
        val joinCode = liveState.pairedJoinCode ?: attempt.joinCode

        groupSessionManager.adoptPairedGroupSession(
            groupId = groupId,
            sessionId = sessionId,
            activityWireValue = activity.wireValue,
            token = attempt.token,
            joinCode = joinCode,
            groupName = groupName,
            displayName = username,
            photoUrl = photoUrl,
            expiresAtMillis = expiresAtMillis,
            maxMembers = 5,
            deferSync = true,
        )
        // The share can end between its start and the line above, and then nothing else would close this group.
        if (liveShareManager.state.value.sessionId != sessionId) {
            groupSessionManager.closeHostedLiveRide()
            return Result.failure(RideEndedBeforeShareException())
        }

        val baseLink = liveState.shareLink
            ?.substringBefore('#')
            ?.takeIf { it.isNotBlank() }
        val shareLink = if (baseLink != null && LiveRideLink.isValidToken(attempt.token)) {
            "$baseLink#${attempt.token}"
        } else {
            LiveRideLink.buildShareUrl(sessionId = sessionId, inviteToken = attempt.token)
        }

        return Result.success(
            LiveRideBackend.StartedLiveRide(
                sessionId = sessionId,
                groupId = groupId,
                shareLink = shareLink,
                joinCode = joinCode,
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
            !invite.inviteToken.isNullOrBlank() -> groupSessionManager.joinByToken(
                token = invite.inviteToken,
                displayName = displayName,
                photoUrl = photoUrl,
                expectedLiveSessionId = invite.sessionId,
            )
            !invite.joinCode.isNullOrBlank() -> groupSessionManager.joinByCode(
                rawCode = invite.joinCode,
                displayName = displayName,
                photoUrl = photoUrl,
                expectedLiveSessionId = invite.sessionId,
            )
            else -> Result.failure(IllegalArgumentException("Invite link cannot join without a token or code."))
        }
        val groupState = joinResult.getOrElse { return Result.failure(it) }
        val groupId = groupState.groupId
            ?: return Result.failure(IllegalStateException("Missing joined group ID"))
        val token = invite.inviteToken ?: groupState.inviteToken
        val effectiveSessionId = invite.sessionId ?: groupState.liveSessionId
        val shareLink = if (!effectiveSessionId.isNullOrBlank()) {
            LiveRideLink.buildShareUrl(effectiveSessionId, token)
        } else if (!token.isNullOrBlank()) {
            "${AppConfig.LIVE_SHARE_BASE_URL}${AppConfig.GROUP_INVITE_LINK_PREFIX}$token"
        } else {
            AppConfig.LIVE_SHARE_BASE_URL
        }
        return Result.success(
            LiveRideBackend.JoinedLiveRide(
                sessionId = effectiveSessionId,
                groupId = groupId,
                shareLink = shareLink,
                joinCode = groupState.joinCode,
                expiresAtMillis = groupState.expiresAtMillis,
            ),
        )
    }

    override suspend fun stopHostSession(reason: String, stopKind: LiveShareStopKind): Result<Unit> {
        val activeState = liveShareManager.state.value
        val activeSessionId = activeState.sessionId
        val group = groupSessionManager.state.value
        val stored = if (activeState.status == LiveShareStatus.ACTIVE || activeState.status == LiveShareStatus.ERROR) {
            liveShareManager.storeStop(reason = reason, stopKind = stopKind)
        } else {
            null
        }
        // /api/track/<id>/stop atomically deletes paired group keys on the server; clear locally
        // instead of issuing a second /api/group/state call that would race or 404. Before the
        // network: until it is closed this phone keeps sending its position to the group.
        val closed = groupSessionManager.closeHostedLiveRide(reason = "leader_ended")
        val shareStop = when {
            stored != null -> liveShareManager.deliverStop(stored)
            activeSessionId != null && liveShareManager.hasPendingStop(activeSessionId) ->
                liveShareManager.retryPendingStops()
            else -> Result.success(Unit)
        }
        // A group with no Live ride behind it, as before. Not if a new one has started meanwhile.
        if (!closed && groupSessionManager.state.value.groupId == group.groupId) {
            groupSessionManager.clearPairedSessionLocally(reason = "leader_ended")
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
    private val backend: LiveRideBackend = PairedLiveRideBackend(liveShareManager, groupSessionManager),
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val liveShareStateFlow: StateFlow<LiveShareState> = liveShareManager.state,
    private val groupStateFlow: StateFlow<GroupSessionState> = groupSessionManager.state,
    private val groupEndNoticeFlow: StateFlow<GroupEndNotice?> = groupSessionManager.endNotice,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val leaveReporter: (LiveRideLeaveReason, Int?, Int?) -> Unit = { reason, riders, watchers ->
        AnalyticsManager.trackLiveRideLeft(reason, riders, watchers)
    },
) {
    private data class PendingHostLeave(
        val reason: LiveRideLeaveReason,
        val ridersCount: Int?,
        val watchersCount: Int?,
    )

    private val localState = MutableStateFlow(LiveRideState())
    private val _state = MutableStateFlow(LiveRideState())
    val state: StateFlow<LiveRideState> = _state.asStateFlow()
    private val leaveSyncLock = Any()
    private val pendingHostLeaves = LinkedHashMap<String, PendingHostLeave>()
    private val acknowledgedStopIds = LinkedHashSet<String>()

    init {
        liveShareManager.addStopAckListener { ackSessionId ->
            val pending = synchronized(leaveSyncLock) {
                acknowledgedStopIds.add(ackSessionId)
                if (acknowledgedStopIds.size > 32) {
                    val oldest = acknowledgedStopIds.firstOrNull()
                    if (oldest != null) acknowledgedStopIds.remove(oldest)
                }
                pendingHostLeaves.remove(ackSessionId)
            }
            if (pending != null) {
                leaveReporter(pending.reason, pending.ridersCount, pending.watchersCount)
            }
        }
        scope.launch {
            combine(
                localState,
                liveShareStateFlow,
                groupStateFlow,
                groupEndNoticeFlow,
            ) { local, liveShare, group, endNotice ->
                RelaySnapshot(local, liveShare, group, endNotice)
            }.collect { snap ->
                if (backend.tracksLocalRelays &&
                    snap.local.role == LiveRideRole.HOST &&
                    snap.local.status == LiveRideStatus.ACTIVE &&
                    snap.liveShare.status == LiveShareStatus.ACTIVE &&
                    (snap.local.sessionId == null || snap.liveShare.sessionId == snap.local.sessionId)
                ) {
                    snap.liveShare.liveRideSyncRiders?.let { shouldSync ->
                        groupSessionManager.setDemandSyncEnabled(shouldSync)
                    }
                }
                val merged = mergeState(snap.local, snap.liveShare, snap.group, snap.endNotice)
                if (backend.tracksLocalRelays &&
                    snap.local.role != LiveRideRole.NONE &&
                    snap.local.status == LiveRideStatus.ACTIVE &&
                    merged.status == LiveRideStatus.IDLE
                ) {
                    if (snap.local.role == LiveRideRole.HOST && snap.group.isActive) {
                        groupSessionManager.clearPairedSessionLocally(reason = "relay_ended")
                    }
                    if (localState.compareAndSet(snap.local, LiveRideState())) {
                        val reason = resolveRelayLeaveReason(snap.local, snap.liveShare, snap.endNotice)
                        reportOrDeferHostLeave(
                            sessionId = snap.local.sessionId,
                            role = snap.local.role,
                            reason = reason,
                            ridersCount = snap.local.ridersCount,
                            watchersCount = snap.local.watchersCount,
                        )
                    }
                } else if (backend.tracksLocalRelays &&
                    snap.local.role == LiveRideRole.NONE &&
                    _state.value.status == LiveRideStatus.ACTIVE &&
                    merged.status == LiveRideStatus.IDLE
                ) {
                    // Restored session ended: reset local allowsJoining back to default true for the next ride.
                    localState.compareAndSet(snap.local, LiveRideState())
                }
                if (backend.tracksLocalRelays && snap.local.role == LiveRideRole.NONE) {
                    closeHostedGroupWithoutShare()
                }
                _state.value = merged
            }
        }
    }

    /**
     * A group hosted here lives only as long as its share. After a restart nothing else says so: the
     * local role is [LiveRideRole.NONE], so the group would outlive the ride it was made for
     * (SCOPE 1.9.9 E1). Same rule as iOS `GroupRideManager.keepsRestoredGroup`.
     */
    fun closeHostedGroupWithoutShare() {
        val group = groupSessionManager.state.value
        if (!group.isHostedLiveRide) return
        val share = liveShareManager.state.value
        val shareIsRunning = share.status == LiveShareStatus.STARTING ||
            (share.sessionId == group.liveSessionId &&
                (share.status == LiveShareStatus.ACTIVE || share.status == LiveShareStatus.ERROR))
        if (!shareIsRunning) groupSessionManager.closeHostedLiveRide(reason = "relay_ended")
    }

    /**
     * The ride on this phone has ended, so the Live ride it hosts ends here and now: the stop is
     * stored, then the share and its group are closed. No network and nothing to wait for, so it
     * runs before the ride is saved and before any notice is chosen (SCOPE 1.9.9 E1).
     *
     * A group this phone joined, or one with no Live ride behind it, is left alone.
     *
     * @return the stop to send with [LiveShareManager.deliverStop] once the ride is saved, or null
     *   when nothing was being shared.
     */
    internal fun closeForRideEnd(
        reason: String,
        stopKind: LiveShareStopKind,
        distanceKm: Double? = null,
        notifyWatchersOnEndOverride: Boolean? = null,
    ): LiveShareManager.StoredStop? {
        // Worked out here, not read from [state]: that follows the relays a moment late.
        val group = groupStateFlow.value
        val current = mergeState(localState.value, liveShareStateFlow.value, group, groupEndNoticeFlow.value)
        val hosting = current.isActive && current.role == LiveRideRole.HOST &&
            (group.isHostedLiveRide || !group.isActive)
        if (hosting) {
            // Reported when the server confirms the stop, as a rider's own stop is.
            val sessionId = current.sessionId
            if (!sessionId.isNullOrBlank()) {
                synchronized(leaveSyncLock) {
                    pendingHostLeaves[sessionId] = PendingHostLeave(
                        reason = LiveRideLeaveReason.RIDER_STOPPED,
                        ridersCount = current.ridersCount,
                        watchersCount = current.watchersCount,
                    )
                }
            }
            // Before the share: otherwise the collector above reads this as the host ending remotely.
            localState.value = LiveRideState()
        }
        val stored = liveShareManager.closeForRideEnd(
            reason = reason,
            stopKind = stopKind,
            distanceKm = distanceKm,
            notifyWatchersOnEndOverride = notifyWatchersOnEndOverride,
        )
        groupSessionManager.closeHostedLiveRide(reason = "leader_ended")
        if (hosting) updateLocalState(localState.value)
        return stored
    }

    private fun reportOrDeferHostLeave(
        sessionId: String?,
        role: LiveRideRole,
        reason: LiveRideLeaveReason,
        ridersCount: Int?,
        watchersCount: Int?,
    ) {
        if (!backend.tracksLocalRelays || role != LiveRideRole.HOST || sessionId.isNullOrBlank()) {
            leaveReporter(reason, ridersCount, watchersCount)
            return
        }
        val shouldEmitNow = synchronized(leaveSyncLock) {
            if (acknowledgedStopIds.contains(sessionId) || !liveShareManager.hasPendingStop(sessionId)) {
                pendingHostLeaves.remove(sessionId)
                true
            } else {
                pendingHostLeaves[sessionId] = PendingHostLeave(reason, ridersCount, watchersCount)
                false
            }
        }
        if (shouldEmitNow) {
            leaveReporter(reason, ridersCount, watchersCount)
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
        val hostRelayStopped = local.role == LiveRideRole.HOST && (
            liveShare.pairedRelayGone ||
                liveShare.status == LiveShareStatus.EXPIRED ||
                (liveShare.status == LiveShareStatus.IDLE && local.sessionId != null)
            )
        val hostExpired = local.role == LiveRideRole.HOST && (
            hostRelayStopped ||
                (local.groupId != null && group.status == GroupSessionStatus.ENDED && endNotice?.reason == GroupEndReason.EXPIRED) ||
                (local.expiresAtMillis in 1..now)
            )
        val hasActiveHost = local.role == LiveRideRole.HOST &&
            !hostExpired &&
            (liveShare.status == LiveShareStatus.ACTIVE || (group.isActive && !hostRelayStopped))
        val joinExpired = local.role == LiveRideRole.JOINED_RIDER && (local.expiresAtMillis in 1..now)
        val hasActiveJoin = local.role == LiveRideRole.JOINED_RIDER && !joinExpired && group.isActive

        return when {
            hasActiveHost -> {
                val syncRidersActive = liveShare.liveRideSyncRiders ?: local.syncRiders
                val hostRidersCount = when {
                    liveShare.liveRideSyncRiders == false -> 1
                    syncRidersActive && group.isActive -> maxOf(group.roster.size, liveShare.liveRideRiders ?: 1)
                    liveShare.liveRideRiders != null -> liveShare.liveRideRiders
                    group.isActive -> group.roster.size.coerceAtLeast(1)
                    else -> local.ridersCount ?: 1
                }
                local.copy(
                    status = LiveRideStatus.ACTIVE,
                    groupId = group.groupId ?: local.groupId,
                    ridersCount = hostRidersCount,
                    watchersCount = if (liveShare.status == LiveShareStatus.ACTIVE) liveShare.activeViewers else local.watchersCount,
                    expiresAtMillis = group.expiresAtMillis.takeIf { it > 0L } ?: local.expiresAtMillis,
                    notifiedWatchersCount = if (liveShare.status == LiveShareStatus.ACTIVE) liveShare.notifiedWatchersCount else local.notifiedWatchersCount,
                    syncRiders = syncRidersActive,
                )
            }
            hasActiveJoin -> local.copy(
                status = LiveRideStatus.ACTIVE,
                groupId = group.groupId ?: local.groupId,
                ridersCount = group.roster.size.coerceAtLeast(1),
                expiresAtMillis = group.expiresAtMillis.takeIf { it > 0L } ?: local.expiresAtMillis,
                syncRiders = true,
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
                !liveShare.pairedRelayGone &&
                !(group.expiresAtMillis in 1..now) -> {
                // Restored group session after process death or legacy active group.
                val restoredSessionId = liveShare.sessionId ?: group.liveSessionId
                val restoredActivity = group.liveActivity?.let { LiveRideActivity.fromWire(it) } ?: local.activity
                val syncRidersActive = if (group.isLeader && liveShare.status == LiveShareStatus.ACTIVE) {
                    liveShare.liveRideSyncRiders ?: (group.roster.size > 1)
                } else {
                    group.roster.size > 1 || !group.isLeader
                }
                val restoredRidersCount = if (group.isLeader && liveShare.status == LiveShareStatus.ACTIVE) {
                    when {
                        liveShare.liveRideSyncRiders == false -> 1
                        syncRidersActive -> maxOf(group.roster.size, liveShare.liveRideRiders ?: 1)
                        liveShare.liveRideRiders != null -> liveShare.liveRideRiders
                        else -> group.roster.size.coerceAtLeast(1)
                    }
                } else {
                    group.roster.size.coerceAtLeast(1)
                }
                val restoredBaseLink = liveShare.shareLink
                    ?.substringBefore('#')
                    ?.takeIf { it.isNotBlank() }
                val restoredShareLink = when {
                    restoredBaseLink != null && !group.inviteToken.isNullOrBlank() && LiveRideLink.isValidToken(group.inviteToken) ->
                        "$restoredBaseLink#${group.inviteToken}"
                    restoredSessionId != null -> LiveRideLink.buildShareUrl(restoredSessionId, group.inviteToken)
                    else -> group.inviteToken?.let { "${AppConfig.LIVE_SHARE_BASE_URL}${AppConfig.GROUP_INVITE_LINK_PREFIX}$it" }
                }
                val restoredAllowsJoining = when {
                    !group.isLeader -> local.allowsJoining
                    liveShare.status == LiveShareStatus.ACTIVE -> liveShare.allowsJoining
                    else -> false // fail-closed watch-only if liveShare relay state is absent on restore
                }
                LiveRideState(
                    status = LiveRideStatus.ACTIVE,
                    role = if (group.isLeader) LiveRideRole.HOST else LiveRideRole.JOINED_RIDER,
                    sessionId = restoredSessionId,
                    groupId = group.groupId,
                    activity = restoredActivity,
                    shareLink = restoredShareLink,
                    joinCode = group.joinCode,
                    ridersCount = restoredRidersCount,
                    watchersCount = if (liveShare.status == LiveShareStatus.ACTIVE) liveShare.activeViewers else null,
                    expiresAtMillis = group.expiresAtMillis,
                    notifiedWatchersCount = if (liveShare.status == LiveShareStatus.ACTIVE) liveShare.notifiedWatchersCount else local.notifiedWatchersCount,
                    syncRiders = syncRidersActive,
                    allowsJoining = restoredAllowsJoining,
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
        val allowsJoining = localState.value.allowsJoining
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
                    allowsJoining = allowsJoining,
                )
                liveShareManager.setAllowsJoining(allowsJoining)
                updateLocalState(activeState)
                AnalyticsManager.trackLiveRideStarted(source)
                Result.success(activeState)
            },
            onFailure = { error ->
                // The rider ended the ride before it was shared: that is not an error to show.
                val status = if (error is RideEndedBeforeShareException) LiveRideStatus.IDLE else LiveRideStatus.ERROR
                updateLocalState(LiveRideState(status = status, allowsJoining = allowsJoining))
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
            return if (backend.tracksLocalRelays && liveShareManager.pendingStopSessionIds().isNotEmpty()) {
                liveShareManager.retryPendingStops()
            } else {
                Result.success(Unit)
            }
        }
        val riders = current.ridersCount
        val watchers = current.watchersCount
        val role = current.role
        val sessionId = current.sessionId
        // [closeForRideEnd] has this one: it is closed here, and its stop goes out after the ride is saved.
        if (role == LiveRideRole.HOST && synchronized(leaveSyncLock) { pendingHostLeaves.containsKey(sessionId) }) {
            return Result.success(Unit)
        }
        updateLocalState(LiveRideState())
        val result = when (role) {
            LiveRideRole.HOST -> backend.stopHostSession(
                reason = "Live ride stopped ($reason)",
                stopKind = stopKind,
            )
            LiveRideRole.JOINED_RIDER -> backend.leaveJoinedSession()
            LiveRideRole.NONE -> Result.success(Unit)
        }
        if (result.isSuccess) {
            synchronized(leaveSyncLock) {
                if (!sessionId.isNullOrBlank()) {
                    acknowledgedStopIds.add(sessionId)
                    pendingHostLeaves.remove(sessionId)
                }
            }
            leaveReporter(reason, riders, watchers)
        } else if (role == LiveRideRole.HOST && !sessionId.isNullOrBlank() && liveShareManager.hasPendingStop(sessionId)) {
            synchronized(leaveSyncLock) {
                if (!acknowledgedStopIds.contains(sessionId)) {
                    pendingHostLeaves[sessionId] = PendingHostLeave(reason, riders, watchers)
                }
            }
        }
        return result
    }

    suspend fun retryPendingStops(): Result<Unit> = liveShareManager.retryPendingStops()

    /** Updates whether trusted watchers are notified when the active live ride stops. */
    fun setNotifyWatchersOnEnd(enabled: Boolean) = liveShareManager.setNotifyWatchersOnEnd(enabled)

    /** Keeps the client-only "Let friends join" toggle for the current session; resets on new ride or stop. */
    fun setAllowsJoining(enabled: Boolean) {
        liveShareManager.setAllowsJoining(enabled)
        val current = localState.value
        if (current.allowsJoining != enabled) {
            updateLocalState(current.copy(allowsJoining = enabled))
        }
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
