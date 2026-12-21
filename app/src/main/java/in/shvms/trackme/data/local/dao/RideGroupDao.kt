package `in`.shvms.trackme.data.local.dao

import kotlinx.coroutines.flow.Flow
import `in`.shvms.trackme.data.local.Membership
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.data.local.entity.RideGroupEntity
import `in`.shvms.trackme.data.local.entity.RideGroupLegEntity

private const val MEMBERSHIP_SQL = """
    SELECT l.groupId, r.id AS localId, l.legOrder, r.isSynced IS 1 AS synced
    FROM ride_group_legs l JOIN ride_groups g ON g.groupId = l.groupId
    LEFT JOIN rides r ON COALESCE(r.firestoreId, CAST(r.id AS TEXT)) = l.sourceRideId
        AND r.pendingDelete = 0 AND r.endTime IS NOT NULL AND r.isSample = 0
    WHERE g.isActive = 1 ORDER BY l.groupId, l.legOrder
"""

/**
 * TASK-418 — minimal DAO for additive `ride_groups` and `ride_group_legs` tables.
 * Full join/undo/projection coordination lands in `TASK-427`.
 *
 * NOTE: `@JvmSuppressWildcards` + non-`Unit` mutating `suspend` returns match [RideDao] for
 * Room 2.6.1 + KSP 2.3.2; `@Upsert` avoids REPLACE-induced cascade deletes on `ride_group_legs`,
 * and [deactivateGroup] wraps delete + deactivate inside `db.withTransaction` atomically.
 */
@Dao
@JvmSuppressWildcards
abstract class RideGroupDao(private val db: AppDatabase) {
    @Query(MEMBERSHIP_SQL)
    abstract fun observeMembership(): Flow<List<Membership>>

    @Query(MEMBERSHIP_SQL)
    abstract suspend fun membership(): List<Membership>

    @Query("SELECT * FROM ride_groups WHERE isSynced = 0 ORDER BY isActive ASC")
    abstract suspend fun unsynced(): List<RideGroupEntity>

    @Query("DELETE FROM ride_groups")
    abstract suspend fun clearGroups(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM rides WHERE firestoreId = :key AND pendingDelete = 0)")
    abstract suspend fun isUploaded(key: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM rides WHERE firestoreId = :key AND source = 'IMPORTED')")
    abstract suspend fun isImported(key: String): Boolean

    @Query("UPDATE rides SET source = 'IMPORTED' WHERE firestoreId = :key AND source != 'IMPORTED'")
    abstract suspend fun restoreImported(key: String): Int

    @Query("SELECT g.* FROM ride_groups g JOIN ride_group_legs l ON g.groupId = l.groupId WHERE l.sourceRideId = :key")
    abstract suspend fun owner(key: String): RideGroupEntity?

    @Query("UPDATE ride_groups SET isSynced = 1 WHERE groupId = :id AND updatedAtMillis = :stamp AND isActive = :active")
    abstract suspend fun markSynced(id: String, stamp: Long, active: Boolean): Int

    @Upsert
    abstract suspend fun upsertGroup(group: RideGroupEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertLegs(legs: List<RideGroupLegEntity>): List<Long>

    @Query("SELECT * FROM ride_groups WHERE isActive = 1 ORDER BY createdAtMillis DESC")
    abstract suspend fun getActiveGroups(): List<RideGroupEntity>

    @Query("SELECT * FROM ride_groups WHERE groupId = :groupId LIMIT 1")
    abstract suspend fun getGroupById(groupId: String): RideGroupEntity?

    @Query("SELECT * FROM ride_group_legs WHERE groupId = :groupId ORDER BY legOrder ASC")
    abstract suspend fun getLegsForGroup(groupId: String): List<RideGroupLegEntity>

    @Query("UPDATE ride_groups SET isActive = 0, isSynced = 0, updatedAtMillis = :updatedAtMillis WHERE groupId = :groupId")
    abstract suspend fun markGroupInactive(groupId: String, updatedAtMillis: Long): Int

    @Query("DELETE FROM ride_group_legs WHERE groupId = :groupId")
    abstract suspend fun deleteLegsForGroup(groupId: String): Int

    suspend fun deactivateGroup(groupId: String, updatedAtMillis: Long): Int =
        db.withTransaction {
            deleteLegsForGroup(groupId)
            markGroupInactive(groupId, updatedAtMillis)
        }

    @Query("DELETE FROM ride_groups WHERE groupId = :groupId")
    abstract suspend fun deleteGroupById(groupId: String): Int
}
