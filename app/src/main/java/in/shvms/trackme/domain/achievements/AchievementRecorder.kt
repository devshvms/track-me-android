package `in`.shvms.trackme.domain.achievements

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * TASK-422: keeps every Run and Walk row's `earnedAchievementsJson` in step with the history that
 * exists now.
 *
 * Each refresh replays the whole history through [AchievementLedger], so a new activity, a trim, a
 * delete, a restore or an undo all end with the same answer a fresh install would reach. Callers
 * must not refresh part-way through a cloud restore: [AchievementLedger.derive] needs the complete
 * history, or records go to whichever rides had arrived.
 *
 * Writes are targeted and local. Nothing here marks a ride for upload: the stored value is a cache of
 * a replay any device can repeat, and beating a record changes the older ride's current-record marker,
 * which must not re-upload that ride. The ride being saved is uploaded by its own save path, so it
 * carries its awards when the refresh runs before that upload.
 */
internal class AchievementRecorder(private val store: Store) {

    /** One stored Run or Walk, as its row reads now. Efforts are timed here, not by the store. */
    data class StoredRide(
        val rideId: Long,
        val facts: AchievementRide,
        val earnedJson: String?,
    )

    interface Store {
        /** Every Run and Walk on the device, including ones waiting to be deleted. */
        suspend fun runsAndWalks(): List<StoredRide>

        /** The ride's points for timing, oldest first. Only read while `rx_fastest_splits` is on. */
        suspend fun effortSamples(rideId: Long): List<EffortSample>

        /** A targeted write of the one column. */
        suspend fun saveEarned(rideId: Long, json: String?)
    }

    data class Outcome(
        /** Rows whose stored value changed. */
        val written: Set<Long>,
        /** Types each ride holds now that its row did not hold before. Telemetry fires for the saved ride only. */
        val newlyEarned: Map<Long, List<AchievementType>>,
    )

    private val mutex = Mutex()

    /**
     * [fastestSplits] is `rx_fastest_splits`. Off, efforts are not timed and stored fastest awards stay as they are.
     *
     * [skipIf] is asked under the lock, after the history is read, and a true answer ends the run
     * with nothing written (null). TASK-440: that's how a silent recompute stands aside for a ride
     * that is still being finalized.
     */
    suspend fun refresh(fastestSplits: Boolean, skipIf: () -> Boolean = { false }): Outcome? = mutex.withLock {
        val stored = store.runsAndWalks()
        if (skipIf()) return@withLock null
        val rides = stored.map { ride ->
            if (!fastestSplits || !ride.facts.isEligible) {
                ride.facts
            } else {
                val samples = store.effortSamples(ride.rideId)
                ride.facts.copy(
                    fastest1kMillis = FastestEffort.fastestMillis(samples, 1_000.0, ride.facts.persona),
                    fastest5kMillis = FastestEffort.fastestMillis(samples, 5_000.0, ride.facts.persona),
                )
            }
        }
        val book = AchievementLedger.derive(rides, fastestSplits)

        val written = LinkedHashSet<Long>()
        val newlyEarned = LinkedHashMap<Long, List<AchievementType>>()
        for (ride in stored) {
            val next = book.storedJson(ride.facts.rideKey, ride.earnedJson)
            if (next == ride.earnedJson) continue
            val before = AchievementCodec.decode(ride.earnedJson).mapTo(HashSet()) { it.type }
            val gained = AchievementCodec.decode(next).map { it.type }.filter { it !in before }
            store.saveEarned(ride.rideId, next)
            written += ride.rideId
            if (gained.isNotEmpty()) newlyEarned[ride.rideId] = gained
        }
        Outcome(written, newlyEarned)
    }
}
