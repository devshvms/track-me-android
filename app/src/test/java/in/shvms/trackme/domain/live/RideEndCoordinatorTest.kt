package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.data.remote.LiveShareManager
import `in`.shvms.trackme.data.remote.LiveShareStatus
import `in`.shvms.trackme.data.remote.LiveShareStopKind
import `in`.shvms.trackme.service.RideEndOutcome
import `in`.shvms.trackme.service.TrackingManager
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class RideEndCoordinatorTest {

    @Test
    fun manualStop_finalizeRoomException_surfacesSaveErrorAndStillPostsRiderConfirmedStop() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val server = startMockLiveShareServer("sess-manual-fail", stopBodies)
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "test-token" },
            )
            assertTrue(
                manager.startSession(
                    durationMinutes = 60,
                    username = "Rider",
                    notifyWatchersOnEnd = true,
                ).isSuccess
            )
            val trackingManager = TrackingManager()
            val emittedOutcomes = CopyOnWriteArrayList<RideEndOutcome>()
            val collector = launch {
                trackingManager.rideEndOutcome.collect { emittedOutcomes.add(it) }
            }
            // Give SharedFlow collector time to subscribe before emitting
            kotlinx.coroutines.yield()

            val injectedError = IllegalStateException("Injected Room write failure")
            val loggedErrors = mutableListOf<Throwable>()

            val result = coordinateRideEndFinalization(
                awaitPendingWrites = {},
                finalizeRide = { throw injectedError },
                shouldStopLiveShare = {
                    manager.state.value.status == LiveShareStatus.ACTIVE ||
                        manager.state.value.stopOnRideEnd
                },
                stopLiveShare = {
                    manager.stopSession(
                        reason = "Ride ended by user.",
                        stopKind = LiveShareStopKind.RIDER_CONFIRMED,
                        distanceKm = 3.5,
                    )
                },
                onSaveFailure = { error ->
                    loggedErrors.add(error)
                    trackingManager.emitRideEndOutcome(RideEndOutcome.SAVE_FAILED)
                },
            )
            kotlinx.coroutines.yield()
            collector.cancel()

            assertFalse(result.saveSucceeded)
            assertSame(injectedError, result.saveError)
            assertTrue(result.stopAttempted)
            assertEquals(listOf<Throwable>(injectedError), loggedErrors)
            assertEquals(listOf(RideEndOutcome.SAVE_FAILED), emittedOutcomes)
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertEquals(1, stopBodies.size)
            assertEquals("rider_confirmed", stopBodies[0].getString("stopKind"))
            assertTrue(stopBodies[0].getBoolean("notifyWatchersOnEnd"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun autoEnd_finalizeGpsProcessingException_surfacesSaveErrorAndStillPostsAutoDwellStop() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val server = startMockLiveShareServer("sess-auto-fail", stopBodies)
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "test-token" },
            )
            assertTrue(
                manager.startSession(
                    durationMinutes = 60,
                    username = "Rider",
                    notifyWatchersOnEnd = true,
                ).isSuccess
            )
            val trackingManager = TrackingManager()
            val emittedOutcomes = CopyOnWriteArrayList<RideEndOutcome>()
            val collector = launch {
                trackingManager.rideEndOutcome.collect { emittedOutcomes.add(it) }
            }
            kotlinx.coroutines.yield()

            val injectedError = ArithmeticException("Injected GPS post-processing failure")
            val loggedErrors = mutableListOf<Throwable>()

            val result = coordinateRideEndFinalization(
                awaitPendingWrites = {},
                finalizeRide = { throw injectedError },
                shouldStopLiveShare = {
                    manager.state.value.status == LiveShareStatus.ACTIVE ||
                        manager.state.value.stopOnRideEnd
                },
                stopLiveShare = {
                    manager.stopSession(
                        reason = "Ride auto-ended.",
                        stopKind = LiveShareStopKind.AUTO_DWELL_ENDED,
                        distanceKm = 2.1,
                    )
                },
                onSaveFailure = { error ->
                    loggedErrors.add(error)
                    trackingManager.emitRideEndOutcome(RideEndOutcome.SAVE_FAILED)
                },
            )
            kotlinx.coroutines.yield()
            collector.cancel()

            assertFalse(result.saveSucceeded)
            assertSame(injectedError, result.saveError)
            assertTrue(result.stopAttempted)
            assertEquals(listOf<Throwable>(injectedError), loggedErrors)
            assertEquals(listOf(RideEndOutcome.SAVE_FAILED), emittedOutcomes)
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertEquals(1, stopBodies.size)
            assertEquals("auto_dwell_ended", stopBodies[0].getString("stopKind"))
            assertFalse(stopBodies[0].getBoolean("notifyWatchersOnEnd"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun awaitPendingWritesFailure_surfacesSaveErrorAndStillStopsLiveShare() = runBlocking {
        val injectedError = RuntimeException("Injected pending write drain failure")
        var stopCalled = false
        var saveFailureSeen: Throwable? = null

        val result = coordinateRideEndFinalization(
            awaitPendingWrites = { throw injectedError },
            finalizeRide = { error("finalizeRide should not run after drain throws") },
            shouldStopLiveShare = { true },
            stopLiveShare = {
                stopCalled = true
                Result.success(Unit)
            },
            onSaveFailure = { saveFailureSeen = it },
        )

        assertFalse(result.saveSucceeded)
        assertSame(injectedError, saveFailureSeen)
        assertTrue(result.stopAttempted)
        assertTrue(stopCalled)
    }

    @Test
    fun happyPath_completesLocalSaveBeforeCallingStopLiveShare() = runBlocking {
        val order = mutableListOf<String>()

        val result = coordinateRideEndFinalization(
            awaitPendingWrites = { order.add("await") },
            finalizeRide = { order.add("finalize") },
            shouldStopLiveShare = { true },
            stopLiveShare = {
                order.add("stop")
                Result.success(Unit)
            },
            onSaveFailure = { error("unexpected save failure: $it") },
        )

        assertTrue(result.saveSucceeded)
        assertTrue(result.stopAttempted)
        assertEquals(listOf("await", "finalize", "stop"), order)
    }

    @Test
    fun stopLiveShareFailure_isIsolatedWithoutFailingLocalSaveOrThrowing() = runBlocking {
        val injectedStopError = RuntimeException("Injected /stop error")
        var stopFailureSeen: Throwable? = null

        val result = coordinateRideEndFinalization(
            awaitPendingWrites = {},
            finalizeRide = {},
            shouldStopLiveShare = { true },
            stopLiveShare = { throw injectedStopError },
            onSaveFailure = { error("unexpected save failure: $it") },
            onStopFailure = { stopFailureSeen = it },
        )

        assertTrue(result.saveSucceeded)
        assertTrue(result.stopAttempted)
        assertSame(injectedStopError, result.stopError)
        assertSame(injectedStopError, stopFailureSeen)
    }

    @Test
    fun manualStop_loopbackHttp500_recordsStopFailureOncePreservesSaveAndContinuesCleanup() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val server = startMockLiveShareServer("sess-manual-500", stopBodies, stopStatusCode = 500)
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "test-token" },
            )
            assertTrue(manager.startSession(durationMinutes = 60, username = "Rider").isSuccess)

            var rideSaved = false
            var cleanupRan = false
            val stopFailures = mutableListOf<Throwable>()
            val saveFailures = mutableListOf<Throwable>()

            val result = coordinateRideEndFinalization(
                awaitPendingWrites = {},
                finalizeRide = { rideSaved = true },
                shouldStopLiveShare = { manager.state.value.status == LiveShareStatus.ACTIVE },
                stopLiveShare = {
                    manager.stopSession(
                        reason = "Ride ended by user.",
                        stopKind = LiveShareStopKind.RIDER_CONFIRMED,
                        distanceKm = 4.0,
                    )
                },
                onSaveFailure = { saveFailures.add(it) },
                onStopFailure = { stopFailures.add(it) },
            )
            cleanupRan = true

            assertTrue(rideSaved)
            assertTrue(result.saveSucceeded)
            assertTrue(saveFailures.isEmpty())
            assertTrue(result.stopAttempted)
            assertEquals(1, stopFailures.size)
            assertSame(stopFailures[0], result.stopError)
            assertTrue(stopFailures[0].message.orEmpty().contains("500"))
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertEquals(1, stopBodies.size)
            assertEquals("rider_confirmed", stopBodies[0].getString("stopKind"))
            assertTrue(cleanupRan)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun autoEnd_loopbackHttp401_recordsStopFailureOncePreservesSaveAndContinuesCleanup() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val server = startMockLiveShareServer("sess-auto-401", stopBodies, stopStatusCode = 401)
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "test-token" },
            )
            assertTrue(manager.startSession(durationMinutes = 60, username = "Rider").isSuccess)

            var rideSaved = false
            var cleanupRan = false
            val stopFailures = mutableListOf<Throwable>()
            val saveFailures = mutableListOf<Throwable>()

            val result = coordinateRideEndFinalization(
                awaitPendingWrites = {},
                finalizeRide = { rideSaved = true },
                shouldStopLiveShare = { manager.state.value.status == LiveShareStatus.ACTIVE },
                stopLiveShare = {
                    manager.stopSession(
                        reason = "Ride auto-ended.",
                        stopKind = LiveShareStopKind.AUTO_DWELL_ENDED,
                        distanceKm = 1.8,
                    )
                },
                onSaveFailure = { saveFailures.add(it) },
                onStopFailure = { stopFailures.add(it) },
            )
            cleanupRan = true

            assertTrue(rideSaved)
            assertTrue(result.saveSucceeded)
            assertTrue(saveFailures.isEmpty())
            assertTrue(result.stopAttempted)
            assertEquals(1, stopFailures.size)
            assertTrue(stopFailures[0] is `in`.shvms.trackme.data.remote.LiveShareHttpException)
            assertSame(stopFailures[0], result.stopError)
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertEquals(1, stopBodies.size)
            assertEquals("auto_dwell_ended", stopBodies[0].getString("stopKind"))
            assertTrue(cleanupRan)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun cancellationException_isRethrownWithoutReportingSaveFailure() = runBlocking {
        var onSaveFailureCalled = false
        var stopCalled = false
        var caught: CancellationException? = null

        try {
            coordinateRideEndFinalization(
                awaitPendingWrites = {},
                finalizeRide = { throw CancellationException("cancelled") },
                shouldStopLiveShare = { true },
                stopLiveShare = {
                    stopCalled = true
                    Result.success(Unit)
                },
                onSaveFailure = { onSaveFailureCalled = true },
            )
        } catch (ce: CancellationException) {
            caught = ce
        }

        assertTrue(caught != null)
        assertFalse(onSaveFailureCalled)
        assertFalse(stopCalled)
    }

    @Test
    fun rideSaveFailedString_isTranslatedAcrossAllSupportedNonEnglishLocales() {
        val en = AppStrings()
        assertTrue(en.rideSaveFailed.isNotBlank())
        for (lang in SUPPORTED_LANGUAGE_CODES.filter { it != "en" }) {
            val localized = getAppStrings(lang)
            assertTrue("rideSaveFailed blank for $lang", localized.rideSaveFailed.isNotBlank())
            assertNotEquals("rideSaveFailed fell back to English for $lang", en.rideSaveFailed, localized.rideSaveFailed)
        }
    }

    private fun startMockLiveShareServer(
        sessionId: String,
        stopBodies: CopyOnWriteArrayList<JSONObject>,
        stopStatusCode: Int = 200,
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """
                {
                  "sessionId": "$sessionId",
                  "shareLink": "https://trackme.shvms.in/live/$sessionId",
                  "expiresAt": "$expiresAtIso",
                  "notifiedWatchersCount": 1
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/$sessionId/stop") { exchange ->
            val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            stopBodies.add(JSONObject(raw))
            val body = if (stopStatusCode == 200) {
                """{"success":true,"message":"Sharing stopped"}"""
            } else {
                """{"error":"stop_rejected"}"""
            }.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(stopStatusCode, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        return server
    }
}
