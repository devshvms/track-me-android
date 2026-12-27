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
class RestoreInterleavingTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java
    ).build()
    private val dao = db.rideDao()
    private val ride = RideEntity(startTime = 1000L, endTime = 9000L, isSynced = true, firestoreId = "fixture")
    private val point = GPSPointEntity(rideId = 0, latitude = 0.0, longitude = 0.0, altitude = 0.0,
        accuracy = 1f, speed = 1f, timestamp = 2000L, isPaused = false)

    @After fun close() = db.close()

    @Test fun staleReadsVersusTransactionalRestoreAndRepeatedStop() = runBlocking {
        // Freeze both reads before the first write to force the vulnerable interleaving.
        suspend fun restore(prefix: String, guarded: Boolean): Int {
            val docs = (1..3).map { ride.copy(firestoreId = "$prefix-$it", startTime = it * 1000L) }
            val snapshots = List(2) { dao.getKnownFirestoreIds().toSet() }
            for (known in snapshots) {
                for (doc in docs) {
                    if (doc.firestoreId in known) continue
                    if (guarded) {
                        db.restoreCloudRide(doc, listOf(point))
                    } else {
                        val id = dao.insertRide(doc)
                        dao.insertGPSPoints(listOf(point.copy(rideId = id)))
                    }
                }
            }
            val rows = dao.getAllRidesWithPointsSync().filter { it.ride.firestoreId?.startsWith(prefix) == true }
            assertTrue(rows.all { it.points.size == 1 })
            return rows.size
        }
        assertEquals(6, restore("before", false))
        assertEquals(3, restore("after", true))

        val local = ride.copy(firestoreId = null, isSynced = false)
        val id = dao.insertRide(local)
        repeat(2) { dao.updateRide(local.copy(id = id, endTime = 9999L)) }
        assertEquals(1, dao.getAllRidesWithPointsSync().count { it.ride.id == id })
    }
}
