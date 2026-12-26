package `in`.shvms.trackme.data.local

import android.content.SharedPreferences
import android.database.sqlite.SQLiteException
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * TASK-473. Run after migrations, before any reader or sync job sees the database.
 * The local count doubles as the completion marker in backup-excluded trackme_prefs.
 * A process death between commit and marking can only repeat an idempotent scan.
 */
internal class CloudRideCleanup(
    private val preferences: SharedPreferences,
    private val onComplete: (Int) -> Unit,
) : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        if (preferences.contains(REMOVED_COUNT)) return
        val removed = try {
            collapseCopies(db)
        } catch (_: SQLiteException) {
            // Never prevent opening History. A failed transaction rolls back and retries on reopen.
            return
        }
        if (preferences.edit().putInt(REMOVED_COUNT, removed).commit()) onComplete(removed)
    }

    private fun collapseCopies(db: SupportSQLiteDatabase): Int {
        db.beginTransaction()
        try {
            // An edited title can leave an unsynced row with a cloud ID. Preserve local edits
            // and pending deletes. Group legs already refer to the cloud ID, not the losing PK.
            val losers = mutableListOf<Long>()
            db.query(
                """
                SELECT r.id, r.firestoreId,
                       (SELECT COUNT(*) FROM gps_points p WHERE p.rideId = r.id) AS pointCount
                FROM rides r
                WHERE r.pendingDelete = 0 AND r.isSynced = 1 AND r.firestoreId IN (
                    SELECT firestoreId FROM rides
                    WHERE pendingDelete = 0 AND isSynced = 1 AND firestoreId IS NOT NULL
                    GROUP BY firestoreId HAVING COUNT(*) > 1
                )
                ORDER BY r.firestoreId, pointCount DESC, r.id ASC
                """.trimIndent()
            ).use { rows ->
                var previous: String? = null
                while (rows.moveToNext()) {
                    val key = rows.getString(1)
                    if (key.isBlank()) continue
                    if (key == previous) losers.add(rows.getLong(0))
                    previous = key
                }
            }
            for (id in losers) {
                db.execSQL("DELETE FROM gps_points WHERE rideId = ?", arrayOf<Any>(id))
                db.execSQL("DELETE FROM rides WHERE id = ?", arrayOf<Any>(id))
            }
            db.setTransactionSuccessful()
            return losers.size
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        const val REMOVED_COUNT = "cloud_restore_cleanup_198_removed"
    }
}
