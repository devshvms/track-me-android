package `in`.shvms.trackme.data.local

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.RideEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CloudRideCleanupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("cleanup-test", Context.MODE_PRIVATE)
    private val reports = mutableListOf<Int>()
    private val cleanup = CloudRideCleanup(prefs) { reports.add(it) }
    private val name = "synthetic-cleanup.db"
    private fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addCallback(cleanup).allowMainThreadQueries().build()

    private suspend fun AppDatabase.withDatabase(block: suspend (AppDatabase) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }

    private suspend fun AppDatabase.seed(key: String?, count: Int, pending: Boolean = false, synced: Boolean = true): Long {
        val id = rideDao().insertRide(RideEntity(
            startTime = 1000L, endTime = 9000L, firestoreId = key, isSynced = synced, pendingDelete = pending
        ))
        if (count > 0) rideDao().insertGPSPoints(List(count) {
            GPSPointEntity(rideId = id, latitude = 0.0, longitude = 0.0, altitude = 0.0,
                accuracy = 1f, speed = 1f, timestamp = 2000L + it, isPaused = false)
        })
        return id
    }

    @After fun clearFixtures() {
        prefs.edit().clear().commit()
        context.deleteDatabase(name)
    }

    @Test fun firstOpenKeepsMostPointsThenEarliestIdWithoutTouchingOtherRows() = runBlocking {
        val expected = linkedSetOf<Long>()
        Room.databaseBuilder(context, AppDatabase::class.java, name).build().withDatabase { db ->
            db.seed("pair", 1)
            expected.add(db.seed("pair", 3))
            expected.add(db.seed("triple", 2))
            db.seed("triple", 2)
            db.seed("triple", 0)
            expected.add(db.seed("different", 2))
            expected.add(db.seed(null, 1, synced = false))
            expected.add(db.seed(null, 1, synced = false))
            expected.add(db.seed("pair", 4, pending = true))
            expected.add(db.seed("pair", 1, synced = false))
            expected.add(db.seed(" ", 0))
            expected.add(db.seed(" ", 0))
        }
        open().withDatabase { db ->
            val rows = db.rideDao().getAllRidesWithPointsSync()
            assertEquals(expected, rows.map { it.ride.id }.toSet())
            assertEquals(14, rows.sumOf { it.points.size })
            db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM gps_points").use {
                assertTrue(it.moveToFirst())
                assertEquals(14, it.getInt(0))
            }
            assertTrue(rows.single { it.ride.pendingDelete }.points.size == 4)
            expected.add(db.seed("triple", 0))
        }
        open().withDatabase { db ->
            assertEquals(expected, db.rideDao().getAllRidesWithPointsSync().map { it.ride.id }.toSet())
        }
        assertEquals(listOf(3), reports)
        assertEquals(3, prefs.getInt(CloudRideCleanup.REMOVED_COUNT, -1))
    }

    @Test fun failedDeleteRollsBackPointsAndRetriesOnNextOpen() = runBlocking {
        open().withDatabase { db ->
            db.seed("pair", 1)
            db.seed("pair", 1)
            val sql = db.openHelper.writableDatabase
            prefs.edit().clear().commit()
            reports.clear()
            sql.execSQL("CREATE TRIGGER reject_delete BEFORE DELETE ON rides BEGIN SELECT RAISE(ABORT, 'fixture'); END")
            cleanup.onOpen(sql)
            assertFalse(prefs.contains(CloudRideCleanup.REMOVED_COUNT))
            assertTrue(reports.isEmpty())
            assertEquals(2, db.rideDao().getAllRidesWithPointsSync().sumOf { it.points.size })
            sql.execSQL("DROP TRIGGER reject_delete")
        }
        open().withDatabase { db -> assertEquals(1, db.rideDao().getAllRidesWithPointsSync().size) }
        assertEquals(listOf(1), reports)
    }

    @Test fun telemetryHasOnlyBoundedBuckets() {
        assertEquals(listOf("0", "1", "2_5", "2_5", "6_10", "6_10", "11_plus", "11_plus"),
            listOf(0, 1, 2, 5, 6, 10, 11, Int.MAX_VALUE).map(AnalyticsManager::cleanupRemovalBucket))
    }
}
