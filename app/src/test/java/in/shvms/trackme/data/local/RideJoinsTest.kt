package `in`.shvms.trackme.data.local

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import `in`.shvms.trackme.data.local.entity.*
import `in`.shvms.trackme.data.remote.FeatureFlagsManager
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.processor.RideGaps
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RideJoinsTest {
    private fun leg(id: Long, start: Long, north: Double = 0.0, source: String = "RECORDED"): RideWithPoints {
        val ride = RideEntity(id, start, start + 60_000L, persona = "WALK", source = source,
            postRideCalculation = PostRideCalculation(2f, 50.0, 1f, 10000),
            dashboardActiveDurationMillis = 50_000, qualifiesForStats = true)
        val point = GPSPointEntity(rideId = id, latitude = Math.toDegrees(north / 6_371_000.0),
            longitude = 0.0, altitude = 0.0, accuracy = 2f, speed = 1f, timestamp = start,
            isPaused = false, cumulativeDistanceMeters = 0.0)
        return RideWithPoints(ride, List(7) { index ->
            point.copy(timestamp = start + index * 10_000L, cumulativeDistanceMeters = index * 50.0 / 6)
        })
    }

    @Test fun exactBoundsAreInclusiveAndEveryPairMustPass() {
        val first = leg(1, 1)
        val second = leg(2, 3_660_001, 100.0)
        assertNotNull(joinPlan(listOf(second, first)))
        assertNull(joinPlan(listOf(first, leg(2, 3_660_002))))
        assertNull(joinPlan(listOf(first, leg(2, 65_000, 101.0), leg(3, 135_000))))
        assertNull(joinPlan(listOf(first, leg(2, 60_001))))
        assertNull(joinPlan(listOf(first, second.copy(points = emptyList()))))
        assertNull(joinPlan(listOf(first, second.copy(ride = second.ride.copy(persona = "RUN")))))
    }

    @Test fun seamHasNoDistanceAndCreditSkipsImports() {
        val first = leg(1, 1)
        val plan = checkNotNull(joinPlan(listOf(first, leg(2, 80_001, 45.0, "IMPORTED"))))
        val ride = plan.project()
        assertEquals(100.0, plan.distance, 0.0)
        assertEquals(50.0, plan.creditedDistance, 0.0)
        assertEquals(20_000L, plan.gaps.single())
        assertEquals(100_000L, ride.ride.dashboardActiveDurationMillis)
        assertEquals(50.0, checkNotNull(ride.points[6].cumulativeDistanceMeters), 0.0)
        assertEquals(50.0, checkNotNull(ride.points[7].cumulativeDistanceMeters), 0.0)
        assertEquals(100.0, checkNotNull(ride.points.last().cumulativeDistanceMeters), 0.0)
        assertEquals(2, RideGaps.recordedRuns(ride.points, RidePersona.WALK).size)
        assertFalse(first.points.last().isPaused)
    }

    @Test fun membershipIsAtomicAndSurvivesDisableUndoAndRejoin() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val flags = FeatureFlagsManager(context)
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            for (leg in listOf(leg(1, 1), leg(2, 70_001))) {
                db.rideDao().insertRide(leg.ride)
                db.rideDao().insertGPSPoints(leg.points)
            }
            val ids = setOf(1L, 2L)
            val groups = db.rideGroupDao()
            flags.applyRemoteDocument(mapOf("rx_join_rides" to true))
            assertTrue(db.createJoin(ids, flags))
            assertFalse(db.createJoin(ids, flags))
            val key = groups.membership().validGroups().keys.single()
            flags.applyRemoteDocument(emptyMap())
            assertTrue(db.joinMembership(flags).first().isEmpty())
            assertFalse(db.createJoin(ids, flags))
            flags.applyRemoteDocument(mapOf("rx_join_rides" to true))
            assertEquals(ids.toList(), db.joinMembership(flags).first().validGroups()[key])
            groups.deactivateGroup(key, System.currentTimeMillis())
            assertTrue(groups.membership().isEmpty())
            assertTrue(db.createJoin(ids, flags))
            db.rideDao().deleteRide(2L)
            assertTrue(groups.membership().validGroups().isEmpty())
            assertNotNull(db.rideDao().getRideWithPointsById(1L))
        } finally {
            flags.clearRemoteOverrides()
            db.close()
        }
    }
}
