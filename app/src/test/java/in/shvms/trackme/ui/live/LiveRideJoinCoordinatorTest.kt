package `in`.shvms.trackme.ui.live

import android.app.Application
import android.content.ComponentName
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.sun.net.httpserver.HttpServer
import `in`.shvms.trackme.data.crypto.GroupCrypto
import `in`.shvms.trackme.data.local.GroupSessionStore
import `in`.shvms.trackme.data.remote.GroupSessionManager
import `in`.shvms.trackme.data.remote.GroupWire
import `in`.shvms.trackme.data.remote.LiveRideManager
import `in`.shvms.trackme.data.remote.LiveShareManager
import `in`.shvms.trackme.data.remote.PairedLiveRideBackend
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.LocalAppStrings
import `in`.shvms.trackme.ui.localization.getAppStrings
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class LiveRideJoinCoordinatorTest {

    @get:Rule
    val composeRule = createRobolectricComposeRule()

    @Test
    fun `permission denial or coarse-only reserves no seat and starts no group sync`() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            requests.add(exchange.requestURI.path)
            exchange.sendResponseHeaders(500, 0)
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val context = RuntimeEnvironment.getApplication()
            val groupStore = GroupSessionStore(context).apply { clear() }
            val liveShareManager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "tok" })
            val groupManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-guest" },
            )
            val backend = PairedLiveRideBackend(liveShareManager, groupManager) { "uid-guest" }
            val manager = LiveRideManager(
                liveShareManager = liveShareManager,
                groupSessionManager = groupManager,
                backend = backend,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )
            val strings = getAppStrings("en")
            val token = GroupCrypto.generateInviteToken()
            val invite = LiveRideDeepLink(sessionId = "sess-deny", inviteToken = token)

            // 1. Denied/cancelled fine + coarse location -> PermissionRequired, zero HTTP join or sync calls.
            val deniedOutcome = LiveRideJoinCoordinator.joinAndStartRecorder(
                hasFineLocation = false,
                hasCoarseLocation = false,
                invite = invite,
                activity = LiveRideActivity.WALK,
                watchersCount = 2,
                displayName = "Sam",
                photoUrl = null,
                strings = strings,
                liveRideManager = manager,
                currentTrackingState = { TrackingState.IDLE },
                onSelectPersona = {},
                startRecorderService = { ComponentName("in.shvms.trackme", "TrackingService") },
            )
            assertEquals(
                LiveRideJoinCoordinator.Outcome.PermissionRequired(strings.locationPermissionRequired),
                deniedOutcome,
            )
            assertTrue(requests.isEmpty())
            assertFalse(groupManager.state.value.isActive)
            assertFalse(manager.state.value.isActive)

            // 2. Coarse-only permission -> prompts precise location without occupying a seat or syncing.
            val coarseOutcome = LiveRideJoinCoordinator.joinAndStartRecorder(
                hasFineLocation = false,
                hasCoarseLocation = true,
                invite = invite,
                activity = LiveRideActivity.WALK,
                watchersCount = 2,
                displayName = "Sam",
                photoUrl = null,
                strings = strings,
                liveRideManager = manager,
                currentTrackingState = { TrackingState.IDLE },
                onSelectPersona = {},
                startRecorderService = { ComponentName("in.shvms.trackme", "TrackingService") },
            )
            assertEquals(
                LiveRideJoinCoordinator.Outcome.PermissionRequired(strings.preciseLocationNeededTitle),
                coarseOutcome,
            )
            assertTrue(requests.isEmpty())
            assertFalse(groupManager.state.value.isActive)
            assertFalse(manager.state.value.isActive)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `null or failing recorder service start releases joined seat and stops sync`() = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val groupToken = GroupCrypto.generateInviteToken()
        val key = GroupCrypto.deriveGroupKey(groupToken)
        val sealedMeta = GroupCrypto.seal(
            key,
            GroupWire.encodeMeta("Alex · run", "Alex"),
            GroupCrypto.Purpose.Meta,
        )
        val expiresAt = System.currentTimeMillis() + 3600_000L

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/") { exchange ->
            val path = exchange.requestURI.path
            requests.add(path)
            exchange.requestBody.readBytes()
            when (path) {
                "/api/group/resolve" -> {
                    val ok = """{"groupId":"grp-null","state":"LIVE","memberCount":1,"maxMembers":5,"expiresAt":$expiresAt,"joinCode":"ABCDEF","liveSessionId":"sess-null"}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                "/api/group/join" -> {
                    val ok = """{"groupId":"grp-null","state":"LIVE","expiresAt":$expiresAt,"maxMembers":5,"syncIntervalSec":10,"memberCount":2,"rev":2,"rejoined":false,"meta":"$sealedMeta"}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                "/api/group/sync" -> {
                    val ok = """{"state":"LIVE","expiresAt":$expiresAt,"rev":2,"maxMembers":5,"nextSyncInSec":30,"positions":{}}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                "/api/group/leave" -> {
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
            val groupStore = GroupSessionStore(context).apply { clear() }
            val liveShareManager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "tok" })
            val groupManager = GroupSessionManager(
                store = groupStore,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                baseUrl = baseUrl,
                tokenProvider = { "tok" },
                uidProvider = { "uid-guest" },
            )
            val backend = PairedLiveRideBackend(liveShareManager, groupManager) { "uid-guest" }
            val manager = LiveRideManager(
                liveShareManager = liveShareManager,
                groupSessionManager = groupManager,
                backend = backend,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            )
            val strings = getAppStrings("en")
            val invite = LiveRideDeepLink(sessionId = "sess-null", inviteToken = groupToken)

            // 1. startForegroundService returns null -> immediately leaves seat and stops group sync.
            val nullServiceOutcome = LiveRideJoinCoordinator.joinAndStartRecorder(
                hasFineLocation = true,
                hasCoarseLocation = true,
                invite = invite,
                activity = LiveRideActivity.RUN,
                watchersCount = 1,
                displayName = "Sam",
                photoUrl = null,
                strings = strings,
                liveRideManager = manager,
                currentTrackingState = { TrackingState.IDLE },
                onSelectPersona = {},
                startRecorderService = { null },
            )
            assertEquals(LiveRideJoinCoordinator.Outcome.Failed(strings.liveRideJoinFailed), nullServiceOutcome)
            assertEquals(1, requests.count { it == "/api/group/leave" })
            assertFalse(groupManager.state.value.isActive)
            assertFalse(manager.state.value.isActive)

            // 2. startForegroundService throws -> immediately leaves seat as well.
            val throwOutcome = LiveRideJoinCoordinator.joinAndStartRecorder(
                hasFineLocation = true,
                hasCoarseLocation = true,
                invite = invite,
                activity = LiveRideActivity.RUN,
                watchersCount = 1,
                displayName = "Sam",
                photoUrl = null,
                strings = strings,
                liveRideManager = manager,
                currentTrackingState = { TrackingState.IDLE },
                onSelectPersona = {},
                startRecorderService = { throw IllegalStateException("Foreground blocked") },
            )
            assertEquals(LiveRideJoinCoordinator.Outcome.Failed(strings.liveRideJoinFailed), throwOutcome)
            assertEquals(2, requests.count { it == "/api/group/leave" })
            assertFalse(groupManager.state.value.isActive)
            assertFalse(manager.state.value.isActive)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `watch stays enabled and works without location permission even after join error`() {
        val strings = getAppStrings("en")
        var watchedSessionId: String? = null
        composeRule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    LiveRideJoinSheetContent(
                        invite = LiveRideDeepLink(sessionId = "sess-watch-only", inviteToken = "AbCdEfGhIjKlMnOpQrStUv"),
                        activity = LiveRideActivity.WALK,
                        snapshot = null,
                        countsLabel = null,
                        watchersCount = null,
                        isFetchingPreview = false,
                        sessionEndedOrMissing = false,
                        isAuthenticated = true,
                        isJoining = false,
                        errorMessage = strings.locationPermissionRequired,
                        onDismiss = {},
                        onWatch = { sid -> watchedSessionId = sid },
                        onJoin = { _, _ -> },
                        onSignIn = {},
                    )
                }
            }
        }
        composeRule.onNodeWithText(strings.locationPermissionRequired).assertExists()
        composeRule.onNodeWithText(strings.liveRideWatchAction)
            .assertIsEnabled()
            .performClick()
        assertEquals("sess-watch-only", watchedSessionId)
    }
}
