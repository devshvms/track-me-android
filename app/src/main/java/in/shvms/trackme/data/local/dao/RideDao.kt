package `in`.shvms.trackme.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import kotlinx.coroutines.flow.Flow

/**
 * SCOPE_1.8.7 §6.1.3 #12a / §6.1.2 #10b — the three columns the history-derived features need.
 *
 * A projection rather than `RideEntity` on purpose: these features read the rider's whole recent
 * history at once, and pulling full rows (route polylines included) to look at a weekday would make
 * a settings screen pay for data it never touches.
 */
/** TASK-422: the three point columns fastest-effort timing reads. */
data class EffortPointRow(
    val timestamp: Long,
    val cumulativeDistanceMeters: Double?,
    val isPaused: Boolean,
    val pauseOrigin: PauseOrigin?,
)

data class RideHistoryRow(
    val startTime: Long,
    val dashboardActiveDurationMillis: Long,
    val persona: String,
)

/** TASK-470: minimal columns Classic Home's recap readiness check reads (excludes route polylines). */
data class ClassicRecapRideRow(
    val startTime: Long,
    val endTime: Long?,
    val isSample: Boolean,
    val pendingDelete: Boolean,
    val distance: Double?,
)

/** History-list projection. Deliberately excludes the relation to gps_points. */
data class HistoryRideSummary(
    val id: Long,
    val startTime: Long,
    val endTime: Long?,
    val isSynced: Boolean,
    val firestoreId: String?,
    val title: String?,
    val persona: String,
    val isSample: Boolean,
    val pendingDelete: Boolean,
    val distance: Double?,
    val avgSpeed: Float?,
    val dashboardActiveDurationMillis: Long,
    val dashboardMetadataVersion: Int,
    val dashboardPointCount: Int,
    /** TASK-231: the card's route shape, on the row. Still no join to gps_points. */
    val dashboardRoutePolyline: String?,
    /** TASK-232: recorded during a group session. */
    val wasGroupRide: Boolean,
    /** TASK-232: riders in that group, including this one. Null when never observed. */
    val groupRiderCount: Int?,
    /** TASK-366 / SCOPE_1.9.3: whether any portion of this ride was live shared. */
    val isBroadcasted: Boolean = false,
    /** TASK-366 / SCOPE_1.9.3: "FULL", "PARTIAL", or null. */
    val liveShareMode: String? = null,
)

