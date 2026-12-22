package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.data.remote.LiveShareStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class LiveShareExpiryWatchdogTest {

    @Test
    fun exitsCleanlyWhenBackgroundTeardownClearsExpiresAtDuringTick() = runTest {
        val t0 = Instant.parse("2026-12-19T12:00:00Z")
        var state = LiveShareState(
            status = LiveShareStatus.ACTIVE,
            sessionId = "sess-race",
            expiresAt = t0.plusSeconds(3600),
        )
        var expiredCalls = 0
        var delayCalls = 0

        // Exact e58bf33b660388568595f6e2b51d851f race: teardown resets state to IDLE / null expiresAt
        // between ticks before Compose cancels the LaunchedEffect coroutine.
        runLiveShareExpiryWatchdog(
            initialState = state,
            currentStateProvider = { state },
            nowProvider = { t0 },
            delayFn = {
                delayCalls++
                state = LiveShareState(status = LiveShareStatus.IDLE, sessionId = null, expiresAt = null)
            },
            onExpired = { expiredCalls++ },
        )

        assertEquals(1, delayCalls)
        assertEquals(0, expiredCalls)
    }

    @Test
    fun exitsCleanlyWhenSessionIdIsReplacedMidDelay() = runTest {
        val t0 = Instant.parse("2026-12-19T12:00:00Z")
        var state = LiveShareState(
            status = LiveShareStatus.ACTIVE,
            sessionId = "sess-old",
            expiresAt = t0.plusSeconds(60),
        )
        var expiredCalls = 0
        var now = t0

        runLiveShareExpiryWatchdog(
            initialState = state,
            currentStateProvider = { state },
            nowProvider = { now },
            delayFn = {
                state = LiveShareState(
                    status = LiveShareStatus.ACTIVE,
                    sessionId = "sess-new",
                    expiresAt = t0.plusSeconds(7200),
                )
                now = t0.plusSeconds(120)
            },
            onExpired = { expiredCalls++ },
        )

        assertEquals(0, expiredCalls)
    }

    @Test
    fun firesOnExpiredOnceWhenDeadlineIsReachedWhileActive() = runTest {
        val t0 = Instant.parse("2026-12-19T12:00:00Z")
        val state = LiveShareState(
            status = LiveShareStatus.ACTIVE,
            sessionId = "sess-exp",
            expiresAt = t0.plusSeconds(5),
        )
        var now = t0
        var delayCalls = 0
        var expiredCalls = 0

        runLiveShareExpiryWatchdog(
            initialState = state,
            currentStateProvider = { state },
            nowProvider = { now },
            delayFn = {
                delayCalls++
                now = t0.plusSeconds(5)
            },
            onExpired = { expiredCalls++ },
        )

        assertEquals(1, delayCalls)
        assertEquals(1, expiredCalls)
    }

    @Test
    fun returnsImmediatelyWhenInitialStateIsInactiveOrMissingExpiry() = runTest {
        var expiredCalls = 0
        var delayCalls = 0

        runLiveShareExpiryWatchdog(
            initialState = LiveShareState(status = LiveShareStatus.IDLE, sessionId = null, expiresAt = null),
            currentStateProvider = { LiveShareState(status = LiveShareStatus.IDLE) },
            delayFn = { delayCalls++ },
            onExpired = { expiredCalls++ },
        )

        runLiveShareExpiryWatchdog(
            initialState = LiveShareState(status = LiveShareStatus.ACTIVE, sessionId = "sess-null", expiresAt = null),
            currentStateProvider = { LiveShareState(status = LiveShareStatus.ACTIVE, sessionId = "sess-null", expiresAt = null) },
            delayFn = { delayCalls++ },
            onExpired = { expiredCalls++ },
        )

        assertEquals(0, delayCalls)
        assertEquals(0, expiredCalls)
    }
}
