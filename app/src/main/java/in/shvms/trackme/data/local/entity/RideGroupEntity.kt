package `in`.shvms.trackme.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * TASK-418 / SCOPE_1.9.6 §4 — additive local storage for reversible ride joins.
 *
 * Syncs to sibling `users/{uid}/ride_groups/{groupId}` (never into `users/{uid}/rides`).
 * Full join/undo/projection logic ships behind `rx_join_rides` in `TASK-427`.
 */
@Entity(tableName = "ride_groups")
data class RideGroupEntity(
    @PrimaryKey
    val groupId: String,
    val schemaVersion: Int = 1,
    val persona: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val isActive: Boolean = true,
    val isSynced: Boolean = false,
    val seamsJson: String = "[]",
    val title: String? = null,
)

@Entity(
    tableName = "ride_group_legs",
    foreignKeys = [
        ForeignKey(
            entity = RideGroupEntity::class,
            parentColumns = ["groupId"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [
        Index(value = ["groupId"]),
        Index(value = ["sourceRideId"], unique = true),
    ],
)
data class RideGroupLegEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val groupId: String,
    val sourceRideId: String,
    val legOrder: Int,
)
