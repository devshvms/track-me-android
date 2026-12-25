package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class LiveRideModelsTest {

    @Test
    fun `activity wording follows SCOPE_1_9_8 section 14 across all personas`() {
        val en = getAppStrings("en")

        assertEquals(LiveRideActivity.WALK, LiveRideActivity.fromPersona(RidePersona.WALK))
        assertEquals("live walk", LiveRideCopy.liveNoun(LiveRideActivity.WALK, en))
        assertEquals("Join and walk", LiveRideCopy.joinAction(LiveRideActivity.WALK, en))
        assertEquals("%1\$d walking", LiveRideCopy.activeSegmentTemplate(LiveRideActivity.WALK, en))

        assertEquals(LiveRideActivity.RUN, LiveRideActivity.fromPersona(RidePersona.RUN))
        assertEquals("live run", LiveRideCopy.liveNoun(LiveRideActivity.RUN, en))
        assertEquals("Join and run", LiveRideCopy.joinAction(LiveRideActivity.RUN, en))
        assertEquals("%1\$d running", LiveRideCopy.activeSegmentTemplate(LiveRideActivity.RUN, en))

        assertEquals(LiveRideActivity.CYCLE, LiveRideActivity.fromPersona(RidePersona.CYCLING))
        assertEquals(LiveRideActivity.BIKE, LiveRideActivity.fromPersona(RidePersona.BIKE_DRIVE))
        assertEquals("live ride", LiveRideCopy.liveNoun(LiveRideActivity.CYCLE, en))
        assertEquals("Join and ride", LiveRideCopy.joinAction(LiveRideActivity.BIKE, en))
        assertEquals("%1\$d riding", LiveRideCopy.activeSegmentTemplate(LiveRideActivity.BIKE, en))

        assertEquals(LiveRideActivity.CAR, LiveRideActivity.fromPersona(RidePersona.CAR_DRIVE))
        assertEquals("live drive", LiveRideCopy.liveNoun(LiveRideActivity.CAR, en))
        assertEquals("Join and drive", LiveRideCopy.joinAction(LiveRideActivity.CAR, en))
        assertEquals("%1\$d driving", LiveRideCopy.activeSegmentTemplate(LiveRideActivity.CAR, en))
    }

    @Test
    fun `formatCounts formats activity-aware counts across locales and hides unknown nulls`() {
        val en = getAppStrings("en")
        val ja = getAppStrings("ja")
        val zh = getAppStrings("zh")

        assertEquals(
            "2 walking · 3 watching",
            LiveRideCopy.formatCounts(LiveRideActivity.WALK, riders = 2, watchers = 3, strings = en, locale = Locale.US),
        )
        assertEquals(
            "2人が歩行中 · 3人が観戦中",
            LiveRideCopy.formatCounts(LiveRideActivity.WALK, riders = 2, watchers = 3, strings = ja, locale = Locale.JAPAN),
        )
        assertEquals(
            "2 人步行中 · 3 人观看",
            LiveRideCopy.formatCounts(LiveRideActivity.WALK, riders = 2, watchers = 3, strings = zh, locale = Locale.SIMPLIFIED_CHINESE),
        )
        assertEquals(
            "1 riding · 0 watching",
            LiveRideCopy.formatCounts(LiveRideActivity.CYCLE, riders = 1, watchers = 0, strings = en, locale = Locale.US),
        )
        assertEquals(
            "2 running",
            LiveRideCopy.formatCounts(LiveRideActivity.RUN, riders = 2, watchers = null, strings = en, locale = Locale.US),
        )
        assertEquals(
            "4 watching",
            LiveRideCopy.formatCounts(LiveRideActivity.CAR, riders = null, watchers = 4, strings = en, locale = Locale.US),
        )
        assertNull(LiveRideCopy.formatCounts(LiveRideActivity.WALK, riders = null, watchers = null, strings = en))
    }

    @Test
    fun `fromWire parses known wire enums and defaults unknown safely`() {
        assertEquals(LiveRideActivity.WALK, LiveRideActivity.fromWire("walk"))
        assertEquals(LiveRideActivity.RUN, LiveRideActivity.fromWire("RUN"))
        assertEquals(LiveRideActivity.CYCLE, LiveRideActivity.fromWire("cycle"))
        assertEquals(LiveRideActivity.BIKE, LiveRideActivity.fromWire("bike"))
        assertEquals(LiveRideActivity.CAR, LiveRideActivity.fromWire("car"))
        assertEquals(LiveRideActivity.CYCLE, LiveRideActivity.fromWire("unknown_future_mode"))
        assertEquals(LiveRideActivity.CYCLE, LiveRideActivity.fromWire(null))
    }

    @Test
    fun `countBucket maps counts to enum buckets`() {
        assertEquals("unknown", LiveRideCopy.countBucket(null))
        assertEquals("0", LiveRideCopy.countBucket(0))
        assertEquals("1", LiveRideCopy.countBucket(1))
        assertEquals("2_3", LiveRideCopy.countBucket(3))
        assertEquals("4_5", LiveRideCopy.countBucket(5))
        assertEquals("6_plus", LiveRideCopy.countBucket(12))
    }
}
