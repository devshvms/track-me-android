package `in`.shvms.trackme.ui.live

import `in`.shvms.trackme.data.remote.LiveSessionSnapshot
import `in`.shvms.trackme.data.remote.LiveSessionViewerRepository
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * shvm's ride, 29 Dec: the viewer showed "Live now" and "Signal paused" under "This live share
 * session has ended or expired", with the duration still counting. One state decides it all now.
 */
class LiveViewerEndedStateTest {

    private val en = AppStrings()
    private val started = "2026-12-29T00:55:30Z"
    private val lastUpdate = "2026-12-29T01:55:00Z"
    private val afterLimit = Instant.parse("2026-12-29T02:30:00Z").toEpochMilli()

    private fun activeSnapshot(paused: Boolean = false, timestamp: String? = lastUpdate) = LiveSessionViewerRepository.parseSnapshot(
        "s1",
        """
            {
              "username": "R", "status": "active", "startedAt": "$started", "isPaused": $paused,
              "lastLocation": { "lat": 12.97, "lng": 77.59, "speed": 28, "batteryLevel": 75,
                "isPaused": $paused${timestamp?.let { ", \"timestamp\": \"$it\"" } ?: ""} },
              "path": [[12.96, 77.58], [12.97, 77.59]]
            }
        """.trimIndent(),
    )!!

    private fun endedSnapshot(stopKind: String, stopReason: String) = LiveSessionViewerRepository.parseSnapshot(
        "s1",
        """
            {
              "username": "R", "status": "stopped", "startedAt": "$started", "endedAt": "2026-12-29T01:55:30.000Z",
              "stopKind": "$stopKind", "stopReason": "$stopReason",
              "lastLocation": { "lat": 12.97, "lng": 77.59, "timestamp": "$lastUpdate" },
              "path": [[12.96, 77.58], [12.97, 77.59]]
            }
        """.trimIndent(),
    )!!

    @Test
    fun `a 404 after an active snapshot is ended at the last update`() {
        val before = activeSnapshot()
        assertTrue(before.isStaleSignal(afterLimit))

        val ended = LiveSessionViewerRepository.endedWhenMissing(before, afterLimit)!!

        assertFalse("no Live now", ended.isActive)
        assertFalse("no Signal paused", ended.isStaleSignal(afterLimit))
        assertFalse(ended.isRiderPaused)
        assertEquals(lastUpdate, ended.endedAt)
        assertEquals(
            "duration frozen",
            ended.formatDuration(afterLimit),
            ended.formatDuration(afterLimit + 3_600_000L),
        )
        assertEquals(LiveSessionViewerRepository.formatDuration(started, lastUpdate, afterLimit), ended.formatDuration(afterLimit))
        assertEquals(before.path, ended.path)
        assertEquals(before.lastLocation, ended.lastLocation)
        assertEquals(en.liveViewerExpiredNotice, liveViewerEndedNotice(ended, isExpiredOrMissing = true, strings = en))
    }

    @Test
    fun `a paused rider whose share went missing reads ended, not paused`() {
        val ended = LiveSessionViewerRepository.endedWhenMissing(activeSnapshot(paused = true), afterLimit)!!
        assertFalse(ended.isRiderPaused)
        assertNull(ended.effectivePauseReason)
        assertFalse(ended.isActive)
    }

    @Test
    fun `a share with no update yet freezes at the moment it went missing`() {
        val ended = LiveSessionViewerRepository.endedWhenMissing(activeSnapshot(timestamp = null), afterLimit)!!
        assertEquals(Instant.ofEpochMilli(afterLimit).toString(), ended.endedAt)
        assertEquals(ended.formatDuration(afterLimit), ended.formatDuration(afterLimit + 600_000L))
    }

    @Test
    fun `a share that already ended keeps its own stop`() {
        val stopped = endedSnapshot("rider_confirmed", "Arrived")
        assertSame(stopped, LiveSessionViewerRepository.endedWhenMissing(stopped, afterLimit))
        assertNull(LiveSessionViewerRepository.endedWhenMissing(null, afterLimit))
    }

