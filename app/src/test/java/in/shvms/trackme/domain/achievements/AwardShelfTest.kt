package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AwardShelfTest {
    private val all = AchievementType.evaluated(fastestSplits = true)

    private fun run(distance: Double = 10_200.0, moving: Long = 3_600_000L, fastest1k: Long? = 280_000L) =
        AchievementRide("r", 1L, RidePersona.RUN, RideSource.RECORDED, distance, moving, fastest1kMillis = fastest1k)

    private fun award(type: AchievementType, previousBest: Double? = null) =
        EarnedAchievement(type, RidePersona.RUN, 1.0, previousBest, 1L, isCurrentRecord = previousBest != null)

    /** Stored out of order, as a newer build might write them. */
    private val stored = AchievementCodec.encode(
        listOf(
            award(AchievementType.LONGEST_DISTANCE, 9_000.0),
            award(AchievementType.FASTEST_1K, 300_000.0),
            award(AchievementType.FIRST_5K),
            award(AchievementType.FIRST_10K),
        ),
        all,
    )

    @Test
    fun `awards show in the order Product decided`() {
        val shown = AwardShelf.shown(stored, run(), achievements = true, fastestSplits = true)

        assertEquals(
            listOf(
                AchievementType.FIRST_10K, AchievementType.FIRST_5K,
                AchievementType.FASTEST_1K, AchievementType.LONGEST_DISTANCE,
            ),
            shown.map { it.type },
        )
    }

    @Test
    fun `nothing shows while rx_achievements is off`() {
        assertTrue(AwardShelf.shown(stored, run(), achievements = false, fastestSplits = true).isEmpty())
    }

    @Test
    fun `fastest efforts hide while their switch is off but stay stored`() {
        val shown = AwardShelf.shown(stored, run(), achievements = true, fastestSplits = false)

        assertEquals(
            listOf(AchievementType.FIRST_10K, AchievementType.FIRST_5K, AchievementType.LONGEST_DISTANCE),
            shown.map { it.type },
        )
        assertTrue(AchievementCodec.decode(stored).any { it.type == AchievementType.FASTEST_1K })
    }

    @Test
    fun `a trim that takes the run under 10 km takes those claims away`() {
        val trimmed = run(distance = 8_500.0)

        val shown = AwardShelf.shown(stored, trimmed, achievements = true, fastestSplits = true)

        assertEquals(listOf(AchievementType.FIRST_5K, AchievementType.FASTEST_1K), shown.map { it.type })
    }

    @Test
    fun `timing is skipped while fastest splits is off`() {
        val untimed = run(fastest1k = null)
        // A point every 5 s at 4 m/s: one unbroken 1 km stretch.
        val samples = (0..50).map { EffortSample(it * 5_000L, it * 20.0) }

        assertNull(AwardShelf.timed(untimed, samples, fastestSplits = false).fastest1kMillis)
        assertNotNull(AwardShelf.timed(untimed, samples, fastestSplits = true).fastest1kMillis)
    }
}
