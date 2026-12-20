package `in`.shvms.trackme.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.data.local.entity.RideGroupEntity
import `in`.shvms.trackme.data.local.entity.RideGroupLegEntity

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

    @Query("UPDATE ride_groups SET isActive = 0, updatedAtMillis = :updatedAtMillis WHERE groupId = :groupId")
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
