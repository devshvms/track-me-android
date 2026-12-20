package `in`.shvms.trackme.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import `in`.shvms.trackme.data.local.entity.RideGroupEntity
import `in`.shvms.trackme.data.local.entity.RideGroupLegEntity

/**
 * TASK-418 — minimal DAO for additive `ride_groups` and `ride_group_legs` tables.
 * Full join/undo/projection coordination lands in `TASK-427`.
 *
 * NOTE: `@JvmSuppressWildcards` + non-`Unit` mutating `suspend` returns match [RideDao] for
 * Room 2.6.1 + KSP 2.3.2; wrap multi-statement writes with `database.withTransaction { ... }`.
 */
@Dao
@JvmSuppressWildcards
interface RideGroupDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: RideGroupEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLegs(legs: List<RideGroupLegEntity>): List<Long>

    @Query("SELECT * FROM ride_groups WHERE isActive = 1 ORDER BY createdAtMillis DESC")
    suspend fun getActiveGroups(): List<RideGroupEntity>

    @Query("SELECT * FROM ride_groups WHERE groupId = :groupId LIMIT 1")
    suspend fun getGroupById(groupId: String): RideGroupEntity?

    @Query("SELECT * FROM ride_group_legs WHERE groupId = :groupId ORDER BY legOrder ASC")
    suspend fun getLegsForGroup(groupId: String): List<RideGroupLegEntity>

    @Query("UPDATE ride_groups SET isActive = 0, updatedAtMillis = :updatedAtMillis WHERE groupId = :groupId")
    suspend fun deactivateGroup(groupId: String, updatedAtMillis: Long): Int

    @Query("DELETE FROM ride_groups WHERE groupId = :groupId")
    suspend fun deleteGroupById(groupId: String): Int
}
