package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.data.local.GroupSessionStore
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideLeaveReason
import `in`.shvms.trackme.domain.live.LiveRideStartSource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * SCOPE 1.9.9 E1 (TASK-476): when the host's ride ends, this phone stops sharing at once. It waits
 * for no reply and does not need to have started the Live ride in the same app process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class RideEndSharingTest {

    private lateinit var server: HttpServer
    private lateinit var threads: ExecutorService
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()
    private val hits = CopyOnWriteArrayList<String>()
    private val syncReplies = AtomicInteger(0)

    /** A reply waits for its latch, as on a slow network. */
    @Volatile private var holdStart: CountDownLatch? = null
    @Volatile private var holdStop: CountDownLatch? = null
    @Volatile private var holdSync: CountDownLatch? = null
    @Volatile private var stopStatus = 200
    @Volatile private var syncStatus = 200

    private val pendingStops = InMemoryPendingLiveShareStopStore()
    private val activeShare = InMemoryActiveLiveShareSessionStore()
    private lateinit var groupStore: GroupSessionStore

    @Before
    fun startServer() {
        groupStore = GroupSessionStore(RuntimeEnvironment.getApplication()).apply { clear() }
        threads = Executors.newCachedThreadPool()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = threads
        val expiresAt = Instant.now().plusSeconds(3600)
        server.createContext("/api/") { exchange ->
            exchange.requestBody.readBytes()
            val path = exchange.requestURI.path.removePrefix("/api/")
            hits.add(path)
            val (status, body) = when {
                path == "track/start" -> {
                    holdStart?.await(20, TimeUnit.SECONDS)
                    200 to """{"sessionId":"$SESSION","groupId":"$GROUP","joinCode":"ABCDEF",
                        "shareLink":"https://example.test/live/$SESSION","expiresAt":"$expiresAt",
                        "notifiedWatchersCount":0}"""
                }
                path.endsWith("/stop") -> {
                    holdStop?.await(20, TimeUnit.SECONDS)
                    stopStatus to """{"success":true}"""
                }
                path.endsWith("/location") ->
                    200 to """{"success":true,"activeViewers":0,"liveRide":{"riders":2,"syncRiders":true}}"""
                path == "group/sync" -> {
                    holdSync?.await(20, TimeUnit.SECONDS)
                    syncStatus to """{"state":"LIVE","rev":1,"maxMembers":5,"nextSyncInSec":1,
                        "expiresAt":${expiresAt.toEpochMilli()},"serverNow":${System.currentTimeMillis()},"positions":[]}"""
                }
                else -> 404 to "{}"
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            if (path == "group/sync") syncReplies.incrementAndGet()
        }
        server.start()
    }

    @After
    fun stopServer() {
        listOf(holdStart, holdStop, holdSync).forEach { it?.countDown() }
        scopes.forEach { it.cancel() }
        server.stop(0)
        threads.shutdownNow()
        groupStore.clear()
    }

    /** One app process: the three managers as [in.shvms.trackme.TrackMeApp] wires them, over stores that outlive it. */
    private inner class Phone(stops: PendingLiveShareStopStore = pendingStops) {
        private val baseUrl = "http://127.0.0.1:${server.address.port}"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scopes.add(it) }
        val leaves = CopyOnWriteArrayList<LiveRideLeaveReason>()
        val share = LiveShareManager(
            baseUrl = baseUrl,
            tokenProvider = { "tok" },
            pendingStopStore = stops,
            activeSessionStore = activeShare,
            retryScope = scope,
        ).apply {
            pendingStopRetryBackoffMillis = { 50L }
            onSessionStartedTelemetry = { _, _ -> }
            onTripAssuranceEnabledTelemetry = {}
            onSessionEndedTelemetry = { _, _ -> }
            onTripAssuranceEndSentTelemetry = { _, _ -> }
        }
        val group = GroupSessionManager(
            store = groupStore,
            scope = scope,
            baseUrl = baseUrl,
            tokenProvider = { "tok" },
            uidProvider = { "uid-host" },
        )
        val liveRide = LiveRideManager(
            liveShareManager = share,
            groupSessionManager = group,
            backend = PairedLiveRideBackend(share, group) { "uid-host" },
            scope = scope,
            leaveReporter = { reason, _, _ -> leaves.add(reason) },
        )

        suspend fun host() = liveRide.startAsHost(
            LiveRideActivity.CYCLE, 240, LiveRideStartSource.START_SHEET, "Host", null,
        )

        /** What [in.shvms.trackme.TrackMeApp] restores after the app was killed during a ride. */
        fun reopen(): Phone {
            assertTrue(share.restore(hasPersistedActiveRide = true))
            assertTrue(group.restore())
            share.confirmRideResumed()
            return this
        }
    }

    private suspend fun waitFor(what: String, millis: Long = 3_000, condition: () -> Boolean) {
        assertNotNull(what, withTimeoutOrNull(millis) { while (!condition()) delay(10) })
    }

    @Test
    fun `stopping a hosted Live ride closes the group on this phone before the server answers`() = runBlocking {
        val phone = Phone()
        assertTrue(phone.host().isSuccess)
        holdStop = CountDownLatch(1)

        val stop = async(Dispatchers.IO) { phone.liveRide.stopOrLeave(LiveRideLeaveReason.RIDER_STOPPED) }
        waitFor("the stop reaches the server") { hits.any { it.endsWith("/stop") } }

        assertFalse("the group must not wait for the reply", phone.group.state.value.isActive)
        assertNull(groupStore.load())
        holdStop?.countDown()
        assertTrue(stop.await().isSuccess)
    }

    @Test
    fun `after a restart, ending the share also ends the hosted group`() = runBlocking {
        assertTrue(Phone().host().isSuccess)
        scopes.forEach { it.cancel() }
        val phone = Phone().reopen()
        assertTrue(phone.group.state.value.isActive)

        assertTrue(phone.share.stopSession("Ride ended by user.").isSuccess)

        waitFor("the hosted group closes with its share") { !phone.group.state.value.isActive }
        assertNull(groupStore.load())
        waitFor("nothing shows a Live ride") { !phone.liveRide.state.value.isActive }
        val synced = hits.count { it == "group/sync" }
        delay(1_500)
        assertEquals("no more syncs leave the phone", synced, hits.count { it == "group/sync" })
        assertEquals(1, hits.count { it.endsWith("/stop") })
    }

    private fun Phone.endRide(notify: Boolean? = null) = liveRide.closeForRideEnd(
        reason = "Ride ended by user.",
        stopKind = LiveShareStopKind.RIDER_CONFIRMED,
        distanceKm = 1.2,
        notifyWatchersOnEndOverride = notify,
    )

    @Test
    fun `a ride end stores the stop first, then closes share and group, and sends nothing`() = runBlocking {
        var groupWasOpenWhenStored: Boolean? = null
        var shareWasSavedWhenStored: Boolean? = null
        val stops = object : PendingLiveShareStopStore by pendingStops {
            override fun upsert(stop: PendingLiveShareStop) {
                groupWasOpenWhenStored = groupStore.load() != null
                shareWasSavedWhenStored = activeShare.load() != null
                pendingStops.upsert(stop)
            }
        }
        val phone = Phone(stops)
        assertTrue(phone.host().isSuccess)
        hits.clear()

        val stored = phone.endRide()

        assertNotNull(stored?.pending)
        assertEquals(true, groupWasOpenWhenStored)
        assertEquals(true, shareWasSavedWhenStored)
        assertFalse(phone.group.state.value.isActive)
        assertEquals(LiveShareStatus.IDLE, phone.share.state.value.status)
        waitFor("nothing shows a Live ride") { !phone.liveRide.state.value.isActive }
        assertNull(groupStore.load())
        assertNull(activeShare.load())
        assertTrue(phone.share.hasPendingStop(SESSION))
        delay(300)
        assertEquals("the ride is saved before any request", emptyList<String>(), hits.toList())

        // The ride is saved: now the server hears about it, once.
        assertTrue(phone.share.deliverStop(stored!!).isSuccess)
        assertEquals(listOf("track/$SESSION/stop"), hits.toList())
        assertTrue(pendingStops.loadAll().isEmpty())
        assertEquals(listOf(LiveRideLeaveReason.RIDER_STOPPED), phone.leaves.toList())
    }

    @Test
    fun `a ride end after a restart closes the restored Live ride at once`() = runBlocking {
        assertTrue(Phone().host().isSuccess)
        scopes.forEach { it.cancel() }
        val phone = Phone().reopen()

        val stored = phone.endRide()

        assertFalse(phone.group.state.value.isActive)
        waitFor("nothing shows a Live ride") { !phone.liveRide.state.value.isActive }
        assertNull(groupStore.load())
        assertTrue(phone.share.deliverStop(stored!!).isSuccess)
        assertEquals(1, hits.count { it.endsWith("/stop") })
    }

    @Test
    fun `offline at the end, sharing stops at once and the server hears later, even after another restart`() = runBlocking {
        val phone = Phone()
        assertTrue(phone.host().isSuccess)
        stopStatus = 503

        val stored = phone.endRide()
        assertTrue(phone.share.deliverStop(stored!!).isFailure)
        assertFalse(phone.group.state.value.isActive)
        assertTrue(phone.leaves.isEmpty())
        scopes.forEach { it.cancel() }

        stopStatus = 200
        val reopened = Phone()
        assertFalse("an ended share must not come back", reopened.share.restore(hasPersistedActiveRide = false))
        assertFalse(reopened.group.restore())
        waitFor("the stored stop is sent") { pendingStops.loadAll().isEmpty() }
    }

    @Test
    fun `a sync answered after the ride ended does not bring the group back`() = runBlocking {
        for (status in listOf(200, 503, 404)) {
            groupStore.clear()
            val phone = Phone()
            assertTrue(phone.host().isSuccess)
            syncStatus = status
            hits.clear()
            val held = CountDownLatch(1)
            holdSync = held
            // A friend has joined: the reply to the host's position turns the group's sync on.
            assertTrue(phone.share.pushLocation(-30.1, -140.5, 80, 18f, 90f).isSuccess)
            waitFor("a sync is waiting for its reply") { hits.contains("group/sync") }
            val before = syncReplies.get()

            phone.endRide()
            held.countDown()
            waitFor("the late reply is sent") { syncReplies.get() > before }
            delay(300)

            assertEquals("after HTTP $status", GroupSessionStatus.IDLE, phone.group.state.value.status)
            assertNull("after HTTP $status", groupStore.load())
            assertNull("the host needs no 'group ended' notice", phone.group.endNotice.value)
            assertEquals(1, hits.count { it == "group/sync" })
            holdSync = null
        }
    }

    @Test
    fun `a share whose start is answered after the ride ended never becomes active`() = runBlocking {
        val phone = Phone()
        holdStart = CountDownLatch(1)
        val start = async(Dispatchers.IO) { phone.host() }
        waitFor("the start reaches the server") { hits.contains("track/start") }

        phone.endRide()
        holdStart?.countDown()

        assertTrue(start.await().isFailure)
        assertEquals("not tried again", 1, hits.count { it == "track/start" })
        assertFalse(phone.group.state.value.isActive)
        assertNull(groupStore.load())
        assertNull(activeShare.load())
        waitFor("the server is told to end it") { hits.contains("track/$SESSION/stop") }
        waitFor("nothing shows a Live ride") { !phone.liveRide.state.value.isActive }
        // The next ride can share as usual.
        holdStart = null
        assertTrue(phone.host().isSuccess)
        assertTrue(phone.group.state.value.isHostedLiveRide)
    }

    @Test
    fun `a plain share ends with the ride too, and discarding never tells watchers`() = runBlocking {
        val phone = Phone()
        assertTrue(phone.share.startSession(1_440, stopOnRideEnd = true).isSuccess)

        val stored = phone.endRide(notify = false)

        assertEquals(LiveShareStatus.IDLE, phone.share.state.value.status)
        assertEquals(false, stored?.pending?.notifyWatchersOnEnd)
        assertEquals(1.2, stored?.pending?.distanceKm ?: 0.0, 0.0)
        assertTrue(phone.share.deliverStop(stored!!).isSuccess)
        assertNull("nothing left to end", phone.endRide())
    }

    @Test
    fun `a group this phone joined, or an older plain group, outlives the ride`() = runBlocking {
        for ((isLeader, liveSessionId) in listOf(false to "sess-of-host", false to null, true to null)) {
            groupStore.save(
                GroupSessionStore.Record(
                    groupId = "grp-other",
                    token = `in`.shvms.trackme.data.crypto.GroupCrypto.generateInviteToken(),
                    joinCode = "ABCDEF",
                    isLeader = isLeader,
                    expiresAtMillis = System.currentTimeMillis() + 3_600_000,
                    maxMembers = 5,
                    rev = 1,
                    liveSessionId = liveSessionId,
                ),
            )
            val phone = Phone()
            assertTrue(phone.group.restore())

            assertNull(phone.endRide())
            phone.liveRide.closeHostedGroupWithoutShare()
            delay(100)

            assertTrue("leader=$isLeader live=$liveSessionId", phone.group.state.value.isActive)
            assertNotNull(groupStore.load())
        }
    }

    @Test
    fun `a hosted group does not come back without its share`() = runBlocking {
        assertTrue(Phone().host().isSuccess)
        scopes.forEach { it.cancel() }
        val phone = Phone()

        // The ride did not survive the restart, so its share is stopped instead of restored.
        assertFalse(phone.share.restore(hasPersistedActiveRide = false))
        assertTrue(phone.group.restore())
        phone.liveRide.closeHostedGroupWithoutShare()

        assertFalse(phone.group.state.value.isActive)
        assertNull(groupStore.load())
    }

    private companion object {
        const val SESSION = "sess-ride-end"
        const val GROUP = "grp-ride-end"
    }
}
