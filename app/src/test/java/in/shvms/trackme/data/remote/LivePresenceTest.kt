package `in`.shvms.trackme.data.remote

import `in`.shvms.trackme.data.remote.LivePresence.IDLE_GRACE_MS
import `in`.shvms.trackme.data.remote.LivePresence.IDLE_INTERVAL_MS
import `in`.shvms.trackme.data.remote.LivePresence.STALE_AFTER_MS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK-426: the client side of the presence contract and the idle cadence it allows. */
class LivePresenceTest {

    private fun reply(viewers: Any?, known: Any? = true, at: Any? = 1_700_000_000_000L): String {
        fun js(v: Any?) = when (v) { null -> "null"; is String -> "\"$v\""; else -> v.toString() }
        return """{"ok":true,"activeViewers":${js(viewers)},"presenceKnown":${js(known)},"presenceObservedAt":${js(at)}}"""
    }

    private fun zero(atServer: Long, received: Long) = PresenceObservation(0, atServer, received)

    @Test
    fun parseAcceptsOnlyAConfirmedCount() {
        assertEquals(PresenceObservation(3, 1_700_000_000_000L, 42L), LivePresence.parse(reply(3), 42L))
        assertEquals(0, LivePresence.parse(reply(0), 0L)?.viewers)
        assertEquals(2, LivePresence.parse(reply("2.0".toDouble()), 0L)?.viewers)
        // An older server: the numeric count alone confirms nothing.
        assertNull(LivePresence.parse("""{"ok":true,"activeViewers":0}""", 0L))
        // The server could not count: activeViewers reads 0 but is not a zero.
        assertNull(LivePresence.parse("""{"ok":true,"activeViewers":0,"presenceKnown":false}""", 0L))
        listOf(reply(0, known = "true"), reply(0, known = null), reply(-1), reply(1.5), reply("3"),
            reply(null), reply(0, at = null), reply(0, at = 0), reply(0, at = -5), reply(0, at = "\"x\""),
            "", "not json", "[]").forEach { body ->
            assertNull(body, LivePresence.parse(body, 0L))
        }
    }

    @Test
    fun idleNeedsTheSwitchAFreshZeroAndTheGracePeriod() {
        var track = PresenceTrack().after(zero(1_000, 0))
        assertFalse(LivePresence.isIdle(true, track, 0))
        // Zeros keep arriving every 15 s; uploads slow only once they have held for the grace period.
        var t = 0L
        while (t < IDLE_GRACE_MS) {
            t += 15_000
            track = track.after(zero(1_000 + t, t))
            assertEquals("at $t ms", t >= IDLE_GRACE_MS, LivePresence.isIdle(true, track, t))
        }
        assertEquals(0L, track.zeroSinceElapsedMs)
        assertTrue(LivePresence.isIdle(true, track, t))
        assertFalse("switch off is the shipped cadence", LivePresence.isIdle(false, track, t))
        // The newest zero goes stale when uploads stop getting through.
        assertTrue(LivePresence.isIdle(true, track, t + STALE_AFTER_MS))
        assertFalse(LivePresence.isIdle(true, track, t + STALE_AFTER_MS + 1))
        assertFalse("nothing known", LivePresence.isIdle(true, PresenceTrack(), t))
    }

    @Test
    fun aViewerAnUnknownReplyOrAGapEndsTheRun() {
        val idle = PresenceTrack(zero(1_000, IDLE_GRACE_MS), zeroSinceElapsedMs = 0L)
        assertTrue(LivePresence.isIdle(true, idle, IDLE_GRACE_MS))

        val watched = idle.after(PresenceObservation(1, 2_000, IDLE_GRACE_MS + 1))
        assertNull(watched.zeroSinceElapsedMs)
        assertFalse(LivePresence.isIdle(true, watched, IDLE_GRACE_MS + 1))

        val failed = idle.after(null)
        assertEquals(PresenceTrack(), failed)

        val afterGap = idle.after(zero(2_000, IDLE_GRACE_MS + STALE_AFTER_MS + 1))
        assertEquals(IDLE_GRACE_MS + STALE_AFTER_MS + 1, afterGap.zeroSinceElapsedMs)
        assertFalse(LivePresence.isIdle(true, afterGap, IDLE_GRACE_MS + STALE_AFTER_MS + 1))

        // After a viewer leaves, the grace period starts again from the first zero.
        val left = watched.after(zero(3_000, IDLE_GRACE_MS + 5))
        assertEquals(IDLE_GRACE_MS + 5, left.zeroSinceElapsedMs)
    }

    @Test
    fun aLateReplyCannotReplaceANewerOne() {
        val newer = PresenceTrack(PresenceObservation(2, 5_000, 100), zeroSinceElapsedMs = null)
        assertSame(newer, newer.after(zero(4_999, 101)))
    }

    @Test
    fun idleSlowsToAMinuteButKeepsASlowerRiderSetting() {
        assertEquals(15_000L, LivePresence.intervalMs(15_000L, idle = false))
        assertEquals(IDLE_INTERVAL_MS, LivePresence.intervalMs(15_000L, idle = true))
        assertEquals(IDLE_INTERVAL_MS, LivePresence.intervalMs(30_000L, idle = true))
        assertEquals(120_000L, LivePresence.intervalMs(120_000L, idle = true))
    }
}
