package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AchievementTest {
    private val all = AchievementType.evaluated(fastestSplits = true)

    private fun ride(
        distance: Double = 6_000.0,
        moving: Long? = 3_000_000L,
        key: String = "a",
        at: Long = 1L,
        persona: RidePersona = RidePersona.WALK,
        source: String = RideSource.RECORDED,
    ) = AchievementRide(key, at, persona, source, distance, moving)

    private fun award(type: AchievementType, previousBest: Double? = null) =
        EarnedAchievement(type, RidePersona.WALK, 6_000.0, previousBest, 1L)

    @Test
    fun `a claim stops holding when the stored ride no longer supports it`() {
        assertTrue(award(AchievementType.FIRST_5K).holdsFor(ride(5_000.0)))
        assertFalse(award(AchievementType.FIRST_5K).holdsFor(ride(4_999.9)))
        assertTrue(award(AchievementType.LONGEST_DISTANCE, 5_500.0).holdsFor(ride(5_600.0)))
        assertFalse(award(AchievementType.LONGEST_DISTANCE, 5_500.0).holdsFor(ride(5_500.0)))
        assertFalse(award(AchievementType.LONGEST_MOVING_TIME, 1_000.0).holdsFor(ride(moving = null)))
        assertFalse(award(AchievementType.FASTEST_1K, 300_000.0).holdsFor(ride()))
        assertFalse(award(AchievementType.FIRST_5K).holdsFor(ride(persona = RidePersona.RUN)))
        assertFalse(award(AchievementType.FIRST_5K).holdsFor(ride(source = RideSource.IMPORTED)))
    }

    @Test
    fun `deleting the record holder gives the record back, and restoring it returns the original answer`() {
        val first = ride(3_000.0, key = "a", at = 1L)
        val best = ride(4_500.0, key = "b", at = 2L)
        val later = ride(4_000.0, key = "c", at = 3L)
        val before = AchievementLedger.derive(listOf(first, best, later), fastestSplits = true)
        assertNull(before.earnedByRide["c"])

        val afterDelete = AchievementLedger.derive(listOf(first, best.copy(pendingDelete = true), later), fastestSplits = true)
        assertEquals(3_000.0, afterDelete.earnedByRide.getValue("c").single().previousBest!!, 0.0)
        assertEquals(before, AchievementLedger.derive(listOf(later, first, best), fastestSplits = true))
    }

    @Test
    fun `unusable figures neither earn nor poison a record`() {
        val book = AchievementLedger.derive(
            listOf(ride(Double.NaN, 0L, "a", 1L), ride(Double.POSITIVE_INFINITY, null, "b", 2L), ride(3_000.0, 60_000L, "c", 3L)),
            fastestSplits = true,
        )
        assertTrue(book.earnedByRide.isEmpty())
        assertEquals(setOf("c"), book.currentHolders.map { it.rideKey }.toSet())
    }

    @Test
    fun `codec stores nothing for nothing and survives damaged input`() {
        assertNull(AchievementCodec.encode(emptyList(), all))
        for (bad in listOf(null, "", "  ", "{", "[]", "null", "{}", """{"schemaVersion":1}""", """{"schemaVersion":"x","awards":3}""")) {
            assertEquals("$bad", emptyList<EarnedAchievement>(), AchievementCodec.decode(bad))
        }
        val damaged = """{"schemaVersion":1,"awards":[7,{"type":"first_5k"},{"type":"longest_distance","persona":"WALK","value":9,"earnedAt":1}]}"""
        assertEquals(emptyList<EarnedAchievement>(), AchievementCodec.decode(damaged))
        assertEquals(
            listOf(award(AchievementType.FIRST_5K)),
            AchievementCodec.decode(AchievementCodec.encode(listOf(award(AchievementType.FIRST_5K)), all, "{")),
        )
    }

    @Test
    fun `re-evaluating to nothing clears this build's awards but keeps a newer build's`() {
        val ours = AchievementCodec.encode(listOf(award(AchievementType.FIRST_5K)), all)
        assertNull(AchievementCodec.encode(emptyList(), all, ours))
        val mixed = """{"schemaVersion":1,"awards":[{"type":"first_5k","persona":"WALK","value":6000,"earnedAt":1},{"type":"later_type"}]}"""
        val cleared = AchievementCodec.encode(emptyList(), all, mixed)!!
        assertTrue(cleared.contains("later_type"))
        assertFalse(cleared.contains("first_5k"))
    }

    @Test
    fun `awards lead in the order Product decided`() {
        // SCOPE_1.9.6 §4: the first one an activity earned leads Ride Details and is its card default.
        assertEquals(
            listOf(
                AchievementType.FIRST_10K,
                AchievementType.FIRST_5K,
                AchievementType.FASTEST_5K,
                AchievementType.FASTEST_1K,
                AchievementType.LONGEST_DISTANCE,
                AchievementType.LONGEST_MOVING_TIME,
            ),
            AchievementType.entries.toList(),
        )
    }
}
