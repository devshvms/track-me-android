package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunWalkRecordsTest {
    private val all = AchievementType.evaluated(fastestSplits = true)

    private fun ride(id: Long, persona: RidePersona, distance: Double, vararg awards: EarnedAchievement) = RunWalkRecords.Ride(
        id,
        AchievementRide(id.toString(), id * 1_000, persona, RideSource.RECORDED, distance, 3_600_000L),
        AchievementCodec.encode(awards.toList(), all),
    )

    private fun award(type: AchievementType, persona: RidePersona, at: Long, previousBest: Double? = null, current: Boolean = false) =
        EarnedAchievement(type, persona, 1.0, previousBest, at, isCurrentRecord = current)

    private val history = listOf(
        ride(1, RidePersona.RUN, 6_000.0, award(AchievementType.FIRST_5K, RidePersona.RUN, 1_000)),
        ride(2, RidePersona.RUN, 7_000.0, award(AchievementType.LONGEST_DISTANCE, RidePersona.RUN, 2_000, previousBest = 6_000.0)),
        ride(3, RidePersona.RUN, 8_000.0, award(AchievementType.LONGEST_DISTANCE, RidePersona.RUN, 3_000, previousBest = 7_000.0, current = true)),
        ride(4, RidePersona.WALK, 5_100.0, award(AchievementType.FIRST_5K, RidePersona.WALK, 4_000)),
    )

    @Test
    fun `run then walk, types in order, the current record before the beaten one`() {
        val sections = RunWalkRecords.sections(history, achievements = true, fastestSplits = false)

        assertEquals(listOf(RidePersona.RUN, RidePersona.WALK), sections.map { it.persona })
        assertEquals(listOf(1L, 3L, 2L), sections[0].entries.map { it.rideId })
        assertEquals(
            listOf(AchievementType.FIRST_5K, AchievementType.LONGEST_DISTANCE, AchievementType.LONGEST_DISTANCE),
            sections[0].entries.map { it.award.type },
        )
        assertEquals(listOf(4L), sections[1].entries.map { it.rideId })
    }

    @Test
    fun `a persona with nothing is left out, and nothing shows while switched off`() {
        val runsOnly = history.filter { it.facts.persona == RidePersona.RUN }

        assertEquals(listOf(RidePersona.RUN), RunWalkRecords.sections(runsOnly, true, false).map { it.persona })
        assertTrue(RunWalkRecords.sections(history, achievements = false, fastestSplits = false).isEmpty())
    }

    @Test
    fun `a claim the stored ride no longer supports is not listed`() {
        val trimmedWalk = ride(4, RidePersona.WALK, 4_900.0, award(AchievementType.FIRST_5K, RidePersona.WALK, 4_000))

        val sections = RunWalkRecords.sections(history.dropLast(1) + trimmedWalk, true, false)

        assertEquals(listOf(RidePersona.RUN), sections.map { it.persona })
    }

    @Test
    fun `only rides holding a fastest award need their points`() {
        assertTrue(AwardShelf.needsTiming(AchievementCodec.encode(listOf(award(AchievementType.FASTEST_1K, RidePersona.RUN, 1, previousBest = 300_000.0)), all)))
        assertEquals(false, AwardShelf.needsTiming(history[0].earnedJson))
        assertEquals(false, AwardShelf.needsTiming(null))
    }
}