@Dao
@JvmSuppressWildcards
interface RideDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRide(ride: RideEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM rides WHERE firestoreId = :documentId)")
    suspend fun hasCloudRide(documentId: String): Boolean

    @Update
    suspend fun updateRide(ride: RideEntity): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGPSPoint(point: GPSPointEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertGPSPoints(points: List<GPSPointEntity>): List<Long>

    /** The onboarding sample. TASK-441: QA fixtures are samples too, but never stand in for it. */
    @Query("SELECT id FROM rides WHERE isSample = 1 AND source != 'QA_FIXTURE' LIMIT 1")
    suspend fun getSampleRideId(): Long?

    /** TASK-441: the debug QA importer's rides, for its delete-all. */
    @Query("SELECT id FROM rides WHERE source = 'QA_FIXTURE'")
    suspend fun getQaFixtureRideIds(): List<Long>

    /**
     * TASK-275: the import duplicate check, by track identity rather than by file identity.
     *
     * Excludes rows on their way out, so re-importing a ride you have just deleted is allowed --
     * `pendingDelete` means the user asked for it gone, and refusing the re-import would strand
     * them until the cloud batch commits.
     */
    @Query("SELECT COUNT(*) FROM rides WHERE contentHash = :hash AND pendingDelete = 0")
    suspend fun countByContentHash(hash: String): Int

    @Transaction
    @Query("SELECT * FROM rides ORDER BY startTime DESC")
    fun getAllRidesWithPoints(): Flow<List<RideWithPoints>>

    @Transaction
    @Query("SELECT * FROM rides ORDER BY startTime DESC")
    suspend fun getAllRidesWithPointsSync(): List<RideWithPoints>


    @Transaction
    @Query("SELECT * FROM rides WHERE endTime IS NOT NULL AND endTime > 0 ORDER BY startTime DESC")
    fun getAllCompletedRidesWithPoints(): Flow<List<RideWithPoints>>

    @Query(
        """
        SELECT startTime, endTime, isSample, pendingDelete, distance
        FROM rides
        WHERE endTime IS NOT NULL AND endTime > 0
          AND isSample = 0
          AND pendingDelete = 0
          AND distance IS NOT NULL AND distance > 0
        ORDER BY startTime DESC
        """
    )
    fun getClassicRecapEligibleRows(): Flow<List<ClassicRecapRideRow>>

    @Query(
        """
        SELECT id, startTime, endTime, isSynced, firestoreId, title, persona, isSample,
               pendingDelete, distance, avgSpeed, dashboardActiveDurationMillis,
               dashboardMetadataVersion, dashboardPointCount, dashboardRoutePolyline,
               wasGroupRide, groupRiderCount, isBroadcasted, liveShareMode
        FROM rides
        WHERE endTime IS NOT NULL AND endTime > 0
        ORDER BY startTime DESC
        """
    )
    fun getAllCompletedRideSummaries(): Flow<List<HistoryRideSummary>>

    /**
     * TASK-232: Community's list. The rider's own rides, recorded while a group was live.
     *
     * Same projection and the same deliberate exclusion of gps_points as the History list -- this
     * is a read of local ride records and nothing else. There is no membership table to join
     * against and there is not going to be one.
     */
    @Query(
        """
        SELECT id, startTime, endTime, isSynced, firestoreId, title, persona, isSample,
               pendingDelete, distance, avgSpeed, dashboardActiveDurationMillis,
               dashboardMetadataVersion, dashboardPointCount, dashboardRoutePolyline,
               wasGroupRide, groupRiderCount, isBroadcasted, liveShareMode
        FROM rides
        WHERE endTime IS NOT NULL AND endTime > 0
          AND wasGroupRide = 1
          AND pendingDelete = 0
        ORDER BY startTime DESC
        """
    )
    fun getGroupRideSummaries(): Flow<List<HistoryRideSummary>>

    @Query("SELECT * FROM rides WHERE endTime IS NULL OR endTime <= 0")
    suspend fun getUncompletedRides(): List<RideEntity>

    @Transaction
    @Query("SELECT * FROM rides WHERE id = :rideId")
    suspend fun getRideWithPointsById(rideId: Long): RideWithPoints?

    @Query("SELECT * FROM rides WHERE id = :rideId")
    fun getRideFlow(rideId: Long): Flow<RideEntity?>
    
    @Query("SELECT * FROM gps_points WHERE rideId = :rideId ORDER BY timestamp ASC")
    fun getPointsForRide(rideId: Long): Flow<List<GPSPointEntity>>

    @Query("SELECT * FROM gps_points WHERE rideId = :rideId ORDER BY timestamp ASC")
    suspend fun getPointsForRideSync(rideId: Long): List<GPSPointEntity>

    @Query("DELETE FROM rides WHERE id = :rideId")
    suspend fun deleteRide(rideId: Long): Int

    /**
     * SCOPE_1.7.3 §0 contract 5 — mark a ride as on its way out, before the cloud batch runs.
     *
     * Written as a targeted UPDATE rather than through [updateRide] so it cannot race with any
     * other in-flight edit of the same row and accidentally write back a stale copy of the ride.
     */
    @Query("UPDATE rides SET pendingDelete = :pending WHERE id = :rideId")
    suspend fun setPendingDelete(rideId: Long, pending: Boolean): Int

    /**
     * SCOPE_1.8.9 §13 — what the ride earned, written once at save. A targeted UPDATE for the same
     * reason as [setPendingDelete]: it cannot write back a stale copy of anything else on the row.
     */
    @Query("UPDATE rides SET revealKind = :kind, revealPreviousBest = :previousBest, revealMilestoneCount = :milestoneCount WHERE id = :rideId")
    suspend fun setEarnedReveal(rideId: Long, kind: String, previousBest: Double?, milestoneCount: Int?): Int

    /** TASK-422: every Run and Walk, for the achievement replay. Rows waiting to be deleted are included. */
    @Query("SELECT * FROM rides WHERE persona IN ('RUN', 'WALK')")
    suspend fun getRunsAndWalks(): List<RideEntity>

    /** TASK-422: only the columns effort timing reads, oldest first. */
    @Query("SELECT timestamp, cumulativeDistanceMeters, isPaused, pauseOrigin FROM gps_points WHERE rideId = :rideId ORDER BY timestamp ASC, id ASC")
    suspend fun getEffortPoints(rideId: Long): List<EffortPointRow>

    /**
     * TASK-422: what the activity holds now. A targeted UPDATE, like [setEarnedReveal], and it leaves
     * `isSynced` alone: a changed current-record marker must not re-upload an older ride.
     */
    @Query("UPDATE rides SET earnedAchievementsJson = :json WHERE id = :rideId")
    suspend fun setEarnedAchievements(rideId: Long, json: String?): Int

    /** SCOPE_1.8.9 §7 — the cached place labels for the trimmed route's ends. */
    @Query("UPDATE rides SET placeLabelStart = :start, placeLabelEnd = :end WHERE id = :rideId")
    suspend fun setPlaceLabels(rideId: Long, start: String?, end: String?): Int

    /** Rides flagged for deletion that never completed one — swept at startup. */
    @Query("SELECT * FROM rides WHERE pendingDelete = 1")
    suspend fun getPendingDeleteRides(): List<RideEntity>

    @Query("DELETE FROM gps_points WHERE rideId = :rideId")
    suspend fun deletePointsForRide(rideId: Long): Int

    /**
     * TASK-369: Prunes trailing indoor dwell GPS points recorded after the dwell anchor was established.
     */
    @Query("DELETE FROM gps_points WHERE rideId = :rideId AND timestamp > :afterTimestamp")
    suspend fun deletePointsAfterTimestamp(rideId: Long, afterTimestamp: Long): Int

    /**
     * SCOPE_1.8.7 §6.1.5 #23: how many rides are waiting for the cloud.
     *
     * `pendingDelete = 0` because a ride on its way out is not a ride at risk — counting it would
     * tell someone their backup is failing to save something they asked us to remove. `isSample = 0`
     * for the same reason: the first-run fixture is local by design and never syncs.
     */
    @Query("SELECT COUNT(*) FROM rides WHERE isSynced = 0 AND pendingDelete = 0 AND isSample = 0")
    suspend fun countUnsyncedRides(): Int

    /**
     * TASK-395: IDs of local rides eligible for cloud upload without materializing `gps_points`.
     */
    @Query("SELECT id FROM rides WHERE isSynced = 0 AND pendingDelete = 0 AND isSample = 0 ORDER BY startTime DESC")
    suspend fun getUnsyncedEligibleRideIds(): List<Long>

    /**
     * TASK-395: Known cloud document IDs without loading ride rows or `gps_points`.
     */
    @Query("SELECT firestoreId FROM rides WHERE firestoreId IS NOT NULL")
    suspend fun getKnownFirestoreIds(): List<String>

    /**
     * SCOPE_1.8.7 §6.1.3 #12a and §6.1.2 #10b: the rider's own history, as the few columns those
     * two need and nothing else.
     *
     * `qualifiesForStats = 1` reuses the bar the rest of the app already applies to "is this a real
     * activity" — a 40-second accidental start should not get a vote on when someone usually rides.
     * `isSample = 0` keeps the first-run fixture out: suggesting a slot derived from demo data would
     * be the app inventing a routine and attributing it to the user, which is the exact failure
     * scenario 12 was cut for.
     *
     * Bounded and newest-first. A rider's routine two years ago is not their routine, and an
     * unbounded scan on the main history table for a settings screen is a jank source.
     */
    @Query(
        """
        SELECT startTime, dashboardActiveDurationMillis, persona FROM rides
        WHERE qualifiesForStats = 1 AND pendingDelete = 0 AND isSample = 0
        ORDER BY startTime DESC LIMIT :limit
        """
    )
    suspend fun recentHistorySamples(limit: Int = 60): List<RideHistoryRow>

    @Query("DELETE FROM gps_points WHERE rideId IN (SELECT id FROM rides WHERE isSynced = 1)")
    suspend fun deleteSyncedPoints(): Int

    @Query("DELETE FROM rides WHERE isSynced = 1")
    suspend fun deleteSyncedRides(): Int

    @Query("UPDATE rides SET isSynced = 0, firestoreId = NULL")
    suspend fun markAllAsUnsynced(): Int

    @Query("DELETE FROM gps_points")
    suspend fun deleteAllPoints(): Int

    @Query("DELETE FROM rides")
    suspend fun deleteAllRides(): Int

    /** TASK-445: whether at least one completed non-sample local ride exists on this install. */
    @Query("SELECT EXISTS(SELECT 1 FROM rides WHERE isSample = 0 AND pendingDelete = 0 AND endTime IS NOT NULL)")
    suspend fun hasCompletedRealRide(): Boolean
}
