package `in`.shvms.trackme.data.local

import `in`.shvms.trackme.data.remote.restoreCloudRide
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.RideEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class CloudRideRestoreTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java
    ).build()
    private val dao = db.rideDao()
    private val ride = RideEntity(startTime = 1000L, endTime = 9000L, isSynced = true, firestoreId = "fixture")
    private val point = GPSPointEntity(rideId = 0, latitude = 0.0, longitude = 0.0, altitude = 0.0,
        accuracy = 1f, speed = 1f, timestamp = 2000L, isPaused = false)

    @After fun close() = db.close()

    @Test fun overlappingDownloadsCommitOneParentWithOneTrack() = runBlocking {
        val staleSnapshots = List(4) { dao.getKnownFirestoreIds() }
        val results = staleSnapshots.map { known ->
            async(Dispatchers.IO) {
                ride.firestoreId !in known && db.restoreCloudRide(ride, listOf(point))
            }
        }.awaitAll()
        assertEquals(1, results.count { it })
        val restored = dao.getAllRidesWithPointsSync().single()
        assertEquals(restored.ride.id, restored.points.single().rideId)
        assertFalse(db.restoreCloudRide(ride, emptyList()))
    }

    @Test fun distinctCloudIdsAndLocalRowsSurviveIdenticalMetrics() = runBlocking {
        dao.insertRide(ride.copy(firestoreId = null, isSynced = false))
        assertTrue(db.restoreCloudRide(ride, emptyList()))
        assertTrue(db.restoreCloudRide(ride.copy(firestoreId = "other"), emptyList()))
        assertEquals(3, dao.getAllRidesWithPointsSync().size)
    }

    @Test fun pendingDeleteDoesNotComeBack() = runBlocking {
        dao.insertRide(ride.copy(pendingDelete = true))
        assertFalse(db.restoreCloudRide(ride, listOf(point)))
        assertTrue(dao.getAllRidesWithPointsSync().single().ride.pendingDelete)
    }

    @Test fun failedPointWriteRollsBackParentAndAllowsRetry() = runBlocking {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER reject_point BEFORE INSERT ON gps_points BEGIN SELECT RAISE(ABORT, 'fixture'); END")
        assertTrue(runCatching { db.restoreCloudRide(ride, listOf(point)) }.isFailure)
        assertFalse(dao.hasCloudRide("fixture"))
        sql.execSQL("DROP TRIGGER reject_point")
        assertTrue(db.restoreCloudRide(ride, listOf(point)))
        assertEquals(1, dao.getAllRidesWithPointsSync().single().points.size)
    }
}
