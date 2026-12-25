package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.ui.community.resolveGroupErrorMessage
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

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
}
