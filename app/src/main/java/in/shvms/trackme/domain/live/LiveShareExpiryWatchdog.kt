package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.data.remote.LiveShareState
import `in`.shvms.trackme.data.remote.LiveShareStatus
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/**
 * Monitors an active Live Share session until its expiry deadline without re-reading nullable
 * Compose state across suspension points.
 *
 * Captures [LiveShareState.expiresAt] and [LiveShareState.sessionId] up front so a background
 * teardown transitioning the session to IDLE / null expiresAt cannot cause a NullPointerException
 * inside [Duration.between] (Crashlytics issue e58bf33b660388568595f6e2b51d851f).
 */
internal suspend fun runLiveShareExpiryWatchdog(
    initialState: LiveShareState,
    currentStateProvider: () -> LiveShareState,
    nowProvider: () -> Instant = Instant::now,
    tickDelayMs: Long = 1_000L,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    onExpired: () -> Unit,
) {
    if (initialState.status != LiveShareStatus.ACTIVE) return
    val expiresAt = initialState.expiresAt ?: return
    val sessionId = initialState.sessionId

    while (true) {
        val latest = currentStateProvider()
        if (latest.status != LiveShareStatus.ACTIVE ||
            latest.sessionId != sessionId ||
            latest.expiresAt == null
        ) {
            return
        }
        val remaining = Duration.between(nowProvider(), expiresAt)
        if (remaining.isNegative || remaining.isZero) {
            onExpired()
            return
        }
        delayFn(tickDelayMs)
    }
}
