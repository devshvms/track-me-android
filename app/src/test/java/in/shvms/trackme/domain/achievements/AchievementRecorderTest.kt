package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.domain.model.RidePersona
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AchievementRecorderTest {

    private class FakeStore(rides: List<AchievementRide>) : AchievementRecorder.Store {
        val facts = rides.associateBy { it.rideKey.toLong() }.toMutableMap()
        val json = mutableMapOf<Long, String?>()
        val timed = mutableListOf<Long>()
        val writes = mutableListOf<Long>()

        override suspend fun runsAndWalks() = facts.map { (id, ride) ->
            AchievementRecorder.StoredRide(id, ride, json[id])
        }

        override suspend fun effortSamples(rideId: Long): List<EffortSample> {
            timed += rideId
            return emptyList()
        }

        override suspend fun saveEarned(rideId: Long, json: String?) {
            writes += rideId
            this.json[rideId] = json
        }
    }

    private fun run(id: Long, meters: Double, movingMillis: Long, isSample: Boolean = false) = AchievementRide(
        rideKey = id.toString(),
        startedAtEpochMillis = id * 1_000,
        persona = RidePersona.RUN,
        source = RideSource.RECORDED,
        distanceMeters = meters,
        movingMillis = movingMillis,
        isSample = isSample,
    )

    @Test
    fun `a longer run earns longest distance, the first run stays a baseline, and a repeat writes nothing`() = runBlocking {
        val store = FakeStore(listOf(run(1, 3_000.0, 1_200_000), run(2, 3_500.0, 1_100_000)))
        val recorder = AchievementRecorder(store)

        val first = recorder.refresh(fastestSplits = false)!!
        assertEquals(setOf(2L), first.written)
        assertEquals(mapOf(2L to listOf(AchievementType.LONGEST_DISTANCE)), first.newlyEarned)
        val award = AchievementCodec.decode(store.json[2]).single()
        assertEquals(3_000.0, award.previousBest!!, 0.0)
        assertTrue(award.isCurrentRecord)

        val again = recorder.refresh(fastestSplits = false)!!
        assertTrue(again.written.isEmpty())
        assertEquals(listOf(2L), store.writes)
    }

    @Test
    fun `beating a record rewrites the older ride's marker but gives it nothing new`() = runBlocking {
        val store = FakeStore(listOf(run(1, 3_000.0, 1_200_000), run(2, 3_500.0, 1_100_000)))
        val recorder = AchievementRecorder(store)
        recorder.refresh(fastestSplits = false)

        store.facts[3] = run(3, 4_000.0, 1_000_000)
        val outcome = recorder.refresh(fastestSplits = false)!!

        assertEquals(setOf(2L, 3L), outcome.written)
        assertEquals(mapOf(3L to listOf(AchievementType.LONGEST_DISTANCE)), outcome.newlyEarned)
        assertFalse(AchievementCodec.decode(store.json[2]).single().isCurrentRecord)
    }

    @Test
    fun `with fastest splits off no points are read and a stored fastest award survives`() = runBlocking {
        val store = FakeStore(listOf(run(1, 3_000.0, 1_200_000), run(2, 3_500.0, 1_100_000)))
        val fastest = EarnedAchievement(
            type = AchievementType.FASTEST_1K,
            persona = RidePersona.RUN,
            value = 290_000.0,
            previousBest = 300_000.0,
            earnedAtEpochMillis = 2_000,
            isCurrentRecord = true,
        )
        store.json[2] = AchievementCodec.encode(
            listOf(fastest),
            AchievementType.evaluated(fastestSplits = true),
            existingJson = null,
        )

        val outcome = AchievementRecorder(store).refresh(fastestSplits = false)!!

        assertTrue(store.timed.isEmpty())
        assertEquals(mapOf(2L to listOf(AchievementType.LONGEST_DISTANCE)), outcome.newlyEarned)
        assertEquals(
            listOf(AchievementType.FASTEST_1K, AchievementType.LONGEST_DISTANCE),
            AchievementCodec.decode(store.json[2]).map { it.type },
        )
    }

    @Test
    fun `only eligible rides are timed`() = runBlocking {
        val store = FakeStore(listOf(run(1, 3_000.0, 1_200_000), run(2, 3_500.0, 1_100_000, isSample = true)))

        AchievementRecorder(store).refresh(fastestSplits = true)

        assertEquals(listOf(1L), store.timed)
    }

    @Test
    fun `a refresh told to skip after reading the history writes nothing`() = runBlocking {
        val store = FakeStore(listOf(run(1, 3_000.0, 1_200_000), run(2, 3_500.0, 1_100_000)))
        var asked = 0

        val outcome = AchievementRecorder(store).refresh(fastestSplits = false, skipIf = { asked++; true })

        assertNull(outcome)
        assertEquals(1, asked)
        assertTrue(store.writes.isEmpty())
    }
}
