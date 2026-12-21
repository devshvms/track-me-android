package `in`.shvms.trackme.domain.achievements

/**
 * TASK-422 Slice 2b / SCOPE_1.9.6 §4 ("Wait"): whether the phone is known to hold the rider's whole
 * Run/Walk history, so a new award can't be a false "longest" or "fastest".
 *
 * Unknown is never complete. That's why a cloud count must come from a server read in this session:
 * `FirestoreSyncManager.totalCloudRidesCount` starts at 0 and stays 0 when its query fails, so it
 * can't tell "no cloud rides" from "don't know".
 */
internal object HistoryCompleteness {
    fun isComplete(
        signedIn: Boolean,
        /** The rider's cloud ride count from a server read in this session; null until one succeeds. */
        serverCloudRideCount: Int?,
        /** Local rides linked to a cloud document (`firestoreId != null`). */
        localCloudRideCount: Int,
        /** Cloud paging walked past the rider's last document in this session. */
        cloudPagingReachedEnd: Boolean = false,
    ): Boolean = when {
        // Signed out counts only when nothing here came from a cloud account: auth that hasn't
        // restored yet at launch must not open the gate on a partial history.
        !signedIn -> localCloudRideCount == 0
        // Everything the cloud would hand over is already here, even if its count disagrees
        // (a document the client can't read would otherwise hold the gate shut forever).
        cloudPagingReachedEnd -> true
        serverCloudRideCount == null -> false
        else -> localCloudRideCount >= serverCloudRideCount
    }
}

/**
 * TASK-422 Slice 2b: when stored awards are brought up to date, and which count as "earned".
 *
 * Nothing new is awarded until [historyComplete] says the phone holds the whole history; awards
 * already stored keep showing. [reconcile] then recomputes everything silently (no reveal, no
 * telemetry), so records land on the activities that earned them. Only a ride saved while the
 * history is already complete reports `achievement_earned`, and only for that ride.
 */
internal class AchievementSync(
    private val recorder: AchievementRecorder,
    /** `rx_achievements`. Off, nothing is written: fail closed. */
    private val achievementsOn: () -> Boolean,
    /** `rx_fastest_splits`. */
    private val fastestSplitsOn: () -> Boolean,
    private val historyComplete: suspend () -> Boolean,
    private val earned: (AchievementType) -> Unit,
) {
    /** After a ride is saved. Telemetry covers [rideId] alone, never what the replay moved elsewhere. */
    suspend fun rideSaved(rideId: Long): AchievementRecorder.Outcome? {
        if (!achievementsOn() || !historyComplete()) return null
        val outcome = recorder.refresh(fastestSplitsOn())
        outcome.newlyEarned[rideId].orEmpty().forEach(earned)
        return outcome
    }

    /** At launch, when the history completes, and when a switch turns on: a silent recompute. */
    suspend fun reconcile(): AchievementRecorder.Outcome? {
        if (!achievementsOn() || !historyComplete()) return null
        return recorder.refresh(fastestSplitsOn())
    }
}