    @Test
    fun `a 404 before any snapshot shows the expired notice`() {
        assertEquals(en.liveViewerExpiredNotice, liveViewerEndedNotice(null, isExpiredOrMissing = true, strings = en))
    }

    @Test
    fun `a time limit stop reads the localized line, not the server's English`() {
        val expired = endedSnapshot("expired", "Sharing time limit reached. The ride may still be going.")
        assertTrue(expired.isTimeLimitReached)
        val es = getAppStrings("es")
        assertEquals(
            "Se alcanzó el límite de tiempo para compartir. Puede que la ruta siga en curso.",
            liveViewerEndedNotice(expired, isExpiredOrMissing = false, strings = es),
        )
        // Shipped phones send their own English reason with an early expired stop.
        val legacy = endedSnapshot("expired", "Max ride duration reached, stopping.")
        assertEquals(es.liveViewerTimeLimitNotice, liveViewerEndedNotice(legacy, isExpiredOrMissing = false, strings = es))
    }

    @Test
    fun `a manual stop still shows the rider's reason`() {
        val stopped = endedSnapshot("rider_confirmed", "Arrived home")
        assertFalse(stopped.isTimeLimitReached)
        assertEquals("Arrived home", liveViewerEndedNotice(stopped, isExpiredOrMissing = false, strings = en))
        val noReason = stopped.copy(stopReason = null)
        assertEquals(en.liveViewerRiderEndedNotice, liveViewerEndedNotice(noReason, isExpiredOrMissing = false, strings = en))
    }

    @Test
    fun `a rider offline inside the limit is still live, with Signal paused`() {
        // Only a 404 or a stopped answer ends the viewer; a stale active share stays active.
        val offline = activeSnapshot()
        assertTrue(offline.isActive)
        assertTrue(offline.isStaleSignal(afterLimit))
        assertFalse(offline.isTimeLimitReached)
        val back = activeSnapshot(timestamp = Instant.ofEpochMilli(afterLimit - 5_000L).toString())
        assertFalse(back.isStaleSignal(afterLimit))
        assertTrue(back.isActive)
    }

    @Test
    fun `the time limit line is translated in every language`() {
        val english = en.liveViewerTimeLimitNotice
        assertEquals("Sharing time limit reached. The ride may still be going.", english)
        for (lang in SUPPORTED_LANGUAGE_CODES) {
            val line = getAppStrings(lang).liveViewerTimeLimitNotice
            assertNotNull(line)
            assertTrue(line.isNotBlank())
            if (lang != "en") assertNotEquals("$lang is not translated", english, line)
        }
        assertEquals("共有の制限時間に達しました。ライドはまだ続いている可能性があります。", getAppStrings("ja").liveViewerTimeLimitNotice)
    }

    @Test
    fun `the spoken summary of a time limit says sharing ended, not the trip`() {
        val expired = endedSnapshot("expired", "Sharing time limit reached. The ride may still be going.")
        val spoken = expired.concludedSummary(nowEpochMillis = afterLimit).a11yText
        assertTrue(spoken, spoken.startsWith("R's live sharing ended: Sharing time limit reached. The ride may still be going. Covered"))
        assertFalse(spoken, spoken.contains("trip ended"))
        assertFalse(spoken, spoken.contains(".."))
        val manual = endedSnapshot("rider_confirmed", "Arrived home").concludedSummary(nowEpochMillis = afterLimit).a11yText
        assertTrue(manual, manual.startsWith("R's trip ended: Arrived home. Covered"))
    }

    @Test
    fun `stopKind is parsed and absent on older servers`() {
        assertEquals("expired", endedSnapshot("EXPIRED", "x").stopKind)
        val old: LiveSessionSnapshot = activeSnapshot()
        assertNull(old.stopKind)
        assertFalse(old.isTimeLimitReached)
    }
}
