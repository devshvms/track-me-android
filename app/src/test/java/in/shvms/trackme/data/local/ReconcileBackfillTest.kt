package `in`.shvms.trackme.data.local

import `in`.shvms.trackme.data.local.dao.HistoryRideSummary
import `in`.shvms.trackme.data.local.dao.HomeDashboardDao
import `in`.shvms.trackme.data.local.dao.HomeDashboardRideProjection
import `in`.shvms.trackme.data.local.dao.HomeDashboardRoutePoint
import `in`.shvms.trackme.data.local.dao.RideDao
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The upgrade sweep had no test at all, which is why "older rides show the generic thumbnail" was a
 * question rather than an answer. TASK-231 made the route shape a *stored* fact, so every ride
 * recorded before it depends entirely on this sweep to get one.
 */
class ReconcileBackfillTest {

    private fun ride(id: Long, version: Int, pointCount: Int = 120) = RideEntity(
        id = id,
        startTime = 1_000L,
        endTime = 1_000L + 600_000L,
        dashboardActiveDurationMillis = 600_000L,
        dashboardMetadataVersion = version,
        dashboardPointCount = pointCount,
        dashboardRoutePolyline = null,
        postRideCalculation = PostRideCalculation(
            maxSpeed = 10f, distance = 5_000.0, avgSpeed = 8f, pauseDuration = 0L,
        ),
    )

    private fun points(rideId: Long, count: Int) = (0 until count).map { index ->
        GPSPointEntity(
            id = index.toLong(), rideId = rideId,
            latitude = 12.97 + index * 1e-4, longitude = 77.59 + index * 1e-4,
            altitude = 900.0, accuracy = 5f, speed = 8f,
            timestamp = 1_000L + index * 1_000L, isPaused = false,
        )
    }

