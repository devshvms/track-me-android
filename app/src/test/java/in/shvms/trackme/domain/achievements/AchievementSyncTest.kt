package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.domain.model.RidePersona
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK-422 Slice 2b / SCOPE_1.9.6 §4: "Wait" for the whole history, then recompute silently. */
class AchievementSyncTest {

    private class FakeStore(rides: List<AchievementRide>) : AchievementRecorder.Store {
        val facts = rides.associateBy { it.rideKey.toLong() }.toMutableMap()
        val json = mutableMapOf<Long, String?>()
        val writes = mutableListOf<Long>()
        override suspend fun runsAndWalks() = facts.map { (id, ride) -> AchievementRecorder.StoredRide(id, ride, json[id]) }
        override suspend fun effortSamples(rideId: Long): List<EffortSample> = emptyList()
        override suspend fun saveEarned(rideId: Long, json: String?) {
            writes += rideId
            this.json[rideId] = json
        }
    }

    private fun run(id: Long, meters: Double) = AchievementRide(
        rideKey = id.toString(),
        startedAtEpochMillis = id * 1_000,
        persona = RidePersona.RUN,
        source = RideSource.RECORDED,
        distanceMeters = meters,
        movingMillis = 1_000_000,
        isSample = false,
    )

    private class Harness(rides: List<AchievementRide>, var complete: Boolean, var achievements: Boolean = true) {
        val store = FakeStore(rides)
        val reported = mutableListOf<AchievementType>()
        val errors = mutableListOf<Throwable>()
        val sync = AchievementSync(
            recorder = AchievementRecorder(store),
            achievementsOn = { achievements },
            fastestSplitsOn = { false },
            historyComplete = { complete },
            earned = { reported += it },
            reportError = { errors += it },
        )
    }

