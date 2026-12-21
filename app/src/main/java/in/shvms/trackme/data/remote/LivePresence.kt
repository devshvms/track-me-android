package `in`.shvms.trackme.data.remote

import org.json.JSONObject

/**
 * TASK-426 / SCOPE_1.9.6 G5: what one upload reply said about viewers, when the server could tell.
 *
 * [receivedElapsedMs] is the monotonic clock (`elapsedRealtime`) when the reply arrived. Observations
 * are aged on it, never on the device's wall clock, and they are kept in memory only, so a restart
 * drops them. [observedAtServerMs] is compared only with other server times, to drop a reply that
 * lands after a newer one.
 */
data class PresenceObservation(
    val viewers: Int,
    val observedAtServerMs: Long,
    val receivedElapsedMs: Long,
)

/**
 * The newest observation and, while every observation since has been a fresh confirmed zero, when
 * that run of zeros began.
 */
data class PresenceTrack(
    val latest: PresenceObservation? = null,
    val zeroSinceElapsedMs: Long? = null,
) {
    /**
     * The track after one more successful upload. [next] is null when the reply could not confirm a
     * count (failed lookup, older server): that forgets everything, so idle needs a new grace period.
     * A gap longer than [LivePresence.STALE_AFTER_MS] between zeros also starts the run again.
     */
    fun after(next: PresenceObservation?): PresenceTrack {
        if (next == null) return PresenceTrack()
        val previous = latest
        if (previous != null && next.observedAtServerMs < previous.observedAtServerMs) return this
        if (next.viewers > 0) return PresenceTrack(latest = next)
        val unbroken = previous != null && previous.viewers == 0 && zeroSinceElapsedMs != null &&
            next.receivedElapsedMs - previous.receivedElapsedMs in 0..LivePresence.STALE_AFTER_MS
        return PresenceTrack(
            latest = next,
            zeroSinceElapsedMs = if (unbroken) zeroSinceElapsedMs else next.receivedElapsedMs,
        )
    }
}

object LivePresence {
    /**
     * Confirmed zero needed before uploads slow down. The brief asks for "a short grace period" and
     * names no length: this is an engineering default for the measurement gate (SCOPE §4), which
     * keeps `rx_live_idle_cadence` off until Product agrees the measured freshness.
     */
    const val IDLE_GRACE_MS = 120_000L

    /** The one-minute idle interval (brief §2, SCOPE G5). A slower rider setting still wins. */
    const val IDLE_INTERVAL_MS = 60_000L

    /**
     * An observation older than this no longer confirms anything: the idle interval plus 30 s for
     * network and OS delay. Stale presence uploads at the shipped cadence.
     */
    const val STALE_AFTER_MS = 90_000L

    /**
     * Reads the presence extension. Null (unknown) unless the reply has `presenceKnown: true`, an
     * integral nonnegative `activeViewers` and a positive integral `presenceObservedAt`. A reply
     * without the extension, from an older server, is unknown too.
     */
    fun parse(body: String, receivedElapsedMs: Long): PresenceObservation? {
        if (body.isBlank()) return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (json.opt("presenceKnown") != true) return null
        val viewers = wholeNumber(json.opt("activeViewers"))?.takeIf { it in 0..Int.MAX_VALUE } ?: return null
        val observedAt = wholeNumber(json.opt("presenceObservedAt"))?.takeIf { it > 0 } ?: return null
        return PresenceObservation(viewers.toInt(), observedAt, receivedElapsedMs)
    }

    /**
     * True when uploads may slow to [IDLE_INTERVAL_MS]: the switch is on, the newest observation is
     * a fresh confirmed zero, and zeros have held for [IDLE_GRACE_MS].
     */
    fun isIdle(enabled: Boolean, track: PresenceTrack, nowElapsedMs: Long): Boolean {
        if (!enabled) return false
        val latest = track.latest ?: return false
        val zeroSince = track.zeroSinceElapsedMs ?: return false
        if (latest.viewers != 0) return false
        val age = nowElapsedMs - latest.receivedElapsedMs
        if (age !in 0..STALE_AFTER_MS) return false
        return nowElapsedMs - zeroSince >= IDLE_GRACE_MS
    }

    /** The upload interval: the shipped one, or the idle minute when that is slower. */
    fun intervalMs(shippedIntervalMs: Long, idle: Boolean): Long =
        if (idle) maxOf(shippedIntervalMs, IDLE_INTERVAL_MS) else shippedIntervalMs

    private fun wholeNumber(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        is Number -> value.toDouble().takeIf { it.isFinite() && it == Math.floor(it) && it <= Long.MAX_VALUE }?.toLong()
        else -> null
    }
}
