package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.data.local.GroupSessionStore
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.domain.live.LiveRideLeaveReason
import `in`.shvms.trackme.domain.live.LiveRideStartSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
}
