package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.data.crypto.GroupCrypto
import `in`.shvms.trackme.data.local.GroupSessionStore
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.domain.live.LiveRideLeaveReason
import `in`.shvms.trackme.domain.live.LiveRideLink
import `in`.shvms.trackme.domain.live.LiveRideStartSource
import `in`.shvms.trackme.ui.localization.getAppStrings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class LiveRideManagerTest {

    private class FakeBackend : LiveRideBackend {
        var lastStartedDuration: Int? = null
        var stopHostCalls = 0
        var leaveJoinedCalls = 0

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
            lastStartedDuration = durationMinutes
            return Result.success(
                LiveRideBackend.StartedLiveRide(
                    sessionId = "sess_host_1",
                    groupId = "grp_host_1",
                    shareLink = "https://trackme.shvms.in/live/sess_host_1#AbCdEfGhIjKlMnOpQrStUv",
                    joinCode = "ABCDEF",
                    expiresAtMillis = 1_900_000_000_000L,
                    notifiedWatchersCount = watcherUids.size,
                    sharedWatcherNames = sharedWatcherNames,
                ),
            )
        }

        override suspend fun joinSession(
            invite: LiveRideDeepLink,
            displayName: String?,
            photoUrl: String?,
        ): Result<LiveRideBackend.JoinedLiveRide> {
            return Result.success(
                LiveRideBackend.JoinedLiveRide(
                    sessionId = invite.sessionId,
                    groupId = "grp_joined_1",
                    shareLink = "https://trackme.shvms.in/live/${invite.sessionId}#${invite.inviteToken}",
                    joinCode = invite.joinCode,
                    expiresAtMillis = 1_900_000_000_000L,
                ),
            )
        }

        override suspend fun stopHostSession(reason: String, stopKind: LiveShareStopKind): Result<Unit> {
            stopHostCalls++
            return Result.success(Unit)
        }

        override suspend fun leaveJoinedSession(): Result<Unit> {
            leaveJoinedCalls++
            return Result.success(Unit)
        }
    }

    private class RelayBackedFakeBackend(
        private val liveShareState: MutableStateFlow<LiveShareState>,
        private val groupState: MutableStateFlow<GroupSessionState>,
        private val groupEndNotice: MutableStateFlow<GroupEndNotice?>,
        private val nowMillis: () -> Long,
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
            val expiresAt = nowMillis() + durationMinutes * 60_000L
            liveShareState.value = LiveShareState(
                status = LiveShareStatus.ACTIVE,
                sessionId = "sess_relay_1",
                shareLink = "https://trackme.shvms.in/live/sess_relay_1",
            )
            groupState.value = GroupSessionState(
                status = GroupSessionStatus.LIVE,
                groupId = "grp_relay_1",
                isLeader = true,
                expiresAtMillis = expiresAt,
                roster = listOf(GroupWire.RosterEntry("host", "Alex", "AL", null)),
            )
            groupEndNotice.value = null
            return Result.success(
                LiveRideBackend.StartedLiveRide(
                    sessionId = "sess_relay_1",
                    groupId = "grp_relay_1",
                    shareLink = "https://trackme.shvms.in/live/sess_relay_1#AbCdEfGhIjKlMnOpQrStUv",
                    joinCode = "ABCDEF",
                    expiresAtMillis = expiresAt,
                    notifiedWatchersCount = 0,
                    sharedWatcherNames = emptyList(),
                ),
            )
        }

        override suspend fun joinSession(
            invite: LiveRideDeepLink,
            displayName: String?,
            photoUrl: String?,
        ): Result<LiveRideBackend.JoinedLiveRide> {
            val expiresAt = nowMillis() + 240 * 60_000L
            groupState.value = GroupSessionState(
                status = GroupSessionStatus.LIVE,
                groupId = "grp_relay_join",
                isLeader = false,
                expiresAtMillis = expiresAt,
                roster = listOf(
                    GroupWire.RosterEntry("host", "Alex", "AL", null),
                    GroupWire.RosterEntry("me", "Sam", "SA", null),
                ),
            )
            groupEndNotice.value = null
            return Result.success(
                LiveRideBackend.JoinedLiveRide(
                    sessionId = invite.sessionId,
                    groupId = "grp_relay_join",
                    shareLink = "https://trackme.shvms.in/live/${invite.sessionId}#${invite.inviteToken}",
                    joinCode = invite.joinCode,
                    expiresAtMillis = expiresAt,
                ),
            )
        }

        override suspend fun stopHostSession(reason: String, stopKind: LiveShareStopKind): Result<Unit> {
            liveShareState.value = LiveShareState(status = LiveShareStatus.IDLE)
            groupState.value = GroupSessionState(status = GroupSessionStatus.ENDED)
            return Result.success(Unit)
        }

        override suspend fun leaveJoinedSession(): Result<Unit> {
            groupState.value = GroupSessionState(status = GroupSessionStatus.ENDED)
            return Result.success(Unit)
        }
    }

    private fun createManager(backend: FakeBackend): LiveRideManager {
        val context = RuntimeEnvironment.getApplication()
        val liveShareManager = LiveShareManager(
            baseUrl = "https://example.invalid",
            tokenProvider = { "token" },
        )
        val groupStore = GroupSessionStore(context)
        val groupManager = GroupSessionManager(groupStore)
        return LiveRideManager(
            liveShareManager = liveShareManager,
            groupSessionManager = groupManager,
            backend = backend,
        )
    }

    @Test
    fun `startAsHost sets active host state and stopOrLeave invokes stopHostSession`() = runBlocking {
        val backend = FakeBackend()
        val manager = createManager(backend)

        val res = manager.startAsHost(
            activity = LiveRideActivity.WALK,
            durationMinutes = 120,
            source = LiveRideStartSource.START_SHEET,
            username = "Alex",
            photoUrl = null,
        )
        assertTrue(res.isSuccess)
        val state = res.getOrThrow()
        assertEquals(LiveRideRole.HOST, state.role)
        assertEquals(LiveRideActivity.WALK, state.activity)
        assertEquals("sess_host_1", state.sessionId)
        assertEquals(1, state.ridersCount)
        assertEquals(0, state.watchersCount)

        manager.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED)
        assertEquals(1, backend.stopHostCalls)
        assertEquals(0, backend.leaveJoinedCalls)
        assertFalse(manager.state.value.isActive)
    }

    @Test
    fun `joinFromInvite sets joined rider state and stopOrLeave only leaves group`() = runBlocking {
        val backend = FakeBackend()
        val manager = createManager(backend)

        val invite = LiveRideDeepLink(
            sessionId = "sess_host_2",
            inviteToken = "AbCdEfGhIjKlMnOpQrStUv",
        )
        val res = manager.joinFromInvite(
            invite = invite,
            activity = LiveRideActivity.RUN,
            displayName = "Sam",
            photoUrl = null,
            watchersCount = 4,
        )
        assertTrue(res.isSuccess)
        val state = res.getOrThrow()
        assertEquals(LiveRideRole.JOINED_RIDER, state.role)
        assertEquals(LiveRideActivity.RUN, state.activity)
        assertEquals(4, state.watchersCount)

        manager.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED)
        assertEquals(0, backend.stopHostCalls)
        assertEquals(1, backend.leaveJoinedCalls)
        assertFalse(manager.state.value.isActive)
    }

    @Test
    fun `viewer repository parses optional liveRide metadata and preserves null unknowns`() {
        val payloadWithCounts = """
            {
              "sessionId": "s_1",
              "username": "Alex",
              "status": "active",
              "path": [],
              "liveRide": {
                "activity": "walk",
                "riders": 2,
                "watchers": 3
              }
            }
        """.trimIndent()
        val snap1 = LiveSessionViewerRepository.parseSnapshot("s_1", payloadWithCounts)
        assertEquals(LiveRideActivity.WALK, snap1?.liveRide?.activity)
        assertEquals(2, snap1?.liveRide?.counts?.riders)
        assertEquals(3, snap1?.liveRide?.counts?.watchers)

        val payloadWithoutLiveRide = """
            {
              "sessionId": "s_2",
              "username": "Sam",
              "status": "active",
              "path": []
            }
        """.trimIndent()
        val snap2 = LiveSessionViewerRepository.parseSnapshot("s_2", payloadWithoutLiveRide)
        assertNull(snap2?.liveRide)
    }

    @Test
    fun `host ends group so joiner state goes idle with host_ended`() = runBlocking {
        var now = 1_000_000L
        val liveShareState = MutableStateFlow(LiveShareState())
        val groupState = MutableStateFlow(GroupSessionState())
        val groupEndNotice = MutableStateFlow<GroupEndNotice?>(null)
        val reportedLeaves = mutableListOf<Triple<LiveRideLeaveReason, Int?, Int?>>()
        val context = RuntimeEnvironment.getApplication()
        val manager = LiveRideManager(
            liveShareManager = LiveShareManager("https://example.invalid", tokenProvider = { "token" }),
            groupSessionManager = GroupSessionManager(GroupSessionStore(context)),
            backend = RelayBackedFakeBackend(liveShareState, groupState, groupEndNotice) { now },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            liveShareStateFlow = liveShareState,
            groupStateFlow = groupState,
            groupEndNoticeFlow = groupEndNotice,
            clockMillis = { now },
            leaveReporter = { reason, riders, watchers ->
                reportedLeaves += Triple(reason, riders, watchers)
            },
        )

        val joinRes = manager.joinFromInvite(
            invite = LiveRideDeepLink(sessionId = "sess_host_3", inviteToken = "AbCdEfGhIjKlMnOpQrStUv"),
            activity = LiveRideActivity.WALK,
            displayName = "Sam",
            photoUrl = null,
            watchersCount = 2,
        )
        assertTrue(joinRes.isSuccess)
        assertTrue(manager.state.value.isActive)
        assertEquals(2, manager.state.value.ridersCount)

        // Relay ends the group because the host stopped.
        groupEndNotice.value = GroupEndNotice(GroupEndReason.ENDED, rideStillRecording = true)
        groupState.value = groupState.value.copy(status = GroupSessionStatus.ENDED, positions = emptyList())

        assertFalse(manager.state.value.isActive)
        assertEquals(LiveRideStatus.IDLE, manager.state.value.status)
        assertEquals(LiveRideRole.NONE, manager.state.value.role)
        assertEquals(listOf(Triple(LiveRideLeaveReason.HOST_ENDED, 2, 2)), reportedLeaves)
    }

    @Test
    fun `expiry moves both host and joiner sessions to idle with expired reason`() = runBlocking {
        var now = 2_000_000L
        val liveShareState = MutableStateFlow(LiveShareState())
        val groupState = MutableStateFlow(GroupSessionState())
        val groupEndNotice = MutableStateFlow<GroupEndNotice?>(null)
        val reportedLeaves = mutableListOf<LiveRideLeaveReason>()
        val context = RuntimeEnvironment.getApplication()
        val manager = LiveRideManager(
            liveShareManager = LiveShareManager("https://example.invalid", tokenProvider = { "token" }),
            groupSessionManager = GroupSessionManager(GroupSessionStore(context)),
            backend = RelayBackedFakeBackend(liveShareState, groupState, groupEndNotice) { now },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            liveShareStateFlow = liveShareState,
            groupStateFlow = groupState,
            groupEndNoticeFlow = groupEndNotice,
            clockMillis = { now },
            leaveReporter = { reason, _, _ -> reportedLeaves += reason },
        )

        // 1. Host hits the 240-minute expiry on the relay.
        assertTrue(
            manager.startAsHost(
                activity = LiveRideActivity.CYCLE,
                durationMinutes = 240,
                source = LiveRideStartSource.START_SHEET,
                username = "Alex",
                photoUrl = null,
            ).isSuccess,
        )
        assertTrue(manager.state.value.isActive)

        now += 240 * 60_000L + 1_000L
        liveShareState.value = liveShareState.value.copy(status = LiveShareStatus.EXPIRED)
        groupEndNotice.value = GroupEndNotice(GroupEndReason.EXPIRED, rideStillRecording = true)
        groupState.value = groupState.value.copy(status = GroupSessionStatus.ENDED)

        assertFalse(manager.state.value.isActive)
        assertEquals(LiveRideStatus.IDLE, manager.state.value.status)

        // 2. Joined rider also moves to IDLE with EXPIRED when group expires.
        assertTrue(
            manager.joinFromInvite(
                invite = LiveRideDeepLink(sessionId = "sess_host_4", inviteToken = "AbCdEfGhIjKlMnOpQrStUv"),
                activity = LiveRideActivity.RUN,
                displayName = "Sam",
                photoUrl = null,
            ).isSuccess,
        )
        assertTrue(manager.state.value.isActive)

        groupEndNotice.value = GroupEndNotice(GroupEndReason.EXPIRED, rideStillRecording = true)
        groupState.value = groupState.value.copy(status = GroupSessionStatus.ENDED)

        assertFalse(manager.state.value.isActive)
        assertEquals(LiveRideStatus.IDLE, manager.state.value.status)
        assertEquals(listOf(LiveRideLeaveReason.EXPIRED, LiveRideLeaveReason.EXPIRED), reportedLeaves)
    }

    @Test
    fun `formatLiveRideErrorMessage maps auth rate limit and unknown errors to localized strings`() {
        val en = getAppStrings("en")
        assertEquals(
            en.liveShareAuthExpired,
            formatLiveRideErrorMessage(LiveShareHttpException(401), en.liveRideStartFailed, en),
        )
        assertEquals(
            en.liveShareAuthRequired,
            formatLiveRideErrorMessage(GroupSignedOutException(), en.liveRideJoinFailed, en),
        )
        assertEquals(
            en.groupJoinRateLimited,
            formatLiveRideErrorMessage(GroupHttpException(429, "JOIN_RATE_LIMITED"), en.liveRideJoinFailed, en),
        )
        assertEquals(
            en.liveRideJoinFailed,
            formatLiveRideErrorMessage(IllegalStateException("raw server details"), en.liveRideJoinFailed, en),
        )
    }

    @Test
    fun `paired backend starts single request defers sync until syncRiders true and stops cleanly on 410`() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val startPayloads = CopyOnWriteArrayList<JSONObject>()
        val stopPayloads = CopyOnWriteArrayList<JSONObject>()
        val locationReplies = java.util.concurrent.ConcurrentLinkedQueue(
            listOf(
                200 to """{"success":true,"activeViewers":0,"presenceKnown":true,"presenceObservedAt":1700000001000,"liveRide":{"riders":2,"syncRiders":true}}""",
                200 to """{"success":true,"activeViewers":0,"presenceKnown":true,"presenceObservedAt":1700000002000,"liveRide":{"riders":1,"syncRiders":false}}""",
                410 to """{"code":"LIVE_GROUP_GONE"}""",
            ),
        )
        var capturedTokenHash = ""
        var capturedMeta = ""
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            val path = exchange.requestURI.path
            requests.add(path)
            val bodyText = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            when (path) {
                "/api/track/start" -> {
                    val reqJson = JSONObject(bodyText)
                    startPayloads.add(reqJson)
                    val lr = reqJson.getJSONObject("liveRide")
                    capturedTokenHash = lr.getString("tokenHash")
                    capturedMeta = lr.getString("meta")
                    val resp = """{"sessionId":"sess-paired","groupId":"grp-paired","joinCode":"${lr.getString("joinCode")}","shareLink":"https://trackme.shvms.in/live/sess-paired","expiresAt":"$expiresAtIso","notifiedWatchersCount":1}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                "/api/track/sess-paired/location" -> {
                    val next = locationReplies.poll() ?: (200 to """{"success":true,"activeViewers":0}""")
                    val resp = next.second.toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(next.first, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                "/api/track/sess-paired/stop" -> {
                    stopPayloads.add(JSONObject(bodyText))
                    val resp = """{"success":true,"message":"Sharing stopped"}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                "/api/group/sync" -> {
                    val resp = """{"state":"LIVE","expiresAt":${System.currentTimeMillis() + 3600_000L},"rev":1,"maxMembers":5,"nextSyncInSec":30,"positions":{}}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                else -> {
                    val resp = """{"error":"unexpected path $path"}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(500, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val groupStore = GroupSessionStore(context).apply { clear() }
            val liveShareManager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "tok" })
            val groupSessionManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val backend = PairedLiveRideBackend(
                liveShareManager = liveShareManager,
                groupSessionManager = groupSessionManager,
                currentUidProvider = { "uid-host" },
            )
            val reportedLeaves = CopyOnWriteArrayList<LiveRideLeaveReason>()
            val manager = LiveRideManager(
                liveShareManager = liveShareManager,
                groupSessionManager = groupSessionManager,
                backend = backend,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                leaveReporter = { reason, _, _ -> reportedLeaves.add(reason) },
            )

            // 1. Start clamps duration to 240 and creates both relays in one request, no /group/create or /group/state.
            val started = manager.startAsHost(
                activity = LiveRideActivity.WALK,
                durationMinutes = 999,
                source = LiveRideStartSource.START_SHEET,
                username = "Alex",
                photoUrl = null,
                watcherUids = listOf("w1"),
                notifyWatchersOnEnd = true,
            )
            assertTrue(started.isSuccess)
            val state = started.getOrThrow()
            assertEquals("sess-paired", state.sessionId)
            assertEquals("grp-paired", state.groupId)
            assertTrue(state.shareLink!!.startsWith("https://trackme.shvms.in/live/sess-paired#"))
            val fragmentToken = state.shareLink!!.substringAfter('#')
            assertEquals(capturedTokenHash, GroupCrypto.groupTokenHash(fragmentToken))
            assertTrue(capturedMeta.isNotBlank())
            assertEquals(240, startPayloads.single().getInt("durationMinutes"))
            assertFalse(requests.any { it.startsWith("/api/group/create") || it.startsWith("/api/group/state") })
            assertFalse("No solo group sync polling before second rider joins", requests.contains("/api/group/sync"))
            assertNotNull(groupStore.load())

            // 2. Second rider joins -> syncRiders=true starts group sync and updates ridersCount.
            assertTrue(liveShareManager.pushLocation(12.97, 77.59, 80, 10f, 90f).isSuccess)
            assertEquals(2, manager.state.value.ridersCount)
            assertTrue(manager.state.value.syncRiders)
            val waitDeadline = System.currentTimeMillis() + 2_000L
            while (!requests.contains("/api/group/sync") && System.currentTimeMillis() < waitDeadline) {
                kotlinx.coroutines.delay(25L)
            }
            assertTrue(requests.contains("/api/group/sync"))

            // 3. Final guest leaves -> syncRiders=false suspends sync while retaining invite/group.
            assertTrue(liveShareManager.pushLocation(12.97, 77.59, 80, 10f, 90f).isSuccess)
            assertEquals(1, manager.state.value.ridersCount)
            assertFalse(manager.state.value.syncRiders)
            assertTrue(groupSessionManager.state.value.isActive)

            // 4. 410 LIVE_GROUP_GONE -> calls /stop (without notifying watchers), clears local group, emits leave.
            val goneRes = liveShareManager.pushLocation(12.97, 77.59, 80, 10f, 90f)
            assertTrue(goneRes.isFailure)
            assertEquals(1, stopPayloads.size)
            assertFalse(stopPayloads.single().getBoolean("notifyWatchersOnEnd"))
            assertFalse(manager.state.value.isActive)
            assertFalse(groupSessionManager.state.value.isActive)
            assertNull(groupStore.load())
            assertFalse(requests.any { it.startsWith("/api/group/state") })
            assertEquals(listOf(LiveRideLeaveReason.HOST_ENDED), reportedLeaves.toList())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `join verifies liveSessionId match includes it for paired groups and omits it for standalone groups`() = runBlocking {
        val joinBodies = CopyOnWriteArrayList<JSONObject>()
        var resolvePayload = ""
        val groupToken = GroupCrypto.generateInviteToken()
        val key = GroupCrypto.deriveGroupKey(groupToken)
        val sealedMeta = GroupCrypto.seal(
            key,
            GroupWire.encodeMeta("Alex · cycle", "Alex"),
            GroupCrypto.Purpose.Meta,
        )
        val expiresAt = System.currentTimeMillis() + 3600_000L

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            val path = exchange.requestURI.path
            val bodyText = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            when (path) {
                "/api/group/resolve" -> {
                    val resp = resolvePayload.toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                "/api/group/join" -> {
                    joinBodies.add(JSONObject(bodyText))
                    val resp = """{"groupId":"grp-j","state":"LIVE","expiresAt":$expiresAt,"maxMembers":5,"syncIntervalSec":10,"memberCount":2,"rev":2,"rejoined":false,"meta":"$sealedMeta"}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                "/api/group/sync" -> {
                    val resp = """{"state":"LIVE","expiresAt":$expiresAt,"rev":2,"maxMembers":5,"nextSyncInSec":30,"positions":{}}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                "/api/group/leave" -> {
                    val resp = """{"success":true}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, resp.size.toLong())
                    exchange.responseBody.use { it.write(resp) }
                }
                else -> exchange.sendResponseHeaders(404, 0)
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val groupStore = GroupSessionStore(context).apply { clear() }
            val liveShareManager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "tok" })
            val groupSessionManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-guest" },
            )
            val backend = PairedLiveRideBackend(
                liveShareManager = liveShareManager,
                groupSessionManager = groupSessionManager,
                currentUidProvider = { "uid-guest" },
            )

            // A. Mismatched liveSessionId rejects BEFORE POST /api/group/join
            resolvePayload = """{"groupId":"grp-j","state":"LIVE","memberCount":1,"maxMembers":5,"expiresAt":$expiresAt,"joinCode":"ABCDEF","liveSessionId":"other-sess"}"""
            val mismatch = backend.joinSession(
                invite = LiveRideDeepLink(sessionId = "expected-sess", inviteToken = groupToken),
                displayName = "Sam",
                photoUrl = null,
            )
            assertTrue(mismatch.isFailure)
            assertTrue(joinBodies.isEmpty())

            // B. Matching liveSessionId includes it in POST /api/group/join
            resolvePayload = """{"groupId":"grp-j","state":"LIVE","memberCount":1,"maxMembers":5,"expiresAt":$expiresAt,"joinCode":"ABCDEF","liveSessionId":"expected-sess"}"""
            val matched = backend.joinSession(
                invite = LiveRideDeepLink(sessionId = "expected-sess", inviteToken = groupToken),
                displayName = "Sam",
                photoUrl = null,
            )
            assertTrue(matched.isSuccess)
            assertEquals("expected-sess", joinBodies.last().getString("liveSessionId"))
            assertTrue(backend.leaveJoinedSession().isSuccess)

            // C. Legacy /g paired invite (no expected sessionId in link) discovers liveSessionId from resolve and includes it
            val legacyPaired = backend.joinSession(
                invite = LiveRideDeepLink(sessionId = null, inviteToken = groupToken, isLegacyGroupLink = true),
                displayName = "Sam",
                photoUrl = null,
            )
            assertTrue(legacyPaired.isSuccess)
            assertEquals("expected-sess", legacyPaired.getOrThrow().sessionId)
            assertEquals("expected-sess", joinBodies.last().getString("liveSessionId"))
            assertTrue(backend.leaveJoinedSession().isSuccess)

            // D. Standalone legacy /g invite OMITS liveSessionId completely from POST /api/group/join
            resolvePayload = """{"groupId":"grp-j","state":"LIVE","memberCount":1,"maxMembers":5,"expiresAt":$expiresAt,"joinCode":"ABCDEF"}"""
            val standalone = backend.joinSession(
                invite = LiveRideDeepLink(sessionId = null, inviteToken = groupToken, isLegacyGroupLink = true),
                displayName = "Sam",
                photoUrl = null,
            )
            assertTrue(standalone.isSuccess)
            assertNull(standalone.getOrThrow().sessionId)
            assertFalse(joinBodies.last().has("liveSessionId"))
            assertTrue(backend.leaveJoinedSession().isSuccess)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `paired start retries transiently with identical material and falls back to watch-only on LIVE_RIDE_DISABLED`() = runBlocking {
        var attempts = 0
        val seenHashes = CopyOnWriteArrayList<String>()
        val startBodies = CopyOnWriteArrayList<JSONObject>()
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            attempts++
            val req = JSONObject(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
            startBodies.add(req)
            val lr = req.optJSONObject("liveRide")
            if (lr != null) {
                seenHashes.add(lr.getString("tokenHash"))
            }
            when (attempts) {
                1 -> {
                    val err = """{"error":"temporary"}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(503, err.size.toLong())
                    exchange.responseBody.use { it.write(err) }
                }
                2 -> {
                    val ok = """{"sessionId":"sess-resumed","groupId":"grp-resumed","joinCode":"${lr!!.getString("joinCode")}","shareLink":"https://trackme.shvms.in/live/sess-resumed","expiresAt":"$expiresAtIso","resumed":true,"notifiedWatchersCount":0}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                3 -> {
                    val dis = """{"code":"LIVE_RIDE_DISABLED"}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(409, dis.size.toLong())
                    exchange.responseBody.use { it.write(dis) }
                }
                else -> {
                    val ok = """{"sessionId":"sess-watch-only","shareLink":"https://trackme.shvms.in/live/sess-watch-only","expiresAt":"$expiresAtIso","notifiedWatchersCount":1}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val groupStore = GroupSessionStore(context).apply { clear() }
            val liveShareManager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "tok" })
            val groupSessionManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val backend = PairedLiveRideBackend(
                liveShareManager = liveShareManager,
                groupSessionManager = groupSessionManager,
                currentUidProvider = { "uid-host" },
            )

            val resumed = backend.startHostSession(
                activity = LiveRideActivity.BIKE,
                durationMinutes = 60,
                username = "Alex",
                photoUrl = null,
                watcherUids = emptyList(),
                sharedWatcherNames = emptyList(),
                notifyWatchersOnEnd = true,
                isLiveSharePrimary = false,
            )
            assertTrue(resumed.isSuccess)
            assertEquals(2, seenHashes.size)
            assertEquals("Same encrypted material must be reused on timeout/transient retry", seenHashes[0], seenHashes[1])
            assertTrue(resumed.getOrThrow().shareLink.startsWith("https://trackme.shvms.in/live/sess-resumed#"))

            val disabledFallback = backend.startHostSession(
                activity = LiveRideActivity.BIKE,
                durationMinutes = 60,
                username = "Alex",
                photoUrl = null,
                watcherUids = listOf("w1"),
                sharedWatcherNames = listOf("Maya"),
                notifyWatchersOnEnd = true,
                isLiveSharePrimary = false,
            )
            assertTrue(disabledFallback.isSuccess)
            val fallback = disabledFallback.getOrThrow()
            assertEquals("sess-watch-only", fallback.sessionId)
            assertNull(fallback.groupId)
            assertNull(fallback.joinCode)
            assertEquals("https://trackme.shvms.in/live/sess-watch-only", fallback.shareLink)
            assertFalse(fallback.shareLink.contains('#'))
            assertEquals(1, fallback.notifiedWatchersCount)
            assertFalse("Fallback retry must omit liveRide", startBodies.last().has("liveRide"))
            assertTrue(startBodies[2].has("liveRide"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `pre-paired plain 200 start stays active watch-only, tracks watchers, and stops cleanly`() = runBlocking {
        val stopCalls = AtomicInteger(0)
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            val path = exchange.requestURI.path
            exchange.requestBody.readBytes()
            val body = when (path) {
                "/api/track/start" ->
                    """{"sessionId":"sess-plain-200","shareLink":"https://trackme.shvms.in/live/sess-plain-200","expiresAt":"$expiresAtIso","notifiedWatchersCount":2}"""
                "/api/track/sess-plain-200/location" ->
                    """{"success":true,"activeViewers":3}"""
                "/api/track/sess-plain-200/stop" -> {
                    stopCalls.incrementAndGet()
                    """{"success":true}"""
                }
                else -> """{"error":"unexpected $path"}"""
            }.toByteArray(Charsets.UTF_8)
            val status = if (path.startsWith("/api/track/")) 200 else 500
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val groupStore = GroupSessionStore(context).apply { clear() }
            val liveShareManager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "tok" })
            val groupSessionManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val manager = LiveRideManager(
                liveShareManager = liveShareManager,
                groupSessionManager = groupSessionManager,
                backend = PairedLiveRideBackend(liveShareManager, groupSessionManager) { "uid-host" },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )

            val started = manager.startAsHost(
                activity = LiveRideActivity.CYCLE,
                durationMinutes = 60,
                source = LiveRideStartSource.START_SHEET,
                username = "Alex",
                photoUrl = null,
            )
            assertTrue(started.isSuccess)
            val state = started.getOrThrow()
            assertEquals(LiveRideStatus.ACTIVE, state.status)
            assertNull(state.groupId)
            assertNull(state.joinCode)
            assertEquals("https://trackme.shvms.in/live/sess-plain-200", state.shareLink)
            assertFalse(LiveRideLink.carriesJoinToken(state.shareLink))
            assertFalse(groupSessionManager.state.value.isActive)

            assertTrue(liveShareManager.pushLocation(12.97, 77.59, 80, 10f, 90f).isSuccess)
            assertEquals(LiveRideStatus.ACTIVE, manager.state.value.status)
            assertEquals(3, manager.state.value.watchersCount)
            assertEquals(1, manager.state.value.ridersCount)
            assertFalse(manager.state.value.syncRiders)

            assertTrue(manager.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED).isSuccess)
            assertEquals(1, stopCalls.get())
            assertFalse(manager.state.value.isActive)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `group session manager tracks isDemandSyncSuspended across adopt and demand sync toggles`() {
        val context = RuntimeEnvironment.getApplication()
        val groupStore = GroupSessionStore(context).apply { clear() }
        val groupManager = GroupSessionManager(
            store = groupStore,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            baseUrl = "http://127.0.0.1:1",
            tokenProvider = { "tok" },
            uidProvider = { "uid-host" },
        )

        groupManager.adoptPairedGroupSession(
            groupId = "grp-susp",
            sessionId = "sess-susp",
            activityWireValue = "cycle",
            token = GroupCrypto.generateInviteToken(),
            joinCode = "ABCDEF",
            groupName = "Alex · cycle",
            displayName = "Alex",
            photoUrl = null,
            expiresAtMillis = System.currentTimeMillis() + 3600_000L,
            maxMembers = 5,
            deferSync = true,
        )
        assertTrue(groupManager.state.value.isDemandSyncSuspended)

        groupManager.setDemandSyncEnabled(true)
        assertFalse(groupManager.state.value.isDemandSyncSuspended)

        groupManager.setDemandSyncEnabled(false)
        assertTrue(groupManager.state.value.isDemandSyncSuspended)
        assertNull(groupManager.state.value.degradedSince)
        assertNull(groupManager.state.value.lastSyncFailureKind)
    }

    @Test
    fun `offline stop preserves handle for reconnect without affecting new live ride or emitting premature leave telemetry`() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val failFirstStop = AtomicInteger(1)
        val sessionCounter = AtomicInteger(0)
        val stopHits = CopyOnWriteArrayList<String>()
        val reportedLeaves = CopyOnWriteArrayList<LiveRideLeaveReason>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            val path = exchange.requestURI.path
            exchange.requestBody.readBytes()
            when {
                path == "/api/track/start" -> {
                    val idx = sessionCounter.incrementAndGet()
                    val sid = "sess-ride-$idx"
                    val gid = "grp-ride-$idx"
                    val ok = """{"sessionId":"$sid","groupId":"$gid","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/$sid","expiresAt":"$expiresAtIso","notifiedWatchersCount":1}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                path == "/api/track/sess-ride-1/stop" && failFirstStop.get() == 1 -> {
                    val err = """{"error":"offline"}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(503, err.size.toLong())
                    exchange.responseBody.use { it.write(err) }
                }
                path.startsWith("/api/track/") && path.endsWith("/stop") -> {
                    stopHits.add(path.removePrefix("/api/track/").removeSuffix("/stop"))
                    val ok = """{"success":true}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                else -> exchange.sendResponseHeaders(404, 0)
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val store = SharedPreferencesPendingLiveShareStopStore(context).apply {
                loadAll().forEach { remove(it.sessionId) }
            }
            val liveShareManager = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                pendingStopStore = store,
            ).apply {
                stopConflictBackoff = {}
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            val groupStore = GroupSessionStore(context).apply { clear() }
            val groupManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val backend = PairedLiveRideBackend(liveShareManager, groupManager) { "uid-host" }
            val manager = LiveRideManager(
                liveShareManager = liveShareManager,
                groupSessionManager = groupManager,
                backend = backend,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                leaveReporter = { reason, _, _ -> reportedLeaves.add(reason) },
            )

            // 1. Start Ride 1, then stop while offline -> failure returned, no leave telemetry, pending stop persisted.
            assertTrue(manager.startAsHost(LiveRideActivity.CYCLE, 60, LiveRideStartSource.START_SHEET, "Alex", null).isSuccess)
            val offlineStop = manager.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED)
            assertTrue(offlineStop.isFailure)
            assertFalse(manager.state.value.isActive)
            assertFalse(groupManager.state.value.isActive)
            assertTrue(reportedLeaves.isEmpty())
            assertTrue(liveShareManager.hasPendingStop("sess-ride-1"))

            // 2. Simulating restart with persisted pending stop store + starting a new Ride 2.
            val restartedShare = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                pendingStopStore = SharedPreferencesPendingLiveShareStopStore(context),
            ).apply {
                stopConflictBackoff = {}
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            assertTrue(restartedShare.hasPendingStop("sess-ride-1"))

            assertTrue(manager.startAsHost(LiveRideActivity.RUN, 60, LiveRideStartSource.START_SHEET, "Alex", null).isSuccess)
            assertEquals("sess-ride-2", manager.state.value.sessionId)
            assertTrue(groupManager.state.value.isActive)

            // 3. Reconnect -> retryPendingStops acknowledges sess-ride-1; leaveReporter fires once,
            // while Ride 2 ("sess-ride-2") + its group stay untouched and ACTIVE.
            failFirstStop.set(0)
            assertTrue(manager.retryPendingStops().isSuccess)
            assertEquals(listOf("sess-ride-1"), stopHits.toList())
            assertEquals(listOf(LiveRideLeaveReason.RIDER_STOPPED), reportedLeaves.toList())
            assertFalse(liveShareManager.hasPendingStop("sess-ride-1"))
            assertTrue(manager.state.value.isActive)
            assertEquals("sess-ride-2", manager.state.value.sessionId)
            assertTrue(groupManager.state.value.isActive)
            assertEquals("grp-ride-2", groupManager.state.value.groupId)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `410 followed by failed stop defers leave telemetry until reconnect and late response after restart ignores new ride`() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val failStop = AtomicInteger(1)
        val firstStopStarted = CountDownLatch(1)
        val releaseSlowStop = CountDownLatch(1)
        val reportedLeaves = CopyOnWriteArrayList<LiveRideLeaveReason>()
        val seq = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            val path = exchange.requestURI.path
            exchange.requestBody.readBytes()
            when {
                path == "/api/track/start" -> {
                    val i = seq.incrementAndGet()
                    val ok = """{"sessionId":"sess-l-$i","groupId":"grp-l-$i","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/sess-l-$i","expiresAt":"$expiresAtIso"}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                path == "/api/track/sess-l-1/location" -> {
                    val gone = """{"code":"LIVE_GROUP_GONE"}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(410, gone.size.toLong())
                    exchange.responseBody.use { it.write(gone) }
                }
                path == "/api/track/sess-l-1/stop" -> {
                    if (failStop.get() == 1) {
                        firstStopStarted.countDown()
                        releaseSlowStop.await(2, TimeUnit.SECONDS)
                        val err = """{"error":"timeout-sim"}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(500, err.size.toLong())
                        exchange.responseBody.use { it.write(err) }
                    } else {
                        val ok = """{"success":true}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(200, ok.size.toLong())
                        exchange.responseBody.use { it.write(ok) }
                    }
                }
                else -> exchange.sendResponseHeaders(200, 0)
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val liveShareManager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "tok" }).apply {
                stopConflictBackoff = {}
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            val groupManager = GroupSessionManager(
                store = GroupSessionStore(context).apply { clear() },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val backend = PairedLiveRideBackend(liveShareManager, groupManager) { "uid-host" }
            val manager = LiveRideManager(
                liveShareManager = liveShareManager,
                groupSessionManager = groupManager,
                backend = backend,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                leaveReporter = { reason, _, _ -> reportedLeaves.add(reason) },
            )

            assertTrue(manager.startAsHost(LiveRideActivity.CYCLE, 60, LiveRideStartSource.START_SHEET, "Alex", null).isSuccess)
            val pushJob = async(Dispatchers.IO) {
                liveShareManager.pushLocation(12.97, 77.59, 80, 10f, 90f)
            }
            assertTrue(firstStopStarted.await(2, TimeUnit.SECONDS))

            // 410 already ended local sharing -> start Ride 2 while sess-l-1 /stop is still in flight.
            assertFalse(manager.state.value.isActive)
            assertTrue(reportedLeaves.isEmpty())
            assertTrue(manager.startAsHost(LiveRideActivity.WALK, 60, LiveRideStartSource.START_SHEET, "Alex", null).isSuccess)
            assertEquals("sess-l-2", manager.state.value.sessionId)

            // Late 500 response for sess-l-1 finishes AFTER sess-l-2 started: must NOT touch sess-l-2.
            releaseSlowStop.countDown()
            assertTrue(pushJob.await().isFailure)
            assertEquals(LiveRideStatus.ACTIVE, manager.state.value.status)
            assertEquals("sess-l-2", manager.state.value.sessionId)
            assertTrue(liveShareManager.hasPendingStop("sess-l-1"))
            assertTrue(reportedLeaves.isEmpty())

            // Reconnect resolves sess-l-1, emits leaveReporter once, leaves sess-l-2 ACTIVE.
            failStop.set(0)
            assertTrue(manager.retryPendingStops().isSuccess)
            assertEquals(listOf(LiveRideLeaveReason.HOST_ENDED), reportedLeaves.toList())
            assertEquals(LiveRideStatus.ACTIVE, manager.state.value.status)
            assertEquals("sess-l-2", manager.state.value.sessionId)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `setAllowsJoining persists across live state merges and resets on stop or new ride`() = runBlocking {
        var now = 3_000_000L
        val liveShareState = MutableStateFlow(LiveShareState())
        val groupState = MutableStateFlow(GroupSessionState())
        val groupEndNotice = MutableStateFlow<GroupEndNotice?>(null)
        val context = RuntimeEnvironment.getApplication()
        val manager = LiveRideManager(
            liveShareManager = LiveShareManager("https://example.invalid", tokenProvider = { "token" }),
            groupSessionManager = GroupSessionManager(GroupSessionStore(context)),
            backend = RelayBackedFakeBackend(liveShareState, groupState, groupEndNotice) { now },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            liveShareStateFlow = liveShareState,
            groupStateFlow = groupState,
            groupEndNoticeFlow = groupEndNotice,
            clockMillis = { now },
        )

        assertTrue(
            manager.startAsHost(
                activity = LiveRideActivity.WALK,
                durationMinutes = 60,
                source = LiveRideStartSource.START_SHEET,
                username = "Alex",
                photoUrl = null,
            ).isSuccess,
        )
        assertTrue(manager.state.value.allowsJoining)
        assertEquals(0, manager.state.value.notifiedWatchersCount)

        // Toggle OFF and verify it survives liveShare + group merges while mirroring notifiedWatchersCount.
        manager.setAllowsJoining(false)
        assertFalse(manager.state.value.allowsJoining)

        liveShareState.value = liveShareState.value.copy(
            activeViewers = 2,
            notifiedWatchersCount = 1,
        )
        assertFalse(manager.state.value.allowsJoining)
        assertEquals(2, manager.state.value.watchersCount)
        assertEquals(1, manager.state.value.notifiedWatchersCount)

        groupState.value = groupState.value.copy(
            roster = listOf(
                GroupWire.RosterEntry("host", "Alex", "AL", null),
                GroupWire.RosterEntry("guest", "Maya", "MA", null),
            ),
        )
        assertFalse(manager.state.value.allowsJoining)
        assertEquals(2, manager.state.value.ridersCount)
        assertEquals(1, manager.state.value.notifiedWatchersCount)

        // Stopping resets allowsJoining to true.
        manager.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED)
        assertTrue(manager.state.value.allowsJoining)

        // Starting a new ride also starts with allowsJoining = true.
        assertTrue(
            manager.startAsHost(
                activity = LiveRideActivity.CYCLE,
                durationMinutes = 60,
                source = LiveRideStartSource.START_SHEET,
                username = "Alex",
                photoUrl = null,
            ).isSuccess,
        )
        assertTrue(manager.state.value.allowsJoining)
    }

    @Test
    fun `allowsJoining turned off before startAsHost is preserved through start and strips token from first share url`() = runBlocking {
        var now = 4_000_000L
        val liveShareState = MutableStateFlow(LiveShareState())
        val groupState = MutableStateFlow(GroupSessionState())
        val groupEndNotice = MutableStateFlow<GroupEndNotice?>(null)
        val context = RuntimeEnvironment.getApplication()
        val manager = LiveRideManager(
            liveShareManager = LiveShareManager("https://example.invalid", tokenProvider = { "token" }),
            groupSessionManager = GroupSessionManager(GroupSessionStore(context)),
            backend = RelayBackedFakeBackend(liveShareState, groupState, groupEndNotice) { now },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            liveShareStateFlow = liveShareState,
            groupStateFlow = groupState,
            groupEndNoticeFlow = groupEndNotice,
            clockMillis = { now },
        )

        // Toggle OFF before starting the ride.
        manager.setAllowsJoining(false)
        assertFalse(manager.state.value.allowsJoining)

        // Backend returns a token-bearing shareLink; both returned and published state must preserve false.
        val started = manager.startAsHost(
            activity = LiveRideActivity.WALK,
            durationMinutes = 60,
            source = LiveRideStartSource.START_SHEET,
            username = "Alex",
            photoUrl = null,
        ).getOrThrow()

        assertTrue(started.shareLink!!.contains('#'))
        assertFalse("Returned state must preserve pre-start allowsJoining=false", started.allowsJoining)
        assertFalse("Published state must preserve pre-start allowsJoining=false", manager.state.value.allowsJoining)

        val firstShareUrl = `in`.shvms.trackme.ui.live.effectiveShareUrl(
            shareLink = started.shareLink,
            sessionId = started.sessionId,
            allowJoin = started.allowsJoining,
        )
        assertEquals("https://trackme.shvms.in/live/sess_relay_1", firstShareUrl)
        assertFalse(firstShareUrl!!.contains('#'))

        // After stopping, a genuinely new ride defaults back to allowsJoining=true (joinable link).
        manager.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED)
        assertTrue(manager.state.value.allowsJoining)

        val nextRide = manager.startAsHost(
            activity = LiveRideActivity.CYCLE,
            durationMinutes = 60,
            source = LiveRideStartSource.START_SHEET,
            username = "Alex",
            photoUrl = null,
        ).getOrThrow()
        assertTrue(nextRide.allowsJoining)
        assertTrue(manager.state.value.allowsJoining)
        val nextShareUrl = `in`.shvms.trackme.ui.live.effectiveShareUrl(
            shareLink = nextRide.shareLink,
            sessionId = nextRide.sessionId,
            allowJoin = nextRide.allowsJoining,
        )
        assertTrue(nextShareUrl!!.contains('#'))
    }

    @Test
    fun `paired host live ride resumes live share and stops cleanly after process kill`() = runBlocking {
        val stopCount = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """
                {
                  "sessionId": "sess-paired-kill",
                  "groupId": "grp-paired-kill",
                  "joinCode": "123456",
                  "shareLink": "https://trackme.shvms.in/live/sess-paired-kill",
                  "expiresAt": "$expiresAtIso",
                  "notifiedWatchersCount": 1
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-paired-kill/location") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"success":true,"activeViewers":2,"liveRide":{"riders":2,"syncRiders":true}}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-paired-kill/stop") { exchange ->
            exchange.requestBody.readBytes()
            stopCount.incrementAndGet()
            val body = """{"success":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/group/sync") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"ok":true,"rev":1,"roster":[]}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val groupStore = GroupSessionStore(context).apply { clear() }
            val pendingStore = InMemoryPendingLiveShareStopStore()
            val activeStore = InMemoryActiveLiveShareSessionStore()

            val ls1 = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            val gm1 = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val lr1 = LiveRideManager(
                liveShareManager = ls1,
                groupSessionManager = gm1,
                backend = PairedLiveRideBackend(ls1, gm1) { "uid-host" },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )
            assertTrue(lr1.startAsHost(LiveRideActivity.CYCLE, 60, LiveRideStartSource.START_SHEET, "Alex", null).isSuccess)
            assertNotNull(activeStore.load())
            assertNotNull(groupStore.load())

            // Simulate kill & relaunch matching TrackMeApp.onCreate ordering.
            val ls2 = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            val gm2 = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val lr2 = LiveRideManager(
                liveShareManager = ls2,
                groupSessionManager = gm2,
                backend = PairedLiveRideBackend(ls2, gm2) { "uid-host" },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )
            assertTrue(ls2.restore(hasPersistedActiveRide = true))
            assertTrue(gm2.restore())

            assertEquals(LiveRideStatus.ACTIVE, lr2.state.value.status)
            assertEquals(LiveRideRole.HOST, lr2.state.value.role)
            assertEquals("sess-paired-kill", lr2.state.value.sessionId)
            assertEquals(0, lr2.state.value.watchersCount)
            assertTrue(lr2.state.value.shareLink!!.contains('#'))

            // Ride-tied share stays upload-gated until TrackingService confirms the ride resumed.
            assertTrue(ls2.pushLocation(12.97, 77.59, 80, 18f, 90f).isFailure)
            ls2.confirmRideResumed()
            assertTrue(ls2.pushLocation(12.97, 77.59, 80, 18f, 90f).isSuccess)
            assertEquals(2, lr2.state.value.watchersCount)
            assertEquals(2, lr2.state.value.ridersCount)
            assertTrue(lr2.state.value.syncRiders)

            assertTrue(lr2.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED).isSuccess)
            assertEquals(1, stopCount.get())
            assertNull(activeStore.load())
            assertNull(groupStore.load())
            assertTrue(pendingStore.loadAll().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    // TASK-468 (Codex 27 Dec): "Let friends join" off must survive process death. Before the fix the
    // restore rebuilt it from a fresh state (joinable), so a restored watch-only ride shared join links.
    @Test
    fun `allowsJoining off survives process death so the restored share link stays watch-only`() = runBlocking {
        val now = System.currentTimeMillis()
        val token = "AbCdEfGhIjKlMnOpQrStUv"
        val context = RuntimeEnvironment.getApplication()
        val activeStore = InMemoryActiveLiveShareSessionStore().apply {
            save(
                PersistedLiveShareSession(
                    sessionId = "sess_kill_1",
                    shareLink = "https://trackme.shvms.in/live/sess_kill_1",
                    expiresAtMillis = now + 3_600_000L,
                    startedAtMillis = now,
                    stopOnRideEnd = false,
                    notifyWatchersOnEnd = true,
                    isLiveSharePrimary = false,
                    notifiedWatchersCount = 0,
                    sharedWatcherNames = emptyList(),
                    pairedGroupId = "grp_kill_1",
                    pairedJoinCode = "ABCDEF",
                ),
            )
        }
        // What the group store brings back after a kill: the host's paired group with its token.
        val groupState = MutableStateFlow(
            GroupSessionState(
                status = GroupSessionStatus.LIVE,
                groupId = "grp_kill_1",
                isLeader = true,
                inviteToken = token,
                liveSessionId = "sess_kill_1",
                expiresAtMillis = now + 3_600_000L,
                roster = listOf(GroupWire.RosterEntry("host", "Alex", "AL", null)),
            ),
        )
        val groupEndNotice = MutableStateFlow<GroupEndNotice?>(null)
        // One app process: a share manager restored from the stores, and a Live ride manager over it.
        fun process(): LiveRideManager {
            val share = LiveShareManager(
                baseUrl = "https://example.invalid",
                tokenProvider = { "token" },
                pendingStopStore = InMemoryPendingLiveShareStopStore(),
                activeSessionStore = activeStore,
            )
            assertTrue(share.restore(hasPersistedActiveRide = true))
            return LiveRideManager(
                liveShareManager = share,
                groupSessionManager = GroupSessionManager(GroupSessionStore(context)),
                backend = RelayBackedFakeBackend(MutableStateFlow(LiveShareState()), groupState, groupEndNotice) { now },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                groupStateFlow = groupState,
                groupEndNoticeFlow = groupEndNotice,
                clockMillis = { now },
            )
        }

        val first = process()
        assertEquals(LiveRideStatus.ACTIVE, first.state.value.status)
        first.setAllowsJoining(false)
        assertFalse(first.state.value.allowsJoining)

        // Process death: fresh managers over the same stores.
        val restored = process().state.value
        assertEquals(LiveRideStatus.ACTIVE, restored.status)
        assertTrue(restored.shareLink!!.endsWith("#$token"))
        assertFalse("Let friends join must survive process death", restored.allowsJoining)
        val shareUrl = `in`.shvms.trackme.ui.live.effectiveShareUrl(
            shareLink = restored.shareLink,
            sessionId = restored.sessionId,
            allowJoin = restored.allowsJoining,
        )
        assertEquals("https://trackme.shvms.in/live/sess_kill_1", shareUrl)
    }

    @Test
    fun `saved share keeps allowsJoining and a session saved without it restores watch-only`() {
        val context = RuntimeEnvironment.getApplication()
        val store = SharedPreferencesActiveLiveShareSessionStore(context).apply { clear() }
        val now = System.currentTimeMillis()
        val session = PersistedLiveShareSession(
            sessionId = "sess_saved_1",
            shareLink = "https://trackme.shvms.in/live/sess_saved_1",
            expiresAtMillis = now + 3_600_000L,
            startedAtMillis = now,
            stopOnRideEnd = false,
            notifyWatchersOnEnd = true,
            isLiveSharePrimary = false,
            notifiedWatchersCount = 0,
            sharedWatcherNames = emptyList(),
            pairedGroupId = "grp_saved_1",
            pairedJoinCode = "ABCDEF",
            allowsJoining = false,
        )
        store.save(session)
        assertFalse(store.load(now)!!.allowsJoining)
        store.save(session.copy(allowsJoining = true))
        assertTrue(store.load(now)!!.allowsJoining)

        // A share saved by 1.9.8 (138), before the key existed, restores watch-only, as iOS does.
        val prefs = context.getSharedPreferences(
            SharedPreferencesPendingLiveShareStopStore.PREFS_NAME,
            android.content.Context.MODE_PRIVATE,
        )
        val saved = JSONObject(prefs.getString("active_session", null)!!).apply { remove("allowsJoining") }
        prefs.edit().putString("active_session", saved.toString()).commit()
        assertFalse(store.load(now)!!.allowsJoining)
        store.clear()
    }

    @Test
    fun `allowsJoining off before start is kept with the started share`() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            val path = exchange.requestURI.path
            exchange.requestBody.readBytes()
            val body = when (path) {
                "/api/track/start" ->
                    """{"sessionId":"sess-join-off","shareLink":"https://trackme.shvms.in/live/sess-join-off","expiresAt":"$expiresAtIso","notifiedWatchersCount":0}"""
                else -> """{"success":true}"""
            }.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val groupStore = GroupSessionStore(context).apply { clear() }
            val activeStore = InMemoryActiveLiveShareSessionStore()
            val liveShareManager = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                pendingStopStore = InMemoryPendingLiveShareStopStore(),
                activeSessionStore = activeStore,
            )
            val groupSessionManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-host" },
            )
            val manager = LiveRideManager(
                liveShareManager = liveShareManager,
                groupSessionManager = groupSessionManager,
                backend = PairedLiveRideBackend(liveShareManager, groupSessionManager) { "uid-host" },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )

            manager.setAllowsJoining(false)
            assertTrue(
                manager.startAsHost(
                    activity = LiveRideActivity.WALK,
                    durationMinutes = 60,
                    source = LiveRideStartSource.START_SHEET,
                    username = "Alex",
                    photoUrl = null,
                ).isSuccess,
            )
            assertFalse(liveShareManager.state.value.allowsJoining)
            assertFalse("The saved share must keep joining off", activeStore.load()!!.allowsJoining)
        } finally {
            server.stop(0)
        }
    }
}