    @Test
    fun `a ride left at the previous metadata version gets its route shape on upgrade`() = runTest {
        val subject = ride(id = 1L, version = 2)
        val dashboardDao = FakeDashboardDao(listOf(subject))
        val rideDao = FakeRideDao(mapOf(1L to points(1L, 120))).linkedTo(dashboardDao)
        val repository = HomeDashboardRepository(
            dashboardDao = dashboardDao,
            rideDao = rideDao,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        repository.reconcileLegacyMetadata()

        val written = rideDao.updated.getValue(1L)
        assertEquals(HOME_DASHBOARD_METADATA_VERSION, written.dashboardMetadataVersion)
        assertNotNull("the sweep must store a polyline", written.dashboardRoutePolyline)
        assertTrue(written.dashboardRoutePolyline!!.isNotEmpty())
    }

    /**
     * The case that explains a card still showing the generic glyph after the sweep: the row says
     * it once had points, but the points are gone. It must reconcile to a null polyline and then
     * **leave the candidate set**, or the paged loop never terminates.
     */
    @Test
    fun `a ride whose points are gone reconciles to no shape and stops being a candidate`() = runTest {
        val subject = ride(id = 2L, version = 2, pointCount = 340)
        val dashboardDao = FakeDashboardDao(listOf(subject))
        val rideDao = FakeRideDao(emptyMap()).linkedTo(dashboardDao)
        val repository = HomeDashboardRepository(
            dashboardDao = dashboardDao,
            rideDao = rideDao,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        repository.reconcileLegacyMetadata()

        val written = rideDao.updated.getValue(2L)
        assertNull(written.dashboardRoutePolyline)
        assertEquals(HOME_DASHBOARD_METADATA_VERSION, written.dashboardMetadataVersion)
        assertTrue("the sweep must terminate", dashboardDao.candidatePages < 10)
    }

    @Test
    fun `the sweep pages through more rides than one page holds`() = runTest {
        val rides = (1L..60L).map { ride(it, version = 2) }
        val dashboardDao = FakeDashboardDao(rides)
        val rideDao = FakeRideDao(rides.associate { it.id to points(it.id, 30) }).linkedTo(dashboardDao)
        val repository = HomeDashboardRepository(
            dashboardDao = dashboardDao,
            rideDao = rideDao,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        repository.reconcileLegacyMetadata(pageSize = 25)

        assertEquals(60, rideDao.updated.size)
        assertTrue(rideDao.updated.values.all { it.dashboardRoutePolyline != null })
    }

    @Test
    fun `a ride at the current version with points but no shape is still repaired`() = runTest {
        // The TASK-246 defect exactly: cloud download stamped the current metadata version while
        // leaving the polyline null, so a version gate alone could never see this row again.
        val dashboardDao = FakeDashboardDao(listOf(ride(1L, HOME_DASHBOARD_METADATA_VERSION)))
        val rideDao = FakeRideDao(mapOf(1L to points(1L, 120))).linkedTo(dashboardDao)
        val repository = HomeDashboardRepository(dashboardDao, rideDao, UnconfinedTestDispatcher())

        repository.reconcileLegacyMetadata()

        val repaired = rideDao.updated.getValue(1L)
        assertNotNull("a ride with 120 points must end up with a route shape", repaired.dashboardRoutePolyline)
        assertTrue(repaired.dashboardRoutePolyline!!.isNotEmpty())
    }

    @Test
    fun `a row claiming points it does not have leaves the candidate set instead of looping`() = runTest {
        // Termination guard. The polyline clause matches on `>= 2` precisely so that a row which
        // can never produce a polyline still stops matching: reconcile rewrites the count from the
        // points it actually read. Matching on `> 0` would spin here forever, and because the sweep
        // is a `while (true)` over pages, that would hang app startup rather than fail visibly.
        val dashboardDao = FakeDashboardDao(listOf(ride(1L, HOME_DASHBOARD_METADATA_VERSION, pointCount = 9)))
        val rideDao = FakeRideDao(mapOf(1L to points(1L, 1))).linkedTo(dashboardDao)
        val repository = HomeDashboardRepository(dashboardDao, rideDao, UnconfinedTestDispatcher())

        repository.reconcileLegacyMetadata()

        val settled = rideDao.updated.getValue(1L)
        assertNull("one point cannot make a polyline", settled.dashboardRoutePolyline)
        assertEquals("the count must be rewritten from the real points", 1, settled.dashboardPointCount)
        assertTrue("the sweep must stop paging", dashboardDao.candidatePages <= 3)
    }

    @Test
    fun `a ride with 50 identical points reconciles once and ends the sweep`() = runTest {
        // P0 from shvm's M12 (27 Dec 20:54): stationary ride has >= 2 points, consecutive-dup
        // collapse returns null polyline, so `dashboardRoutePolyline IS NULL AND count >= 2`
        // re-selected the exact same ride forever.
        val stationaryPoints = (0 until 50).map { index ->
            GPSPointEntity(
                id = index.toLong(), rideId = 7L,
                latitude = 12.9716, longitude = 77.5946,
                altitude = 900.0, accuracy = 5f, speed = 0f,
                timestamp = 1_000L + index * 1_000L, isPaused = false,
            )
        }
        val subject = ride(id = 7L, version = HOME_DASHBOARD_METADATA_VERSION, pointCount = 50).copy(
            postRideCalculation = PostRideCalculation(
                maxSpeed = 0f, distance = 0.0, avgSpeed = 0f, pauseDuration = 0L,
            ),
        )
        val dashboardDao = FakeDashboardDao(listOf(subject), maxPages = 10)
        val rideDao = FakeRideDao(mapOf(7L to stationaryPoints)).linkedTo(dashboardDao)
        val repository = HomeDashboardRepository(dashboardDao, rideDao, UnconfinedTestDispatcher(testScheduler))

        repository.reconcileLegacyMetadata()

        val settled = rideDao.updated.getValue(7L)
        assertEquals(HOME_DASHBOARD_METADATA_VERSION, settled.dashboardMetadataVersion)
        assertEquals(50, settled.dashboardPointCount)
        assertEquals(
            "stationary ride must record empty-string sentinel so it leaves IS NULL candidate set",
            NO_DRAWABLE_ROUTE_POLYLINE,
            settled.dashboardRoutePolyline,
        )
        assertTrue(
            "sweep must terminate in <= 2 pages, got ${dashboardDao.candidatePages}",
            dashboardDao.candidatePages <= 2,
        )
    }

    @Test
    fun `the sweep stops if a candidate row never leaves the query`() = runTest {
        val stuck = ride(id = 9L, version = HOME_DASHBOARD_METADATA_VERSION, pointCount = 10)
        val dashboardDao = FakeDashboardDao(listOf(stuck), maxPages = 10)
        // Deliberately unlinked: updateRide does not remove the row from FakeDashboardDao.
        val rideDao = FakeRideDao(mapOf(9L to points(9L, 10)))
        val repository = HomeDashboardRepository(dashboardDao, rideDao, UnconfinedTestDispatcher(testScheduler))

        repository.reconcileLegacyMetadata()

        assertEquals(
            "each stuck ride must be attempted at most once per sweep",
            1,
            rideDao.updateCalls,
        )
        assertTrue(
            "sweep must stop immediately when a page makes no progress, got ${dashboardDao.candidatePages}",
            dashboardDao.candidatePages <= 2,
        )
    }

    private class FakeDashboardDao(
        rides: List<RideEntity>,
        private val maxPages: Int = Int.MAX_VALUE,
    ) : HomeDashboardDao {
        private val pending = rides.associateBy { it.id }.toMutableMap()
        var candidatePages = 0

        override fun observeRides(): Flow<List<HomeDashboardRideProjection>> = flowOf(emptyList())
        override fun observeHasSampleRide(): Flow<Boolean> = flowOf(false)

        override suspend fun getBackfillCandidates(limit: Int): List<RideEntity> {
            candidatePages++
            if (candidatePages > maxPages) {
                throw AssertionError("infinite backfill loop detected after $maxPages pages")
            }
            // Mirrors the real query, TASK-246 clause included: a row is a candidate if it predates
            // the contract version *or* if it claims two or more points while holding no route
            // shape. A reconciled row must not reappear under either clause.
            return pending.values
                .filter {
                    it.dashboardMetadataVersion < HOME_DASHBOARD_METADATA_VERSION ||
                        (it.dashboardRoutePolyline == null && it.dashboardPointCount >= 2)
                }
                .sortedBy { it.startTime }
                .take(limit)
        }

        fun onUpdated(ride: RideEntity) { pending[ride.id] = ride }

        override suspend fun getRoutePointCount(rideId: Long): Int = 0
        override suspend fun getFirstRoutePoint(rideId: Long): HomeDashboardRoutePoint? = null
        override suspend fun getLastRoutePoint(rideId: Long): HomeDashboardRoutePoint? = null
        override suspend fun getRouteInteriorPoints(rideId: Long, stride: Int, limit: Int) =
            emptyList<HomeDashboardRoutePoint>()
    }

    private inner class FakeRideDao(
        private val pointsByRide: Map<Long, List<GPSPointEntity>>,
    ) : RideDao {
        /** TASK-275: unused here — neither the reconciler nor the processor imports. */
        override suspend fun countByContentHash(hash: String): Int = 0
        override suspend fun deletePointsAfterTimestamp(rideId: Long, afterTimestamp: Long): Int = 0

        val updated = linkedMapOf<Long, RideEntity>()
        var updateCalls = 0
        private var dashboardDao: FakeDashboardDao? = null

        /** Without this the reconciled row never leaves the candidate set and the sweep spins. */
        fun linkedTo(dao: FakeDashboardDao): FakeRideDao = apply { dashboardDao = dao }

        override suspend fun updateRide(ride: RideEntity): Int {
            updateCalls++
            updated[ride.id] = ride
            dashboardDao?.onUpdated(ride)
            return 1
        }
        override suspend fun getPointsForRideSync(rideId: Long): List<GPSPointEntity> =
            pointsByRide[rideId].orEmpty()

        override suspend fun insertRide(ride: RideEntity): Long = ride.id
        override suspend fun insertGPSPoint(point: GPSPointEntity): Long = point.id
        override suspend fun insertGPSPoints(points: List<GPSPointEntity>): List<Long> = points.map { it.id }
        override suspend fun getSampleRideId(): Long? = null
        override suspend fun getQaFixtureRideIds(): List<Long> = emptyList()
        override fun getAllRidesWithPoints(): Flow<List<RideWithPoints>> = flowOf(emptyList())
        override suspend fun getAllRidesWithPointsSync(): List<RideWithPoints> = emptyList()
        override fun getAllCompletedRidesWithPoints(): Flow<List<RideWithPoints>> = flowOf(emptyList())
        override fun getClassicRecapEligibleRows(): Flow<List<`in`.shvms.trackme.data.local.dao.ClassicRecapRideRow>> = flowOf(emptyList())
        override fun getAllCompletedRideSummaries(): Flow<List<HistoryRideSummary>> = flowOf(emptyList())
        override fun getGroupRideSummaries(): Flow<List<HistoryRideSummary>> = flowOf(emptyList())
        override suspend fun getUncompletedRides(): List<RideEntity> = emptyList()
        override suspend fun getRideWithPointsById(rideId: Long): RideWithPoints? = null
        override fun getRideFlow(rideId: Long): Flow<RideEntity?> = flowOf(null)
        override fun getPointsForRide(rideId: Long): Flow<List<GPSPointEntity>> = flowOf(emptyList())
        override suspend fun deleteRide(rideId: Long): Int = 1
        // §6.1.5 #23: these fakes have no sync concept, so nothing is ever waiting. Zero is
        // also the answer that keeps the sync-failure notice silent, which is right for a
        // test about something else entirely.
        override suspend fun countUnsyncedRides(): Int = 0
        override suspend fun getUnsyncedEligibleRideIds(): List<Long> = emptyList()
        override suspend fun hasCloudRide(documentId: String): Boolean = false
        override suspend fun getKnownFirestoreIds(): List<String> = emptyList()
        override suspend fun recentHistorySamples(limit: Int): List<`in`.shvms.trackme.data.local.dao.RideHistoryRow> = emptyList()
        override suspend fun deletePointsForRide(rideId: Long): Int = 1
        override suspend fun setPendingDelete(rideId: Long, pending: Boolean): Int = 1
        override suspend fun setEarnedReveal(rideId: Long, kind: String, previousBest: Double?, milestoneCount: Int?): Int = 1
        override suspend fun getRunsAndWalks(): List<RideEntity> = emptyList()
        override suspend fun getEffortPoints(rideId: Long): List<`in`.shvms.trackme.data.local.dao.EffortPointRow> = emptyList()
        override suspend fun setEarnedAchievements(rideId: Long, json: String?): Int = 0
        override suspend fun setPlaceLabels(rideId: Long, start: String?, end: String?): Int = 1
        override suspend fun getPendingDeleteRides(): List<RideEntity> = emptyList()
        override suspend fun deleteSyncedPoints(): Int = 0
        override suspend fun deleteSyncedRides(): Int = 0
        override suspend fun markAllAsUnsynced(): Int = 0
        override suspend fun deleteAllPoints(): Int = 0
        override suspend fun deleteAllRides(): Int = 0
        override suspend fun hasCompletedRealRide(): Boolean = false
    }
}