    @Test
    fun `the history is complete only when that is known`() {
        // Signed out: complete only when nothing here came from a cloud account.
        assertTrue(HistoryCompleteness.isComplete(signedIn = false, serverCloudRideCount = null, localCloudRideCount = 0))
        assertFalse(HistoryCompleteness.isComplete(signedIn = false, serverCloudRideCount = null, localCloudRideCount = 3))
        // Signed in with no server count this session: unknown, so wait.
        assertFalse(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = null, localCloudRideCount = 0))
        assertFalse(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = null, localCloudRideCount = 40))
        // A server count: no cloud rides, or every one of them is here.
        assertTrue(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = 0, localCloudRideCount = 0))
        assertFalse(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = 40, localCloudRideCount = 39))
        assertTrue(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = 40, localCloudRideCount = 40))
        assertTrue(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = 40, localCloudRideCount = 41))
        // Paging reached the end: nothing left to fetch, whatever the count says.
        assertTrue(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = null, localCloudRideCount = 5, cloudPagingReachedEnd = true))
        assertTrue(HistoryCompleteness.isComplete(signedIn = true, serverCloudRideCount = 40, localCloudRideCount = 39, cloudPagingReachedEnd = true))
    }

    @Test
    fun `while the history is incomplete a save awards nothing, and completing it recomputes silently`() = runBlocking {
        val h = Harness(listOf(run(1, 3_000.0), run(2, 3_500.0)), complete = false)

        assertNull(h.sync.rideSaved(2))
        assertNull(h.sync.reconcile())
        assertTrue(h.store.writes.isEmpty())

        h.complete = true
        val outcome = h.sync.reconcile()!!
        assertEquals(mapOf(2L to listOf(AchievementType.LONGEST_DISTANCE)), outcome.newlyEarned)
        assertTrue("a recompute never reports achievement_earned", h.reported.isEmpty())
    }

    @Test
    fun `a save with the history complete reports only that ride's new awards`() = runBlocking {
        val h = Harness(listOf(run(1, 3_000.0), run(2, 3_500.0)), complete = true)
        h.sync.reconcile()

        // Ride 3 takes the record from ride 2: ride 2's row is rewritten, but only ride 3 reports.
        h.store.facts[3] = run(3, 4_000.0)
        val outcome = h.sync.rideSaved(3)!!
        assertEquals(setOf(2L, 3L), outcome.written)
        assertEquals(listOf(AchievementType.LONGEST_DISTANCE), h.reported)

        // Saving a ride that earns nothing reports nothing, even though the replay ran.
        h.store.facts[4] = run(4, 1_000.0)
        h.sync.rideSaved(4)
        assertEquals(listOf(AchievementType.LONGEST_DISTANCE), h.reported)
    }

    @Test
    fun `with achievements off nothing is written or reported`() = runBlocking {
        val h = Harness(listOf(run(1, 3_000.0), run(2, 3_500.0)), complete = true, achievements = false)

        assertNull(h.sync.rideSaved(2))
        assertNull(h.sync.reconcile())
        assertTrue(h.store.writes.isEmpty())
        assertTrue(h.reported.isEmpty())

        // Turning the switch on later backfills silently.
        h.achievements = true
        assertEquals(setOf(2L), h.sync.reconcile()!!.written)
        assertTrue(h.reported.isEmpty())
    }

    // TASK-440: a flag, sign-in or cloud-count change while a ride is being finalized.

    @Test
    fun `a reconcile during finalization stands aside, so the saved ride still reports its award`() = runBlocking {
        val h = Harness(listOf(run(1, 3_000.0), run(2, 3_500.0)), complete = true)
        h.sync.reconcile()
        h.store.writes.clear()

        h.sync.finalizing(3) {
            // The end time is written: ride 3 is now a finished Run in the store.
            h.store.facts[3] = run(3, 4_000.0)
            // A switch flips mid-processRide. Before TASK-440 this stored ride 3's award silently.
            assertNull(h.sync.reconcile())
            assertTrue("nothing written while ride 3 is finalizing", h.store.writes.isEmpty())

            val outcome = h.sync.rideSaved(3)!!
            assertEquals(listOf(AchievementType.LONGEST_DISTANCE), outcome.newlyEarned[3L])
        }
        assertEquals(listOf(AchievementType.LONGEST_DISTANCE), h.reported)
    }

    @Test
    fun `a reconcile skipped during finalization runs once the ride is done`() = runBlocking {
        // The history completes (a sign-in) while ride 3 finalizes, but its save sees the gate shut.
        val h = Harness(listOf(run(1, 3_000.0), run(2, 3_500.0)), complete = false)

        h.sync.finalizing(3) {
            h.store.facts[3] = run(3, 4_000.0)
            assertNull(h.sync.rideSaved(3))
            h.complete = true
            assertNull(h.sync.reconcile())
            assertTrue(h.store.writes.isEmpty())
        }

        // The deferred reconcile caught up silently: ride 3 holds the record, nothing reported.
        assertTrue(3L in h.store.writes)
        assertTrue(AchievementCodec.decode(h.store.json[3L]).any { it.type == AchievementType.LONGEST_DISTANCE })
        assertTrue("a recompute never reports achievement_earned", h.reported.isEmpty())
    }

    @Test
    fun `finalization that ends early or throws still releases reconcile`() = runBlocking {
        val h = Harness(listOf(run(1, 3_000.0), run(2, 3_500.0)), complete = true)

        runCatching {
            h.sync.finalizing(9) {
                assertNull(h.sync.reconcile())
                error("finalize failed")
            }
        }.also { assertEquals("finalize failed", it.exceptionOrNull()?.message) }

        // The skipped reconcile ran on the way out, and nothing is held any more.
        assertEquals(listOf(2L), h.store.writes)
        h.store.facts[3] = run(3, 4_000.0)
        assertTrue(3L in h.sync.reconcile()!!.written)
        assertTrue(h.errors.isEmpty())
    }

    @Test
    fun `a failing deferred reconcile is reported and doesn't replace the finalize result`() = runBlocking {
        val store = object : AchievementRecorder.Store {
            var failing = false
            override suspend fun runsAndWalks(): List<AchievementRecorder.StoredRide> =
                if (failing) error("db closed") else emptyList()
            override suspend fun effortSamples(rideId: Long): List<EffortSample> = emptyList()
            override suspend fun saveEarned(rideId: Long, json: String?) = Unit
        }
        val errors = mutableListOf<Throwable>()
        val sync = AchievementSync(
            recorder = AchievementRecorder(store),
            achievementsOn = { true },
            fastestSplitsOn = { false },
            historyComplete = { true },
            earned = {},
            reportError = { errors += it },
        )

        val result = sync.finalizing(1) {
            assertNull(sync.reconcile())
            store.failing = true
            "saved"
        }
        assertEquals("saved", result)
        assertEquals(listOf("db closed"), errors.map { it.message })
    }

    @Test
    fun `a server ride count only counts for the account it was read for`() {
        val tagged = ServerCloudRideCount(uid = "rider-a", count = 40)
        assertEquals(40, ServerCloudRideCount.countFor(tagged, "rider-a"))
        // Switched accounts, or a late read for the old account: unknown, so the gate stays shut.
        assertNull(ServerCloudRideCount.countFor(tagged, "rider-b"))
        assertNull(ServerCloudRideCount.countFor(tagged, null))
        assertNull(ServerCloudRideCount.countFor(null, "rider-a"))
        assertFalse(
            HistoryCompleteness.isComplete(
                signedIn = true,
                serverCloudRideCount = ServerCloudRideCount.countFor(tagged, "rider-b"),
                localCloudRideCount = 40,
            )
        )
    }
}
