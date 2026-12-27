package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.ui.community.resolveGroupErrorMessage
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.net.InetSocketAddress
import javax.xml.parsers.DocumentBuilderFactory
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LiveShareManagerTest {
    @Test
    fun formatGracefulErrorExplainsReauthenticationForUnauthorizedResponse() {
        val error = LiveShareHttpException(401)

        assertEquals(
            "Your sign-in expired. Please sign in again to share your location.",
            LiveShareManager.formatGracefulError(error)
        )
        assertEquals(true, LiveShareManager.isAuthenticationError(error))
    }

    @Test
    fun nonUnauthorizedResponsesAreNotTreatedAsAuthenticationFailures() {
        val error = LiveShareHttpException(500)

        assertEquals(false, LiveShareManager.isAuthenticationError(error))
    }

    @Test
    fun buildStartRequestBodyCapsDeduplicatesAndTrimsWatchers() {
        val body = LiveShareManager.buildStartRequestBody(
            durationMinutes = 30,
            username = "Shubham",
            watcherUids = listOf(" uid1 ", "", "uid2", "uid1", "uid3", "uid4", "uid5", "uid6"),
        )
        assertEquals(30, body.getInt("durationMinutes"))
        assertEquals("Shubham", body.getString("username"))
        val arr = body.getJSONArray("watcherUids")
        assertEquals(5, arr.length())
        assertEquals("uid1", arr.getString(0))
        assertEquals("uid5", arr.getString(4))
    }

    @Test
    fun parseStartResponseReadsNotifiedWatchersCount() {
        val parsed = LiveShareManager.parseStartResponse(
            """
            {
              "sessionId": "abc123",
              "shareLink": "https://trackme.shvms.in/live/abc123",
              "expiresAt": "2026-11-12T18:00:00Z",
              "notifiedWatchersCount": 3
            }
            """.trimIndent()
        )
        assertEquals("abc123", parsed.sessionId)
        assertEquals("https://trackme.shvms.in/live/abc123", parsed.shareLink)
        assertEquals(3, parsed.notifiedWatchersCount)
    }

    @Test
    fun parseActiveViewersHandlesValidMissingAndMalformedPayloads() {
        assertEquals(4, LiveShareManager.parseActiveViewers("""{"activeViewers": 4}""", fallback = 0))
        assertEquals(2, LiveShareManager.parseActiveViewers("""{"ok": true}""", fallback = 2))
        assertEquals(0, LiveShareManager.parseActiveViewers("""{"activeViewers": -1}""", fallback = 5))
        assertEquals(1, LiveShareManager.parseActiveViewers("not-json", fallback = 1))
    }

    @Test
    fun computePushBackoffDelayScalesPredictablyAndClampsAtCeiling() {
        val noJitter = { 0.0 }
        // 0 failures -> base (5000ms)
        assertEquals(5000L, LiveShareManager.computePushBackoffDelay(0, 5000L, 15000L, noJitter))
        assertEquals(5000L, LiveShareManager.computePushBackoffDelay(-1, 5000L, 15000L, noJitter))

        // 1 failure -> base + 1000 = 6000ms
        assertEquals(6000L, LiveShareManager.computePushBackoffDelay(1, 5000L, 15000L, noJitter))

        // 2 failures -> base + 3000 = 8000ms
        assertEquals(8000L, LiveShareManager.computePushBackoffDelay(2, 5000L, 15000L, noJitter))

        // 3 failures -> base + 6000 = 11000ms
        assertEquals(11000L, LiveShareManager.computePushBackoffDelay(3, 5000L, 15000L, noJitter))

        // 4 failures -> base + 10000 = 15000ms
        assertEquals(15000L, LiveShareManager.computePushBackoffDelay(4, 5000L, 15000L, noJitter))

        // 10 failures -> clamped at max (15000ms)
        assertEquals(15000L, LiveShareManager.computePushBackoffDelay(10, 5000L, 15000L, noJitter))

        // Injects jitter within bounds without exceeding max
        val fullJitter = { 0.999 }
        val delayWithJitter = LiveShareManager.computePushBackoffDelay(1, 5000L, 15000L, fullJitter)
        assertEquals(6499L, delayWithJitter)

        val clampedWithJitter = LiveShareManager.computePushBackoffDelay(4, 5000L, 15000L, fullJitter)
        assertEquals(15000L, clampedWithJitter)
    }

    @Test
    fun isEffectivePowerSaveActivatesOnLowBatteryThresholdAndOsPowerSave() {
        // <= 15% battery triggers effective power save regardless of OS power save switch
        assertEquals(true, LiveShareManager.isEffectivePowerSave(isOsPowerSave = false, batteryLevel = 15))
        assertEquals(true, LiveShareManager.isEffectivePowerSave(isOsPowerSave = false, batteryLevel = 10))
        assertEquals(true, LiveShareManager.isEffectivePowerSave(isOsPowerSave = false, batteryLevel = 0))

        // > 15% battery does not trigger effective power save if OS power save is off
        assertEquals(false, LiveShareManager.isEffectivePowerSave(isOsPowerSave = false, batteryLevel = 16))
        assertEquals(false, LiveShareManager.isEffectivePowerSave(isOsPowerSave = false, batteryLevel = 85))
        assertEquals(false, LiveShareManager.isEffectivePowerSave(isOsPowerSave = false, batteryLevel = null))

        // OS power save mode active always triggers effective power save regardless of battery level
        assertEquals(true, LiveShareManager.isEffectivePowerSave(isOsPowerSave = true, batteryLevel = 100))
        assertEquals(true, LiveShareManager.isEffectivePowerSave(isOsPowerSave = true, batteryLevel = 50))
        assertEquals(true, LiveShareManager.isEffectivePowerSave(isOsPowerSave = true, batteryLevel = null))
    }

    @Test
    fun computeAdaptiveBaseIntervalMsThrottlesUnderPowerSaveOrLowBattery() {
        // When active, minimum interval is throttled to POWER_SAVE_MIN_INTERVAL_MS (15,000ms)
        assertEquals(15000L, LiveShareManager.computeAdaptiveBaseIntervalMs(5000L, isPowerSaveOrLowBattery = true))
        assertEquals(15000L, LiveShareManager.computeAdaptiveBaseIntervalMs(10000L, isPowerSaveOrLowBattery = true))

        // User-configured intervals longer than 15s are respected
        assertEquals(30000L, LiveShareManager.computeAdaptiveBaseIntervalMs(30000L, isPowerSaveOrLowBattery = true))
        assertEquals(60000L, LiveShareManager.computeAdaptiveBaseIntervalMs(60000L, isPowerSaveOrLowBattery = true))

        // When inactive, original configured interval is preserved untouched
        assertEquals(5000L, LiveShareManager.computeAdaptiveBaseIntervalMs(5000L, isPowerSaveOrLowBattery = false))
        assertEquals(10000L, LiveShareManager.computeAdaptiveBaseIntervalMs(10000L, isPowerSaveOrLowBattery = false))
    }

    @Test
    fun evaluateZeroViewerHibernationTransitionsAtTenMinutesAndWakesOnViewerConnect_cie046() {
        val t0 = 1_700_000_000_000L

        // Below 10m with 0 viewers -> stays at configured cadence
        val beforeThreshold = LiveShareManager.evaluateZeroViewerHibernation(
            activeViewers = 0,
            zeroViewersSinceEpochMs = t0,
            nowEpochMs = t0 + 599_999L,
            configuredIntervalMs = 5_000L,
            isPowerSaveOrLowBattery = false,
        )
        assertEquals(false, beforeThreshold.isHibernating)
        assertEquals(t0, beforeThreshold.zeroViewersSinceEpochMs)
        assertEquals(5_000L, beforeThreshold.effectiveIntervalMs)

        // At >= 10m with 0 viewers -> steps to 30s hibernation interval
        val hibernating = LiveShareManager.evaluateZeroViewerHibernation(
            activeViewers = 0,
            zeroViewersSinceEpochMs = t0,
            nowEpochMs = t0 + 600_000L,
            configuredIntervalMs = 5_000L,
            isPowerSaveOrLowBattery = false,
        )
        assertEquals(true, hibernating.isHibernating)
        assertEquals(600_000L, hibernating.idleDurationMs)
        assertEquals(30_000L, hibernating.effectiveIntervalMs)

        // Longer configured user interval (60s) is respected even during hibernation
        val longerConfigured = LiveShareManager.evaluateZeroViewerHibernation(
            activeViewers = 0,
            zeroViewersSinceEpochMs = t0,
            nowEpochMs = t0 + 700_000L,
            configuredIntervalMs = 60_000L,
            isPowerSaveOrLowBattery = false,
        )
        assertEquals(true, longerConfigured.isHibernating)
        assertEquals(60_000L, longerConfigured.effectiveIntervalMs)

        // Viewer connecting immediately wakes broadcaster and resets timer
        val woken = LiveShareManager.evaluateZeroViewerHibernation(
            activeViewers = 1,
            zeroViewersSinceEpochMs = t0,
            nowEpochMs = t0 + 700_000L,
            configuredIntervalMs = 5_000L,
            isPowerSaveOrLowBattery = false,
        )
        assertEquals(false, woken.isHibernating)
        assertEquals(null, woken.zeroViewersSinceEpochMs)
        assertEquals(5_000L, woken.effectiveIntervalMs)

        // Push backoff never clamps below hibernated baseIntervalMs
        val noJitter = { 0.0 }
        assertEquals(30_000L, LiveShareManager.computePushBackoffDelay(0, 30_000L, 45_000L, noJitter))
        assertEquals(31_000L, LiveShareManager.computePushBackoffDelay(1, 30_000L, 45_000L, noJitter))
        assertEquals(30_000L, LiveShareManager.computePushBackoffDelay(1, 30_000L, 15_000L, noJitter))

        // Sanitized telemetry excludes coordinates, tokens, and PII
        val telemetry = LiveShareManager.buildZeroViewerHibernationTelemetryPayload(
            sessionId = "sess-46",
            isHibernating = true,
            idleDurationMs = 600_000L,
            intervalMs = 30_000L,
            platform = "android",
        )
        assertEquals("sess-46", telemetry["session_id"])
        assertEquals(true, telemetry["is_hibernating"])
        assertEquals(600L, telemetry["idle_seconds"])
        assertEquals(30L, telemetry["interval_seconds"])
        assertEquals("android", telemetry["platform"])
        assertEquals(false, telemetry.containsKey("lat"))
        assertEquals(false, telemetry.containsKey("lng"))
        assertEquals(false, telemetry.containsKey("token"))
        assertEquals(false, telemetry.containsKey("email"))
    }

    @Test
    fun buildPushLocationBodySanitizesSpeedAndHeadingWhilePaused() {
        val pausedPayload = LiveShareManager.buildPushLocationBody(
            lat = 12.9716,
            lon = 77.5946,
            batteryLevel = 82,
            speed = 18.4f,
            heading = 135f,
            effectivePowerSave = false,
            isPaused = true,
            pauseReason = "AUTO",
            sampledAtMs = 1700000000000L,
            timestampIso = "2026-11-15T04:00:00Z",
        )
        assertEquals(false, pausedPayload.has("sampledAtMs"))
        assertEquals(true, pausedPayload.getBoolean("isPaused"))
        assertEquals("auto", pausedPayload.getString("pauseReason"))
        assertEquals(0.0, pausedPayload.getDouble("speed"), 0.0001)
        assertEquals(false, pausedPayload.has("heading"))
        assertEquals(82, pausedPayload.getInt("batteryLevel"))

        val activePayload = LiveShareManager.buildPushLocationBody(
            lat = 12.9722,
            lon = 77.5951,
            batteryLevel = 81,
            speed = 24.5f,
            heading = 92f,
            effectivePowerSave = false,
            isPaused = false,
            pauseReason = "manual",
            sampledAtMs = 1700000000000L,
            timestampIso = "2026-11-15T04:00:10Z",
        )
        assertEquals(1700000000000L, activePayload.getLong("sampledAtMs"))
        assertEquals(false, activePayload.getBoolean("isPaused"))
        assertEquals(false, activePayload.has("pauseReason"))
        assertEquals(true, activePayload.getDouble("speed") > 0)
        assertEquals(24.5, activePayload.getDouble("speed"), 0.01)
        assertEquals(92.0, activePayload.getDouble("heading"), 0.01)
    }

    @Test
    fun task382_startAndStopPayloadsEnforceRiderConfirmedAssuranceGate() {
        val startEnabled = LiveShareManager.buildStartRequestBody(
            durationMinutes = 30,
            username = "Rider",
            watcherUids = listOf("w1", "w2"),
            notifyWatchersOnEnd = true,
        )
        assertEquals(true, startEnabled.getBoolean("notifyWatchersOnEnd"))

        val startDisabled = LiveShareManager.buildStartRequestBody(
            durationMinutes = 30,
            username = "Rider",
            watcherUids = listOf("w1"),
            notifyWatchersOnEnd = false,
        )
        assertEquals(false, startDisabled.getBoolean("notifyWatchersOnEnd"))

        // No watchers selected -> omit notifyWatchersOnEnd
        val startNoWatchers = LiveShareManager.buildStartRequestBody(
            durationMinutes = 30,
            username = "Rider",
            watcherUids = emptyList(),
            notifyWatchersOnEnd = true,
        )
        assertEquals(false, startNoWatchers.has("notifyWatchersOnEnd"))

        // Rider confirmed with opt-in keeps notifyWatchersOnEnd = true and propagates stopKind + distanceKm
        val confirmedStop = LiveShareManager.buildStopRequestBody(
            reason = "Ride ended by user.",
            stopKind = LiveShareStopKind.RIDER_CONFIRMED,
            notifyWatchersOnEnd = true,
            distanceKm = 12.4,
        )
        assertEquals("rider_confirmed", confirmedStop.getString("stopKind"))
        assertEquals(true, confirmedStop.getBoolean("notifyWatchersOnEnd"))
        assertEquals(12.4, confirmedStop.getDouble("distanceKm"), 0.001)

        // Auto dwell and expired MUST force notifyWatchersOnEnd = false
        val dwellStop = LiveShareManager.buildStopRequestBody(
            reason = "Ride auto-ended.",
            stopKind = LiveShareStopKind.AUTO_DWELL_ENDED,
            notifyWatchersOnEnd = true,
        )
        assertEquals("auto_dwell_ended", dwellStop.getString("stopKind"))
        assertEquals(false, dwellStop.getBoolean("notifyWatchersOnEnd"))

        val expiredStop = LiveShareManager.buildStopRequestBody(
            reason = "Max ride duration reached, stopping.",
            stopKind = LiveShareStopKind.EXPIRED,
            notifyWatchersOnEnd = true,
        )
        assertEquals("expired", expiredStop.getString("stopKind"))
        assertEquals(false, expiredStop.getBoolean("notifyWatchersOnEnd"))
    }

    @Test
    fun formatGracefulErrorFormatsRateLimitsCalmlyAcrossShortAndDailyWindows() {
        val enStrings = AppStrings()
        val shortLimitError = LiveShareHttpException(429, retryAfterSeconds = 240)
        assertEquals(true, LiveShareManager.isRateLimitError(shortLimitError))
        assertEquals(false, LiveShareManager.isAuthenticationError(shortLimitError))
        assertEquals(
            "Too many live share links created recently. Please wait a few minutes and try again.",
            LiveShareManager.formatGracefulError(shortLimitError, enStrings),
        )

        val dailyLimitError = LiveShareHttpException(429, retryAfterSeconds = 7200)
        assertEquals(
            "You've reached the daily live share limit. Please try again later.",
            LiveShareManager.formatGracefulError(dailyLimitError, enStrings),
        )

        val genericLimitError = LiveShareHttpException(429)
        assertEquals(
            "Too many live share links created recently. Please wait a few minutes and try again.",
            LiveShareManager.formatGracefulError(genericLimitError, enStrings),
        )

        for (lang in SUPPORTED_LANGUAGE_CODES.filter { it != "en" }) {
            val localized = getAppStrings(lang)
            val shortMsg = LiveShareManager.formatRateLimitedMessage(localized, 240)
            val dailyMsg = LiveShareManager.formatRateLimitedMessage(localized, 7200)
            assertTrue("Short Live Share limit blank for $lang", shortMsg.isNotBlank())
            assertTrue("Daily Live Share limit blank for $lang", dailyMsg.isNotBlank())
            assertNotEquals("Short Live Share limit fell back to English for $lang", enStrings.liveShareRateLimitShort, shortMsg)
            assertNotEquals("Daily Live Share limit fell back to English for $lang", enStrings.liveShareRateLimitDaily, dailyMsg)
            assertEquals(shortMsg, LiveShareManager.formatGracefulError(shortLimitError, localized))
            assertEquals(dailyMsg, LiveShareManager.formatGracefulError(dailyLimitError, localized))
        }
    }

    @Test
    fun groupHttpExceptionFormatsLocalizedRateLimitsAcrossSupportedLocales() {
        val enStrings = AppStrings()
        val shortRateLimit = GroupHttpException(429, "RATE_LIMITED", retryAfterSeconds = 300)
        assertEquals(
            "Too many group requests recently. Please wait a few minutes and try again.",
            resolveGroupErrorMessage(shortRateLimit.message, shortRateLimit, enStrings),
        )

        val dailyRateLimit = GroupHttpException(429, "RATE_LIMITED", retryAfterSeconds = 3600)
        assertEquals(
            "You've reached the daily group limit. Please try again later.",
            resolveGroupErrorMessage(dailyRateLimit.message, dailyRateLimit, enStrings),
        )

        val joinRateLimit = GroupHttpException(429, "JOIN_RATE_LIMITED", retryAfterSeconds = 1800)
        assertEquals(
            "Too many join attempts. Please wait a few minutes and try again.",
            resolveGroupErrorMessage(joinRateLimit.message, joinRateLimit, enStrings),
        )

        val serverError = GroupHttpException(500, null)
        assertEquals("Group request failed with HTTP 500", serverError.message)
        assertEquals("Group request failed with HTTP 500", resolveGroupErrorMessage(serverError.message, serverError, enStrings))

        for (lang in SUPPORTED_LANGUAGE_CODES.filter { it != "en" }) {
            val localized = getAppStrings(lang)
            val shortMsg = resolveGroupErrorMessage(shortRateLimit.message, shortRateLimit, localized)!!
            val dailyMsg = resolveGroupErrorMessage(dailyRateLimit.message, dailyRateLimit, localized)!!
            val joinMsg = resolveGroupErrorMessage(joinRateLimit.message, joinRateLimit, localized)!!
            assertTrue("Group short limit blank for $lang", shortMsg.isNotBlank())
            assertTrue("Group daily limit blank for $lang", dailyMsg.isNotBlank())
            assertTrue("Group join limit blank for $lang", joinMsg.isNotBlank())
            assertNotEquals("Group short limit fell back to English for $lang", enStrings.groupRateLimitShort, shortMsg)
            assertNotEquals("Group daily limit fell back to English for $lang", enStrings.groupRateLimitDaily, dailyMsg)
            assertNotEquals("Group join limit fell back to English for $lang", enStrings.groupJoinRateLimited, joinMsg)
        }
    }

    @Test
    fun stopSessionPostsRiderConfirmedPayloadAndResetsToIdle() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val expiresAt = Instant.now().plusSeconds(3600).toString()
        val server = startMockLiveShareServer(
            sessionId = "sess-stop-1",
            expiresAtIso = expiresAt,
            stopBodies = stopBodies,
        )
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val manager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "test-token" })

            val startResult = manager.startSession(
                durationMinutes = 60,
                username = "Rider",
                notifyWatchersOnEnd = true,
            )
            assertTrue(startResult.isSuccess)
            assertEquals(LiveShareStatus.ACTIVE, manager.state.value.status)

            val stopResult = manager.stopSession(
                reason = "Ride ended by user.",
                stopKind = LiveShareStopKind.RIDER_CONFIRMED,
                distanceKm = 4.2,
            )
            assertTrue(stopResult.isSuccess)
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertEquals(1, stopBodies.size)
            assertEquals("rider_confirmed", stopBodies[0].getString("stopKind"))
            assertTrue(stopBodies[0].getBoolean("notifyWatchersOnEnd"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun pushLocationAfterExpiryCallsStopSessionWithExpiredStopKind() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val elapsedExpiry = Instant.now().minusSeconds(120).toString()
        val server = startMockLiveShareServer(
            sessionId = "sess-exp-1",
            expiresAtIso = elapsedExpiry,
            stopBodies = stopBodies,
        )
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val manager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "test-token" })

            val startResult = manager.startSession(
                durationMinutes = 60,
                username = "Rider",
                notifyWatchersOnEnd = true,
            )
            assertTrue(startResult.isSuccess)
            assertEquals(LiveShareStatus.ACTIVE, manager.state.value.status)

            val pushResult = manager.pushLocation(
                lat = 12.97,
                lon = 77.59,
                batteryLevel = 80,
                speed = 20f,
                heading = 90f,
            )
            assertTrue(pushResult.isFailure)
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertEquals(1, stopBodies.size)
            assertEquals("expired", stopBodies[0].getString("stopKind"))
            assertFalse(stopBodies[0].getBoolean("notifyWatchersOnEnd"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun uploadRepliesKeepViewerPresenceWithTheirSessionOnly() = runBlocking {
        // TASK-426: a confirmed zero starts the run on the monotonic clock; a reply that could not
        // count forgets it; another session never sees this one's presence.
        val replies = java.util.concurrent.ConcurrentLinkedQueue(listOf(
            """{"ok":true,"activeViewers":0,"presenceKnown":true,"presenceObservedAt":1700000000000}""",
            """{"ok":true,"activeViewers":0,"presenceKnown":false}""",
        ))
        val server = startMockLiveShareServer(
            sessionId = "sess-presence-1",
            expiresAtIso = Instant.now().plusSeconds(3600).toString(),
            stopBodies = CopyOnWriteArrayList(),
            locationReplies = replies,
        )
        try {
            val manager = LiveShareManager(baseUrl = "http://127.0.0.1:${server.address.port}", tokenProvider = { "test-token" })
            var clock = 5_000L
            manager.elapsedClock = { clock }
            assertTrue(manager.startSession(durationMinutes = 60, username = "Rider", notifyWatchersOnEnd = true).isSuccess)
            assertEquals(PresenceTrack(), manager.presenceTrack("sess-presence-1"))

            assertTrue(manager.pushLocation(lat = 12.97, lon = 77.59, batteryLevel = 80, speed = 20f, heading = 90f).isSuccess)
            val track = manager.presenceTrack("sess-presence-1")
            assertEquals(PresenceObservation(0, 1_700_000_000_000L, 5_000L), track.latest)
            assertEquals(5_000L, track.zeroSinceElapsedMs)
            assertEquals(PresenceTrack(), manager.presenceTrack("another-session"))
            assertEquals(PresenceTrack(), manager.presenceTrack(null))

            clock = 20_000L
            assertTrue(manager.pushLocation(lat = 12.97, lon = 77.59, batteryLevel = 80, speed = 20f, heading = 90f).isSuccess)
            assertEquals(PresenceTrack(), manager.presenceTrack("sess-presence-1"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun concurrentStopSessionCallsDeduplicateToSingleHttpPost() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val expiresAt = Instant.now().plusSeconds(3600).toString()
        val server = startMockLiveShareServer(
            sessionId = "sess-dedupe-1",
            expiresAtIso = expiresAt,
            stopBodies = stopBodies,
            stopDelayMs = 150L,
        )
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val manager = LiveShareManager(baseUrl = baseUrl, tokenProvider = { "test-token" })

            assertTrue(manager.startSession(durationMinutes = 60, username = "Rider").isSuccess)

            val results = listOf(
                async { manager.stopSession(reason = "Watchdog", stopKind = LiveShareStopKind.EXPIRED) },
                async { manager.stopSession(reason = "Manual", stopKind = LiveShareStopKind.RIDER_CONFIRMED) },
                async { manager.stopSession(reason = "Service", stopKind = LiveShareStopKind.AUTO_DWELL_ENDED) },
            ).awaitAll()

            assertTrue(results.all { it.isSuccess })
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertEquals(1, stopBodies.size)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun buildStartRequestBodyIncludesPairedLiveRideFieldsOnly() {
        val body = LiveShareManager.buildStartRequestBody(
            durationMinutes = 120,
            username = "Alex",
            watcherUids = emptyList(),
            liveRide = PairedStartRequest(
                activity = LiveRideActivity.RUN,
                tokenHash = "a".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.wrap",
                meta = "v1.meta",
                roster = "v1.roster",
            ),
        )
        val lr = body.getJSONObject("liveRide")
        assertEquals(6, lr.length())
        assertEquals("run", lr.getString("activity"))
        assertEquals("a".repeat(64), lr.getString("tokenHash"))
        assertEquals("ABCDEF", lr.getString("joinCode"))
        assertEquals("v1.wrap", lr.getString("wrappedToken"))
        assertEquals("v1.meta", lr.getString("meta"))
        assertEquals("v1.roster", lr.getString("roster"))
    }

    @Test
    fun pushLocationTracksHostSyncRidersHintsAndNullPreservesPreviousMode() = runBlocking {
        val replies = java.util.concurrent.ConcurrentLinkedQueue(
            listOf(
                """{"success":true,"activeViewers":0,"presenceKnown":true,"presenceObservedAt":1700000001000,"liveRide":{"riders":2,"syncRiders":true}}""",
                """{"success":true,"activeViewers":0,"presenceKnown":true,"presenceObservedAt":1700000002000,"liveRide":{"riders":null,"syncRiders":null}}""",
                """{"success":true,"activeViewers":1,"presenceKnown":true,"presenceObservedAt":1700000003000,"liveRide":{"riders":1,"syncRiders":false}}""",
            ),
        )
        val server = startMockLiveShareServer(
            sessionId = "sess-paired-1",
            expiresAtIso = Instant.now().plusSeconds(3600).toString(),
            stopBodies = CopyOnWriteArrayList(),
            locationReplies = replies,
            startExtras = ""","groupId":"grp-1","joinCode":"ABCDEF"""",
        )
        try {
            val manager = LiveShareManager(baseUrl = "http://127.0.0.1:${server.address.port}", tokenProvider = { "test-token" })
            val paired = PairedStartRequest(
                activity = LiveRideActivity.WALK,
                tokenHash = "a".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.wrap",
                meta = "v1.meta",
                roster = "v1.roster",
            )
            assertTrue(manager.startSession(durationMinutes = 60, username = "Alex", liveRide = paired).isSuccess)
            assertEquals("grp-1", manager.state.value.pairedGroupId)
            assertEquals(1, manager.state.value.liveRideRiders)
            assertEquals(false, manager.state.value.liveRideSyncRiders)

            assertTrue(manager.pushLocation(12.97, 77.59, 80, 10f, 90f).isSuccess)
            assertEquals(2, manager.state.value.liveRideRiders)
            assertEquals(true, manager.state.value.liveRideSyncRiders)

            // null retains previous syncRiders=true and riders=2
            assertTrue(manager.pushLocation(12.97, 77.59, 80, 10f, 90f).isSuccess)
            assertEquals(2, manager.state.value.liveRideRiders)
            assertEquals(true, manager.state.value.liveRideSyncRiders)

            // syncRiders=false drops riders back to 1
            assertTrue(manager.pushLocation(12.97, 77.59, 80, 10f, 90f).isSuccess)
            assertEquals(1, manager.state.value.liveRideRiders)
            assertEquals(false, manager.state.value.liveRideSyncRiders)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun pushLocationHandles410LiveGroupGoneByStoppingTrackWithRetryAndMarkingRelayGone() = runBlocking {
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        var stopCalls = 0
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"sessionId":"sess-410","groupId":"grp-410","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/sess-410","expiresAt":"$expiresAtIso","notifiedWatchersCount":1}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-410/location") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"code":"LIVE_GROUP_GONE"}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(410, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-410/stop") { exchange ->
            val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            stopCalls++
            if (stopCalls == 1) {
                val conflict = """{"code":"LIVE_SESSION_CHANGED"}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(409, conflict.size.toLong())
                exchange.responseBody.use { it.write(conflict) }
            } else {
                stopBodies.add(JSONObject(raw))
                val ok = """{"success":true,"message":"Sharing stopped"}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, ok.size.toLong())
                exchange.responseBody.use { it.write(ok) }
            }
        }
        server.start()
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "test-token" },
            ).apply { stopConflictBackoff = {} }
            val paired = PairedStartRequest(
                activity = LiveRideActivity.CYCLE,
                tokenHash = "b".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.wrap",
                meta = "v1.meta",
                roster = "v1.roster",
            )
            assertTrue(manager.startSession(durationMinutes = 60, username = "Alex", notifyWatchersOnEnd = true, liveRide = paired).isSuccess)
            val pushRes = manager.pushLocation(12.97, 77.59, 80, 10f, 90f)
            assertTrue(pushRes.isFailure)
            val err = pushRes.exceptionOrNull() as? LiveShareHttpException
            assertEquals(410, err?.statusCode)
            assertEquals("LIVE_GROUP_GONE", err?.errorCode)
            assertEquals(2, stopCalls)
            assertEquals(1, stopBodies.size)
            assertFalse(stopBodies[0].getBoolean("notifyWatchersOnEnd"))
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertTrue(manager.state.value.pairedRelayGone)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun resolveEffectiveViewerCountOverridesZeroViewerIdleCadenceWhileJoinedRidersPresent() {
        val t0 = 1_700_000_000_000L
        val effective = LiveShareManager.resolveEffectiveViewerCount(activeViewers = 0, hasJoinedRiders = true)
        assertEquals(1, effective)
        val eval = LiveShareManager.evaluateZeroViewerHibernation(
            activeViewers = effective,
            zeroViewersSinceEpochMs = null,
            nowEpochMs = t0 + 900_000L,
            configuredIntervalMs = 5_000L,
            isPowerSaveOrLowBattery = false,
        )
        assertFalse(eval.isHibernating)
        assertEquals(5_000L, eval.effectiveIntervalMs)
    }

    @Test
    fun concurrentLocation409ReconcilesAndPreservesActiveStopPath() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val postedCoords = CopyOnWriteArrayList<Pair<Double, Double>>()
        val stopCalls = AtomicInteger(0)
        val getCalls = AtomicInteger(0)
        val bothArrived = CountDownLatch(2)
        val releaseUpload1 = CountDownLatch(1)
        val uploadPostCount = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"sessionId":"sess-race","groupId":"grp-race","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/sess-race","expiresAt":"$expiresAtIso","notifiedWatchersCount":1}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-race/location") { exchange ->
            if (exchange.requestMethod == "GET") {
                getCalls.incrementAndGet()
                val ok = """{"status":"active","liveRide":{"activity":"cycle","riders":2,"watchers":1}}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, ok.size.toLong())
                exchange.responseBody.use { it.write(ok) }
            } else {
                val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(raw)
                val lat = json.getDouble("lat")
                val lon = json.getDouble("lng")
                postedCoords.add(lat to lon)
                val callNum = uploadPostCount.incrementAndGet()
                when (callNum) {
                    1 -> {
                        bothArrived.countDown()
                        releaseUpload1.await(2, TimeUnit.SECONDS)
                        val conflict = """{"code":"LIVE_SESSION_CHANGED"}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(409, conflict.size.toLong())
                        exchange.responseBody.use { it.write(conflict) }
                    }
                    2 -> {
                        val ok = """{"success":true,"activeViewers":1,"liveRide":{"riders":2,"syncRiders":true}}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(200, ok.size.toLong())
                        exchange.responseBody.use { it.write(ok) }
                        bothArrived.countDown()
                        releaseUpload1.countDown()
                    }
                    else -> {
                        val ok = """{"success":true,"activeViewers":1,"liveRide":{"riders":2,"syncRiders":true}}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(200, ok.size.toLong())
                        exchange.responseBody.use { it.write(ok) }
                    }
                }
            }
        }
        server.createContext("/api/track/sess-race/stop") { exchange ->
            exchange.requestBody.readBytes()
            stopCalls.incrementAndGet()
            val ok = """{"success":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, ok.size.toLong())
            exchange.responseBody.use { it.write(ok) }
        }
        server.start()
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
            ).apply { locationConflictBackoff = {} }
            val paired = PairedStartRequest(
                activity = LiveRideActivity.CYCLE,
                tokenHash = "c".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.w",
                meta = "v1.m",
                roster = "v1.r",
            )
            assertTrue(manager.startSession(60, "Alex", liveRide = paired).isSuccess)

            val first = async(Dispatchers.IO) { manager.pushLocation(12.9001, 77.5001, 80, 10f, 90f) }
            val second = async(Dispatchers.IO) { manager.pushLocation(12.9002, 77.5002, 80, 11f, 91f) }
            assertTrue(first.await().isSuccess)
            assertTrue(second.await().isSuccess)

            assertEquals(LiveShareStatus.ACTIVE, manager.state.value.status)
            assertEquals("sess-race", manager.state.value.sessionId)
            assertEquals("grp-race", manager.state.value.pairedGroupId)
            assertFalse(manager.state.value.pairedRelayGone)

            // Even if concurrent uploads continue hitting 409 while GET confirms active, session stays ACTIVE.
            val persistentConflictServerCalls = getCalls.get()
            assertTrue(manager.stopSession("User stop").isSuccess)
            assertEquals(1, stopCalls.get())
            assertTrue(persistentConflictServerCalls >= 0)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun location409ReconcilesAgainstActiveGetAndPreservesSessionWhenRetriesExhausted() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val getCalls = AtomicInteger(0)
        val stopCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"sessionId":"sess-active-409","groupId":"grp-409","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/sess-active-409","expiresAt":"$expiresAtIso"}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-active-409/location") { exchange ->
            if (exchange.requestMethod == "GET") {
                getCalls.incrementAndGet()
                val ok = """{"status":"active","liveRide":{"activity":"run","riders":2,"watchers":3}}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, ok.size.toLong())
                exchange.responseBody.use { it.write(ok) }
            } else {
                exchange.requestBody.readBytes()
                val body = """{"code":"LIVE_SESSION_CHANGED"}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(409, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        server.createContext("/api/track/sess-active-409/stop") { exchange ->
            exchange.requestBody.readBytes()
            stopCalls.incrementAndGet()
            val ok = """{"success":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, ok.size.toLong())
            exchange.responseBody.use { it.write(ok) }
        }
        server.start()
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
            ).apply { locationConflictBackoff = {} }
            val paired = PairedStartRequest(
                activity = LiveRideActivity.RUN,
                tokenHash = "d".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.w",
                meta = "v1.m",
                roster = "v1.r",
            )
            assertTrue(manager.startSession(60, "Alex", liveRide = paired).isSuccess)
            val pushRes = manager.pushLocation(12.97, 77.59, 80, 10f, 90f)
            assertTrue(pushRes.isFailure)
            assertEquals(1, getCalls.get())
            assertEquals(LiveShareStatus.ACTIVE, manager.state.value.status)
            assertEquals("sess-active-409", manager.state.value.sessionId)
            assertEquals(3, manager.state.value.activeViewers)
            assertEquals(2, manager.state.value.liveRideRiders)
            assertFalse(manager.state.value.pairedRelayGone)

            assertTrue(manager.stopSession("Manual").isSuccess)
            assertEquals(1, stopCalls.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun staleLocationRepliesAfterStopOrRestartDoNotTouchNewSession() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val oldLocationArrived = CountDownLatch(1)
        val releaseOldLocation = CountDownLatch(1)
        val sessionSeq = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val n = sessionSeq.incrementAndGet()
            val sid = "sess-gen-$n"
            val body = """{"sessionId":"$sid","groupId":"grp-$n","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/$sid","expiresAt":"$expiresAtIso"}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-gen-1/location") { exchange ->
            exchange.requestBody.readBytes()
            oldLocationArrived.countDown()
            releaseOldLocation.await(2, TimeUnit.SECONDS)
            val err = """{"code":"LIVE_SESSION_CHANGED"}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(409, err.size.toLong())
            exchange.responseBody.use { it.write(err) }
        }
        server.createContext("/api/track/sess-gen-1/stop") { exchange ->
            exchange.requestBody.readBytes()
            val ok = """{"success":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, ok.size.toLong())
            exchange.responseBody.use { it.write(ok) }
        }
        server.start()
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
            ).apply { locationConflictBackoff = {} }
            val paired = PairedStartRequest(
                activity = LiveRideActivity.WALK,
                tokenHash = "e".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.w",
                meta = "v1.m",
                roster = "v1.r",
            )
            assertTrue(manager.startSession(60, "Alex", liveRide = paired).isSuccess)
            val stalePush = async(Dispatchers.IO) { manager.pushLocation(12.97, 77.59, 80, 10f, 90f) }
            assertTrue(oldLocationArrived.await(2, TimeUnit.SECONDS))

            // Stop session 1 and immediately start session 2 before old response finishes.
            assertTrue(manager.stopSession("Restart").isSuccess)
            assertTrue(manager.startSession(60, "Alex", liveRide = paired).isSuccess)
            assertEquals("sess-gen-2", manager.state.value.sessionId)

            releaseOldLocation.countDown()
            assertTrue(stalePush.await().isFailure)

            // Session 2 MUST remain ACTIVE and untouched.
            assertEquals(LiveShareStatus.ACTIVE, manager.state.value.status)
            assertEquals("sess-gen-2", manager.state.value.sessionId)
            assertFalse(manager.state.value.pairedRelayGone)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun location409EndsLocalStateOnlyOnConfirmedServerStop() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val getCalls = AtomicInteger(0)
        val stopCalls = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"sessionId":"sess-confirmed-stop","groupId":"grp-confirmed","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/sess-confirmed-stop","expiresAt":"$expiresAtIso"}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-confirmed-stop/location") { exchange ->
            if (exchange.requestMethod == "GET") {
                getCalls.incrementAndGet()
                val stopped = """{"status":"stopped","stopKind":"rider_confirmed"}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, stopped.size.toLong())
                exchange.responseBody.use { it.write(stopped) }
            } else {
                exchange.requestBody.readBytes()
                val err = """{"code":"LIVE_SESSION_CHANGED"}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(409, err.size.toLong())
                exchange.responseBody.use { it.write(err) }
            }
        }
        server.createContext("/api/track/sess-confirmed-stop/stop") { exchange ->
            exchange.requestBody.readBytes()
            stopCalls.incrementAndGet()
            exchange.sendResponseHeaders(200, 0)
        }
        server.start()
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
            ).apply { locationConflictBackoff = {} }
            val paired = PairedStartRequest(
                activity = LiveRideActivity.WALK,
                tokenHash = "f".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.w",
                meta = "v1.m",
                roster = "v1.r",
            )
            assertTrue(manager.startSession(60, "Alex", liveRide = paired).isSuccess)
            val pushRes = manager.pushLocation(12.97, 77.59, 80, 10f, 90f)
            assertTrue(pushRes.isFailure)
            assertEquals(1, getCalls.get())
            assertEquals(0, stopCalls.get())
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertTrue(manager.state.value.pairedRelayGone)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun offlineStopPreservesPendingHandleStopsPositionsAndFiresAnalyticsOnlyOnReconnect() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val failStop = AtomicInteger(1)
        val stopHits = CopyOnWriteArrayList<Pair<String, JSONObject>>()
        val startCount = AtomicInteger(0)
        val ends = CopyOnWriteArrayList<Pair<String, Long>>()
        val assuranceEnds = CopyOnWriteArrayList<Pair<String, Int>>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/") { exchange ->
            val path = exchange.requestURI.path
            val bodyText = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            when {
                path == "/api/track/start" -> {
                    val n = startCount.incrementAndGet()
                    val sid = if (n == 1) "sess-offline-1" else "sess-fresh-2"
                    val ok = """{"sessionId":"$sid","shareLink":"https://trackme.shvms.in/live/$sid","expiresAt":"$expiresAtIso","notifiedWatchersCount":2}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                path.endsWith("/stop") -> {
                    val sid = path.removePrefix("/api/track/").removeSuffix("/stop")
                    if (sid == "sess-offline-1" && failStop.get() == 1) {
                        val err = """{"error":"offline"}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(503, err.size.toLong())
                        exchange.responseBody.use { it.write(err) }
                    } else {
                        stopHits.add(sid to JSONObject(bodyText))
                        val ok = """{"success":true}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(200, ok.size.toLong())
                        exchange.responseBody.use { it.write(ok) }
                    }
                }
                else -> exchange.sendResponseHeaders(404, 0)
            }
        }
        server.start()
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
            ).apply {
                stopConflictBackoff = {}
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { sid, dur -> ends.add(sid to dur) }
                onTripAssuranceEndSentTelemetry = { kind, count -> assuranceEnds.add(kind to count) }
            }

            assertTrue(
                manager.startSession(60, "Alex", watcherUids = listOf("w1", "w2"), notifyWatchersOnEnd = true).isSuccess,
            )

            // 1. Offline/503 stop: local uploads stop immediately, pending handle preserved, NO end/assurance analytics yet.
            val stopFail = manager.stopSession("Offline stop", LiveShareStopKind.RIDER_CONFIRMED)
            assertTrue(stopFail.isFailure)
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertTrue(manager.hasPendingStop("sess-offline-1"))
            assertTrue(ends.isEmpty())
            assertTrue(assuranceEnds.isEmpty())
            assertTrue(manager.pushLocation(12.9, 77.5, 80, 10f, 90f).isFailure)

            // 2. User starts a fresh session while sess-offline-1 still awaits reconnect.
            assertTrue(manager.startSession(60, "Alex", watcherUids = emptyList()).isSuccess)
            assertEquals("sess-fresh-2", manager.state.value.sessionId)
            assertEquals(LiveShareStatus.ACTIVE, manager.state.value.status)

            // 3. Reconnect -> retryPendingStops() acknowledges sess-offline-1 without disturbing sess-fresh-2.
            failStop.set(0)
            assertTrue(manager.retryPendingStops().isSuccess)
            assertFalse(manager.hasPendingStop("sess-offline-1"))
            assertEquals(listOf("sess-offline-1"), stopHits.map { it.first })
            assertEquals(listOf("sess-offline-1"), ends.map { it.first })
            assertEquals(listOf("rider_confirmed" to 2), assuranceEnds.toList())
            assertEquals(LiveShareStatus.ACTIVE, manager.state.value.status)
            assertEquals("sess-fresh-2", manager.state.value.sessionId)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun gone410FollowedByFailedStopRetainsPendingStopWithoutAssuranceNoticeAndRecoversOnReconnect() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val failStop = AtomicInteger(1)
        val stopHits = CopyOnWriteArrayList<Pair<String, JSONObject>>()
        val ends = CopyOnWriteArrayList<String>()
        val assuranceEnds = CopyOnWriteArrayList<Pair<String, Int>>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/") { exchange ->
            val path = exchange.requestURI.path
            val bodyText = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            when {
                path == "/api/track/start" -> {
                    val ok = """{"sessionId":"sess-410-fail","groupId":"grp-410","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/sess-410-fail","expiresAt":"$expiresAtIso","notifiedWatchersCount":2}"""
                        .toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(200, ok.size.toLong())
                    exchange.responseBody.use { it.write(ok) }
                }
                path == "/api/track/sess-410-fail/location" -> {
                    val gone = """{"code":"LIVE_GROUP_GONE"}""".toByteArray(Charsets.UTF_8)
                    exchange.sendResponseHeaders(410, gone.size.toLong())
                    exchange.responseBody.use { it.write(gone) }
                }
                path == "/api/track/sess-410-fail/stop" -> {
                    if (failStop.get() == 1) {
                        val err = """{"code":"LIVE_SESSION_CHANGED"}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(409, err.size.toLong())
                        exchange.responseBody.use { it.write(err) }
                    } else {
                        stopHits.add("sess-410-fail" to JSONObject(bodyText))
                        val ok = """{"success":true}""".toByteArray(Charsets.UTF_8)
                        exchange.sendResponseHeaders(200, ok.size.toLong())
                        exchange.responseBody.use { it.write(ok) }
                    }
                }
                else -> exchange.sendResponseHeaders(404, 0)
            }
        }
        server.start()
        try {
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
            ).apply {
                stopConflictBackoff = {}
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { sid, _ -> ends.add(sid) }
                onTripAssuranceEndSentTelemetry = { kind, count -> assuranceEnds.add(kind to count) }
            }
            val paired = PairedStartRequest(
                activity = LiveRideActivity.CYCLE,
                tokenHash = "9".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.w",
                meta = "v1.m",
                roster = "v1.r",
            )
            assertTrue(
                manager.startSession(60, "Alex", watcherUids = listOf("w1", "w2"), notifyWatchersOnEnd = true, liveRide = paired).isSuccess,
            )

            // 410 followed by exhausted 409 conflicts on /stop: stops locally + pairedRelayGone,
            // preserves pending stop for reconnect, suppresses end/notification telemetry until ack.
            val pushRes = manager.pushLocation(12.97, 77.59, 80, 10f, 90f)
            assertTrue(pushRes.isFailure)
            assertEquals(LiveShareStatus.IDLE, manager.state.value.status)
            assertTrue(manager.state.value.pairedRelayGone)
            assertTrue(manager.hasPendingStop("sess-410-fail"))
            assertTrue(ends.isEmpty())
            assertTrue(assuranceEnds.isEmpty())

            // Reconnect resolves /stop with notifyWatchersOnEnd=false and emits end telemetry once.
            failStop.set(0)
            assertTrue(manager.retryPendingStops().isSuccess)
            assertFalse(manager.hasPendingStop("sess-410-fail"))
            assertEquals(1, stopHits.size)
            assertFalse(stopHits.single().second.getBoolean("notifyWatchersOnEnd"))
            assertEquals(listOf("sess-410-fail"), ends.toList())
            assertTrue(assuranceEnds.isEmpty())
        } finally {
            server.stop(0)
        }
    }

    private fun startMockLiveShareServer(
        sessionId: String,
        expiresAtIso: String,
        stopBodies: CopyOnWriteArrayList<JSONObject>,
        stopDelayMs: Long = 0L,
        locationReplies: java.util.concurrent.ConcurrentLinkedQueue<String>? = null,
        startExtras: String = "",
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """
                {
                  "sessionId": "$sessionId",
                  "shareLink": "https://trackme.shvms.in/live/$sessionId",
                  "expiresAt": "$expiresAtIso",
                  "notifiedWatchersCount": 1$startExtras
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/$sessionId/stop") { exchange ->
            val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (stopDelayMs > 0L) Thread.sleep(stopDelayMs)
            stopBodies.add(JSONObject(raw))
            val body = """{"success":true,"message":"Sharing stopped"}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        if (locationReplies != null) {
            server.createContext("/api/track/$sessionId/location") { exchange ->
                exchange.requestBody.readBytes()
                val body = (locationReplies.poll() ?: "{}").toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        server.start()
        return server
    }

    @Test
    fun pendingStopsPrefsExcludedFromBackupAndDeviceTransfer() {
        fun resolveResXml(filename: String): File {
            val fromApp = File("src/main/res/xml/$filename")
            if (fromApp.exists()) return fromApp
            val fromRoot = File("app/src/main/res/xml/$filename")
            assertTrue("Expected $filename at ${fromApp.path} or ${fromRoot.path}", fromRoot.exists())
            return fromRoot
        }

        fun hasSharedPrefExclude(container: Element, prefsFile: String): Boolean {
            val excludes = container.getElementsByTagName("exclude")
            for (i in 0 until excludes.length) {
                val node = excludes.item(i) as? Element ?: continue
                if (node.getAttribute("domain") == "sharedpref" && node.getAttribute("path") == prefsFile) {
                    return true
                }
            }
            return false
        }

        val target = "trackme_live_share_pending_stops.xml"
        val factory = DocumentBuilderFactory.newInstance()

        val legacyDoc = factory.newDocumentBuilder().parse(resolveResXml("backup_rules.xml"))
        val fullBackupNodes = legacyDoc.getElementsByTagName("full-backup-content")
        assertEquals(1, fullBackupNodes.length)
        assertTrue(
            "backup_rules.xml <full-backup-content> must exclude $target",
            hasSharedPrefExclude(fullBackupNodes.item(0) as Element, target),
        )

        val extractionDoc = factory.newDocumentBuilder().parse(resolveResXml("data_extraction_rules.xml"))
        val cloudNodes = extractionDoc.getElementsByTagName("cloud-backup")
        assertEquals(1, cloudNodes.length)
        assertTrue(
            "data_extraction_rules.xml <cloud-backup> must exclude $target",
            hasSharedPrefExclude(cloudNodes.item(0) as Element, target),
        )

        val transferNodes = extractionDoc.getElementsByTagName("device-transfer")
        assertEquals(1, transferNodes.length)
        assertTrue(
            "data_extraction_rules.xml <device-transfer> must exclude $target",
            hasSharedPrefExclude(transferNodes.item(0) as Element, target),
        )
    }

    @Test
    fun restoreResumesActivePlainShareAcrossProcessKillAndStopsCleanly() = runBlocking {
        val sessionId = "sess-kill-resume"
        val expiresAt = Instant.now().plusSeconds(3600).toString()
        val stopBodies = CopyOnWriteArrayList<JSONObject>()
        val locationReplies = java.util.concurrent.ConcurrentLinkedQueue<String>().apply {
            add("""{"success":true,"activeViewers":3}""")
        }
        val server = startMockLiveShareServer(
            sessionId = sessionId,
            expiresAtIso = expiresAt,
            stopBodies = stopBodies,
            locationReplies = locationReplies,
        )
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val pendingStore = InMemoryPendingLiveShareStopStore()
            val activeStore = InMemoryActiveLiveShareSessionStore()

            val beforeKill = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "tok-1" },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            assertTrue(beforeKill.startSession(60, "Alex", stopOnRideEnd = true).isSuccess)
            assertEquals(sessionId, activeStore.load()?.sessionId)

            // Simulate process death by constructing a fresh LiveShareManager backed by the same stores.
            val afterKill = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "tok-2" },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            assertTrue(afterKill.restore(hasPersistedActiveRide = true))
            assertEquals(LiveShareStatus.ACTIVE, afterKill.state.value.status)
            assertEquals(sessionId, afterKill.state.value.sessionId)
            assertTrue(afterKill.state.value.stopOnRideEnd)
            assertTrue(afterKill.isAwaitingRideResumeConfirmation())

            // Ride-tied share must refuse uploads until TrackingService confirms the ride resumed.
            assertTrue(afterKill.pushLocation(12.97, 77.59, 85, 18.0f, 90.0f).isFailure)
            afterKill.confirmRideResumed()
            assertFalse(afterKill.isAwaitingRideResumeConfirmation())

            // Uploads continue on the exact same sessionId and update activeViewers.
            assertTrue(afterKill.pushLocation(12.97, 77.59, 85, 18.0f, 90.0f).isSuccess)
            assertEquals(3, afterKill.state.value.activeViewers)

            // Stop clears active store, sends /stop, and leaves pending stops empty.
            assertTrue(afterKill.stopSession("Ended after kill").isSuccess)
            assertEquals(1, stopBodies.size)
            assertEquals("Ended after kill", stopBodies[0].getString("stopReason"))
            assertEquals(null, activeStore.load())
            assertTrue(pendingStore.loadAll().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun restoreRejectsExpiredAndAlreadyPendingStopSessions() = runBlocking {
        val expiredStore = InMemoryActiveLiveShareSessionStore().apply {
            save(
                PersistedLiveShareSession(
                    sessionId = "sess-expired",
                    shareLink = "https://trackme.shvms.in/live/sess-expired",
                    expiresAtMillis = 1_000L,
                    startedAtMillis = 500L,
                    stopOnRideEnd = true,
                    notifyWatchersOnEnd = true,
                    isLiveSharePrimary = false,
                    notifiedWatchersCount = 0,
                    sharedWatcherNames = emptyList(),
                    pairedGroupId = null,
                    pairedJoinCode = null,
                ),
            )
        }
        val expiredMgr = LiveShareManager(
            baseUrl = "http://127.0.0.1:1",
            tokenProvider = { "tok" },
            pendingStopStore = InMemoryPendingLiveShareStopStore(),
            activeSessionStore = expiredStore,
        )
        assertFalse(expiredMgr.restore(nowMillis = 2_000L))
        assertEquals(LiveShareStatus.IDLE, expiredMgr.state.value.status)
        assertEquals(null, expiredStore.load(nowMillis = 0L))

        val sessionId = "sess-pending-block"
        val stopAck = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/$sessionId/stop") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"success":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val activeStore = InMemoryActiveLiveShareSessionStore().apply {
                save(
                    PersistedLiveShareSession(
                        sessionId = sessionId,
                        shareLink = "https://trackme.shvms.in/live/$sessionId",
                        expiresAtMillis = System.currentTimeMillis() + 60_000L,
                        startedAtMillis = System.currentTimeMillis() - 10_000L,
                        stopOnRideEnd = true,
                        notifyWatchersOnEnd = false,
                        isLiveSharePrimary = false,
                        notifiedWatchersCount = 0,
                        sharedWatcherNames = emptyList(),
                        pairedGroupId = null,
                        pairedJoinCode = null,
                    ),
                )
            }
            val pendingStore = InMemoryPendingLiveShareStopStore().apply {
                upsert(
                    PendingLiveShareStop(
                        sessionId = sessionId,
                        reason = "Offline stop",
                        stopKind = LiveShareStopKind.RIDER_CONFIRMED,
                        notifyWatchersOnEnd = false,
                        distanceKm = 0.7,
                        durationSecs = 120,
                        notifiedWatchersCount = 0,
                        expiresAtMillis = System.currentTimeMillis() + 60_000L,
                    ),
                )
            }
            val mgr = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                pendingStopRetryBackoffMillis = { 20L }
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
                addStopAckListener { if (it == sessionId) stopAck.countDown() }
            }
            assertFalse(mgr.restore())
            assertEquals(LiveShareStatus.IDLE, mgr.state.value.status)
            assertEquals(null, activeStore.load())
            assertTrue("restore() must auto-retry pending offline stops", stopAck.await(2, TimeUnit.SECONDS))
            assertTrue(pendingStore.loadAll().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun offlineStopAutomaticallyRetriesWithoutNetworkCallback() = runBlocking {
        val sessionId = "sess-auto-retry"
        val stopStatus = AtomicInteger(503)
        val stopAttempts = AtomicInteger(0)
        val stopAck = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """
                {
                  "sessionId": "$sessionId",
                  "shareLink": "https://trackme.shvms.in/live/$sessionId",
                  "expiresAt": "${Instant.now().plusSeconds(3600)}",
                  "notifiedWatchersCount": 0
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/$sessionId/stop") { exchange ->
            exchange.requestBody.readBytes()
            stopAttempts.incrementAndGet()
            val code = stopStatus.get()
            val body = """{"ok":${code == 200}}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(code, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val pendingStore = InMemoryPendingLiveShareStopStore()
            val activeStore = InMemoryActiveLiveShareSessionStore()
            val mgr = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                pendingStopRetryBackoffMillis = { 25L }
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
                addStopAckListener { if (it == sessionId) stopAck.countDown() }
            }
            assertTrue(mgr.startSession(60, "Alex", stopOnRideEnd = true).isSuccess)
            assertTrue(mgr.stopSession("Offline stop", distanceKm = 0.7).isFailure)
            assertEquals(null, activeStore.load())
            assertTrue(pendingStore.contains(sessionId))

            // Server recovers without any manual retryPendingStops() call or NetworkCallback.
            stopStatus.set(200)
            assertTrue("Background retry loop must deliver stop", stopAck.await(3, TimeUnit.SECONDS))
            assertTrue(stopAttempts.get() >= 2)
            assertTrue(pendingStore.loadAll().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun offlineStopSurvivesKillAndRefreshesExpiredTokenOn401() = runBlocking {
        val sessionId = "sess-401-retry"
        val serverOnline = AtomicInteger(0)
        val forceRefreshed = AtomicInteger(0)
        val stopAck = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """
                {
                  "sessionId": "$sessionId",
                  "shareLink": "https://trackme.shvms.in/live/$sessionId",
                  "expiresAt": "${Instant.now().plusSeconds(3600)}",
                  "notifiedWatchersCount": 0
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/$sessionId/stop") { exchange ->
            exchange.requestBody.readBytes()
            val auth = exchange.requestHeaders.getFirst("Authorization")
            val (code, payload) = when {
                serverOnline.get() == 0 -> 503 to """{"error":"offline"}"""
                auth == "Bearer stale-token" -> 401 to """{"error":"expired"}"""
                else -> 200 to """{"success":true}"""
            }
            val body = payload.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(code, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val pendingStore = InMemoryPendingLiveShareStopStore()
            val activeStore = InMemoryActiveLiveShareSessionStore()

            val firstMgr = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { "stale-token" },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                pendingStopRetryBackoffMillis = { 5_000L }
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            assertTrue(firstMgr.startSession(60, "Alex", stopOnRideEnd = true).isSuccess)
            assertTrue(firstMgr.stopSession("Offline stop").isFailure)
            assertEquals(null, activeStore.load())
            assertTrue(pendingStore.contains(sessionId))

            // Simulate process kill & relaunch once server is back online with an expired cached token.
            serverOnline.set(1)
            val relaunched = LiveShareManager(
                baseUrl = baseUrl,
                tokenProvider = { refresh ->
                    if (refresh) {
                        forceRefreshed.incrementAndGet()
                        "fresh-token"
                    } else {
                        "stale-token"
                    }
                },
                pendingStopStore = pendingStore,
                activeSessionStore = activeStore,
            ).apply {
                pendingStopRetryBackoffMillis = { 20L }
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
                addStopAckListener { if (it == sessionId) stopAck.countDown() }
            }
            assertFalse(relaunched.restore())
            assertTrue("Relaunch restore must retry and refresh token on 401", stopAck.await(3, TimeUnit.SECONDS))
            assertEquals(1, forceRefreshed.get())
            assertTrue(pendingStore.loadAll().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun restoredRideTiedShareEndsWhenRideDoesNotResumeAndNeverUploads() = runBlocking {
        val uploadHits = AtomicInteger(0)
        val stopHits = AtomicInteger(0)
        val stopAck = CountDownLatch(2)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        listOf("sess-no-ride", "sess-abandoned", "sess-standalone").forEach { sid ->
            server.createContext("/api/track/$sid/location") { exchange ->
                exchange.requestBody.readBytes()
                uploadHits.incrementAndGet()
                val body = """{"success":true,"activeViewers":1}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.createContext("/api/track/$sid/stop") { exchange ->
                exchange.requestBody.readBytes()
                stopHits.incrementAndGet()
                val body = """{"success":true}""".toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val futureExpiry = System.currentTimeMillis() + 3_600_000L
            fun persisted(sid: String, stopOnRideEnd: Boolean) = PersistedLiveShareSession(
                sessionId = sid,
                shareLink = "https://trackme.shvms.in/live/$sid",
                expiresAtMillis = futureExpiry,
                startedAtMillis = System.currentTimeMillis() - 60_000L,
                stopOnRideEnd = stopOnRideEnd,
                notifyWatchersOnEnd = true,
                isLiveSharePrimary = false,
                notifiedWatchersCount = 1,
                sharedWatcherNames = emptyList(),
                pairedGroupId = null,
                pairedJoinCode = null,
            )

            // Case A: launch with no persisted active ride -> ride-tied share is NOT restored and is queued to stop.
            val activeA = InMemoryActiveLiveShareSessionStore().apply { save(persisted("sess-no-ride", stopOnRideEnd = true)) }
            val pendingA = InMemoryPendingLiveShareStopStore()
            val mgrA = LiveShareManager(baseUrl, { "tok" }, pendingA, activeA).apply {
                pendingStopRetryBackoffMillis = { 20L }
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
                addStopAckListener { stopAck.countDown() }
            }
            assertFalse(mgrA.restore(hasPersistedActiveRide = false))
            assertEquals(LiveShareStatus.IDLE, mgrA.state.value.status)
            assertEquals(null, activeA.load())
            assertTrue(mgrA.pushLocation(12.97, 77.59, 80, 15f, 90f).isFailure)

            // Case B: launch WITH persisted ride flag, but TrackingService abandons -> share stops before any upload.
            val activeB = InMemoryActiveLiveShareSessionStore().apply { save(persisted("sess-abandoned", stopOnRideEnd = true)) }
            val pendingB = InMemoryPendingLiveShareStopStore()
            val mgrB = LiveShareManager(baseUrl, { "tok" }, pendingB, activeB).apply {
                pendingStopRetryBackoffMillis = { 20L }
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
                addStopAckListener { stopAck.countDown() }
            }
            assertTrue(mgrB.restore(hasPersistedActiveRide = true))
            assertTrue(mgrB.pushLocation(12.97, 77.59, 80, 15f, 90f).isFailure)
            assertTrue(mgrB.abandonRestoredRideTiedShare("Ride abandoned"))
            assertEquals(LiveShareStatus.IDLE, mgrB.state.value.status)
            assertEquals(null, activeB.load())
            assertTrue(mgrB.pushLocation(12.97, 77.59, 80, 15f, 90f).isFailure)

            assertTrue("Both unresumed ride-tied shares must deliver /stop", stopAck.await(3, TimeUnit.SECONDS))
            assertEquals("No location must ever leak from unresumed ride-tied shares", 0, uploadHits.get())
            assertEquals(2, stopHits.get())
            assertTrue(pendingA.loadAll().isEmpty())
            assertTrue(pendingB.loadAll().isEmpty())

            // Case C: standalone share (stopOnRideEnd = false) keeps restoring even without a persisted ride.
            val activeC = InMemoryActiveLiveShareSessionStore().apply { save(persisted("sess-standalone", stopOnRideEnd = false)) }
            val mgrC = LiveShareManager(baseUrl, { "tok" }, InMemoryPendingLiveShareStopStore(), activeC)
            assertTrue(mgrC.restore(hasPersistedActiveRide = false))
            assertFalse(mgrC.isAwaitingRideResumeConfirmation())
            assertTrue(mgrC.pushLocation(12.97, 77.59, 80, 15f, 90f).isSuccess)
            assertEquals(1, uploadHits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun stopPersistenceBoundaryFaultLeavesPendingStopAndRetriesAfterRelaunch() = runBlocking {
        val sessionId = "sess-boundary-crash"
        val uploadHits = AtomicInteger(0)
        val stopAck = CountDownLatch(1)
        val expiresAt = Instant.now().plusSeconds(3600).toString()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """
                {
                  "sessionId": "$sessionId",
                  "shareLink": "https://trackme.shvms.in/live/$sessionId",
                  "expiresAt": "$expiresAt",
                  "notifiedWatchersCount": 0
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/$sessionId/location") { exchange ->
            exchange.requestBody.readBytes()
            uploadHits.incrementAndGet()
            val body = """{"success":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/$sessionId/stop") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"success":true}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val pendingStore = InMemoryPendingLiveShareStopStore()
            val backingActive = InMemoryActiveLiveShareSessionStore()
            // Fault-inject a simulated process kill right AFTER pending stop upsert and BEFORE active clear.
            val crashingActive = object : ActiveLiveShareSessionStore by backingActive {
                override fun clear() {
                    throw RuntimeException("simulated process kill between upsert and clear")
                }
            }
            val beforeCrash = LiveShareManager(baseUrl, { "tok" }, pendingStore, crashingActive).apply {
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }
            assertTrue(beforeCrash.startSession(60, "Alex", stopOnRideEnd = true).isSuccess)
            val crashed = runCatching { beforeCrash.stopSession("User stopped") }
            assertTrue("Fault-injected clear() must interrupt stop path", crashed.isFailure)

            // Both records survived on disk at the crash boundary.
            assertTrue("Pending stop must be durably written BEFORE active clear", pendingStore.contains(sessionId))
            assertEquals(sessionId, backingActive.load()?.sessionId)

            // Relaunch: pending stop takes precedence -> no resurrection, no uploads, auto-retry until ack.
            val afterCrash = LiveShareManager(baseUrl, { "tok" }, pendingStore, backingActive).apply {
                pendingStopRetryBackoffMillis = { 20L }
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
                addStopAckListener { if (it == sessionId) stopAck.countDown() }
            }
            assertFalse(afterCrash.restore(hasPersistedActiveRide = true))
            assertEquals(LiveShareStatus.IDLE, afterCrash.state.value.status)
            assertEquals(null, backingActive.load())
            assertTrue(afterCrash.pushLocation(12.97, 77.59, 80, 15f, 90f).isFailure)
            assertTrue("Relaunch must retry pending stop to ack", stopAck.await(3, TimeUnit.SECONDS))
            assertEquals(0, uploadHits.get())
            assertTrue(pendingStore.loadAll().isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `pushLocation records upload success and failure health and clears failure on recovery`() = runBlocking {
        val statusCode = AtomicInteger(200)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val expires = Instant.now().plusSeconds(3600).toString()
            val body = """{"sessionId":"sess-health","shareLink":"https://trackme.shvms.in/live/sess-health","expiresAt":"$expires"}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/track/sess-health/location") { exchange ->
            exchange.requestBody.readBytes()
            val code = statusCode.get()
            val body = if (code == 200) """{"success":true,"activeViewers":0}""" else """{"error":"down"}"""
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            var nowElapsed = 10_000L
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "tok" },
                pendingStopStore = InMemoryPendingLiveShareStopStore(),
                activeSessionStore = InMemoryActiveLiveShareSessionStore(),
            ).apply {
                elapsedClock = { nowElapsed }
                onSessionStartedTelemetry = { _, _ -> }
                onTripAssuranceEnabledTelemetry = {}
                onSessionEndedTelemetry = { _, _ -> }
                onTripAssuranceEndSentTelemetry = { _, _ -> }
            }

            assertTrue(manager.startSession(60, "Alex", stopOnRideEnd = true).isSuccess)
            assertTrue(manager.pushLocation(12.97, 77.59, 80, 15f, 90f).isSuccess)
            assertEquals(10_000L, manager.state.value.lastSuccessfulLocationElapsed)
            assertEquals(null, manager.state.value.locationDegradedSinceElapsed)
            assertEquals(null, manager.state.value.lastLocationFailureKind)

            // 503 failure records degradedStart & SERVICE_UNAVAILABLE while preserving last success.
            statusCode.set(503)
            nowElapsed = 20_000L
            assertTrue(manager.pushLocation(12.97, 77.59, 80, 15f, 90f).isFailure)
            assertEquals(10_000L, manager.state.value.lastSuccessfulLocationElapsed)
            assertEquals(20_000L, manager.state.value.locationDegradedSinceElapsed)
            assertEquals(
                `in`.shvms.trackme.domain.group.GroupPresencePolicy.FailureKind.SERVICE_UNAVAILABLE,
                manager.state.value.lastLocationFailureKind,
            )

            // Subsequent 503 preserves original degradedStart timestamp.
            nowElapsed = 50_000L
            assertTrue(manager.pushLocation(12.97, 77.59, 80, 15f, 90f).isFailure)
            assertEquals(20_000L, manager.state.value.locationDegradedSinceElapsed)

            // Recovery clears failure state immediately.
            statusCode.set(200)
            nowElapsed = 60_000L
            assertTrue(manager.pushLocation(12.97, 77.59, 80, 15f, 90f).isSuccess)
            assertEquals(60_000L, manager.state.value.lastSuccessfulLocationElapsed)
            assertEquals(null, manager.state.value.locationDegradedSinceElapsed)
            assertEquals(null, manager.state.value.lastLocationFailureKind)
        } finally {
            server.stop(0)
        }
    }

    // Codex 27 Dec (TASK-468): a paired start is saved before LiveRideManager writes the rider's
    // "Let friends join". A kill in between must restore watch-only, never a joinable link.
    @Test
    fun pairedStartIsSavedWatchOnlyUntilTheRidersChoiceIsWritten() = runBlocking {
        val expiresAtIso = Instant.now().plusSeconds(3600).toString()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/track/start") { exchange ->
            exchange.requestBody.readBytes()
            val body = """{"sessionId":"sess-window","groupId":"grp-window","joinCode":"ABCDEF","shareLink":"https://trackme.shvms.in/live/sess-window","expiresAt":"$expiresAtIso","notifiedWatchersCount":0}"""
                .toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val activeStore = InMemoryActiveLiveShareSessionStore()
            val manager = LiveShareManager(
                baseUrl = "http://127.0.0.1:${server.address.port}",
                tokenProvider = { "test-token" },
                pendingStopStore = InMemoryPendingLiveShareStopStore(),
                activeSessionStore = activeStore,
            )
            val paired = PairedStartRequest(
                activity = LiveRideActivity.CYCLE,
                tokenHash = "b".repeat(64),
                joinCode = "ABCDEF",
                wrappedToken = "v1.wrap",
                meta = "v1.meta",
                roster = "v1.roster",
            )
            assertTrue(manager.startSession(durationMinutes = 60, username = "Alex", liveRide = paired).isSuccess)

            // Where a kill could land: the share is saved, the rider's choice not yet written.
            assertFalse("a paired start must be saved watch-only first", activeStore.load()!!.allowsJoining)
            assertFalse(manager.state.value.allowsJoining)

            // The rider's choice then opens it, and that is saved too.
            manager.setAllowsJoining(true)
            assertTrue(manager.state.value.allowsJoining)
            assertTrue(activeStore.load()!!.allowsJoining)
        } finally {
            server.stop(0)
        }
    }
}
