package `in`.shvms.trackme.data.local

import `in`.shvms.trackme.data.local.dao.HomeDashboardRoutePoint
import `in`.shvms.trackme.data.local.dao.HomeDashboardDao
import `in`.shvms.trackme.data.local.dao.RideDao
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.domain.home.HomeDashboardSelector
import `in`.shvms.trackme.domain.home.HomeDashboardSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import `in`.shvms.trackme.domain.processor.RideGaps
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.`import`.RideContentHash

class HomeDashboardRepository(
    private val dashboardDao: HomeDashboardDao,
    private val rideDao: RideDao,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val zoneId: () -> ZoneId = ZoneId::systemDefault,
    private val preferencesManager: AppPreferencesManager? = null,
    private val membership: Flow<List<Membership>> = MutableStateFlow(emptyList()),
) {
    private val _isReconciling = MutableStateFlow(true)
    val isReconciling: StateFlow<Boolean> = _isReconciling.asStateFlow()

    private val clock = flow {
        while (currentCoroutineContext().isActive) {
            emit(nowMillis())
            delay(60_000L)
        }
    }

    val summary: Flow<HomeDashboardSummary> = combine(
        dashboardDao.observeRides(),
        dashboardDao.observeHasSampleRide(),
        clock,
        preferencesManager?.cloudLifetimeTotals ?: MutableStateFlow(CloudLifetimeTotals()),
        membership,
    ) { rides, hasSample, now, cloudTotals, members ->
        val groups = members.validGroups()
        val synced = members.filter { it.synced }.map { it.localId }.toSet()
        val duplicates = groups.values.sumOf { ids -> (ids.count { it in synced } - 1).coerceAtLeast(0) }
        // The selector stays pure over qualifying rides; the sample fact is attached afterwards so
        // no aggregate can ever be computed from it. TASK-225.
        HomeDashboardSelector.select(
            rides = projectDashboard(rides, groups, progress = false),
            progressRides = if (groups.isEmpty()) null else projectDashboard(rides, groups, progress = true),
            nowEpochMillis = now,
            zoneId = zoneId(),
            cloudLifetimeDurationMillis = cloudTotals.activeDurationMillis,
            cloudLifetimeDistanceMeters = cloudTotals.distanceMeters,
            cloudLifetimeActivityCount = (cloudTotals.ridesCount - duplicates).coerceAtLeast(0),
        ).copy(hasSampleRide = hasSample)
    }

    /**
     * Upgrade reconciliation is intentionally paged. Every pre-dashboard row must read its points:
     * no shipped row ever persisted active duration, even when its other aggregates exist. A
     * corrupt/empty legacy row is versioned as non-qualifying rather than guessing wall duration.
     */
    suspend fun reconcileLegacyMetadata(pageSize: Int = 25) {
        try {
            withContext(ioDispatcher) {
                require(pageSize in 1..100)
                val attemptedIds = HashSet<Long>()
                while (true) {
                    val page = dashboardDao.getBackfillCandidates(pageSize)
                    val next = page.filter { attemptedIds.add(it.id) }
                    if (next.isEmpty()) break
                    next.forEach { ride -> reconcile(ride) }
                }
            }
        } finally {
            _isReconciling.value = false
        }
    }

    suspend fun routePreview(localId: Long, limit: Int = 256): List<HomeDashboardRoutePoint> =
        withContext(ioDispatcher) {
            require(limit >= 2)
            val count = dashboardDao.getRoutePointCount(localId)
            val interiorLimit = (limit - 2).coerceAtLeast(1)
            val stride = kotlin.math.ceil((count - 2).coerceAtLeast(0) / interiorLimit.toDouble())
                .toInt()
                .coerceAtLeast(1)
            val first = dashboardDao.getFirstRoutePoint(localId)
            val last = dashboardDao.getLastRoutePoint(localId)
            if (first == null) return@withContext emptyList()
            if (last == null || last == first) return@withContext listOf(first)
            buildList {
                add(first)
                addAll(dashboardDao.getRouteInteriorPoints(localId, stride, interiorLimit))
                add(last)
            }.let { downsampleRoute(it, limit) }
        }

    private suspend fun reconcile(ride: RideEntity) {
        val existing = ride.postRideCalculation
        val points = rideDao.getPointsForRideSync(ride.id)
        // TASK-231: rebuilt here alongside the aggregates, from the points this sweep already read.
        // If >= 2 points cannot form a drawable route (e.g. all at one spot), persist the empty
        // sentinel instead of null so the `dashboardRoutePolyline IS NULL` clause stops picking it.
        val routePolyline = dashboardRoutePolylineFromPoints(points)
            ?: if (points.size >= 2) NO_DRAWABLE_ROUTE_POLYLINE else null
        val activeDuration = dashboardActiveDurationFromPoints(points)
        if (activeDuration == null) {
            rideDao.updateRide(withUnavailableDashboardMetadata(ride, points.size, routePolyline))
            return
        }
        val rebuilt = (existing ?: calculationFrom(points, activeDuration, ridePersonaOf(ride)))?.copy(
            rawPointCount = points.size,
            // TASK-239: recompute ascent only where the stored value is absent or the zero the
            // broken sample-to-sample noise floor produced for every real ride. A real number is
            // never overwritten -- SS5.2 says no platform recomputes elevation for a ride it did
            // not record, and a synced ride arrives with the recording device's figure.
            //
            // SS5.2 deferred any elevation backfill because it would mean a second full-table pass
            // over gps_points. It is not a second pass: TASK-231's metadata bump already sweeps
            // every ride and this reconcile already holds the points in hand, so the recomputation
            // is free. That is the only reason it is here rather than deferred with the rest.
            elevationGainMeters = existing?.elevationGainMeters?.takeIf { it > 0.0 }
                ?: `in`.shvms.trackme.domain.processor.calculateElevationGainMeters(points),
        )
        if (rebuilt == null) {
            rideDao.updateRide(withUnavailableDashboardMetadata(ride, points.size, routePolyline))
            return
        }
        rideDao.updateRide(
            withDashboardMetadata(
                ride.copy(postRideCalculation = rebuilt),
                activeDuration,
                points.size,
                routePolyline,
                RideContentHash.of(points),
            )
        )
    }

    /** A ride's persona, defaulting to the most permissive gap ceiling when unparseable. */
    private fun ridePersonaOf(ride: RideEntity): RidePersona =
        runCatching { RidePersona.valueOf(ride.persona) }.getOrDefault(RidePersona.AUTO)

    private fun calculationFrom(
        points: List<GPSPointEntity>,
        activeDurationMillis: Long,
        persona: RidePersona,
    ): PostRideCalculation? {
        if (points.size < 2) return null
        var distance = 0.0
        var maxSpeed = points.first().speed
        for (index in 1 until points.size) {
            val previous = points[index - 1]
            val current = points[index]
            maxSpeed = maxOf(maxSpeed, current.speed)
            // TASK-257: the manual pause now writes a flagged point (see TrackingService), so this
            // existing check catches it exactly, with no new rule. The GPS-loss policy is left as it
            // was -- see the note in FirestoreSyncManager about the two paths disagreeing.
            if (!previous.isPaused && !current.isPaused) {
                distance += haversineMeters(previous, current)
            }
        }
        val totalMillis = (points.last().timestamp - points.first().timestamp).coerceAtLeast(0L)
        return PostRideCalculation(
            maxSpeed = maxSpeed,
            distance = distance,
            avgSpeed = if (activeDurationMillis > 0) {
                (distance / (activeDurationMillis / 1_000.0)).toFloat()
            } else 0f,
            pauseDuration = (totalMillis - activeDurationMillis).coerceAtLeast(0L),
            rawPointCount = points.size,
            elevationGainMeters = `in`.shvms.trackme.domain.processor.calculateElevationGainMeters(points),
        )
    }

    private fun haversineMeters(a: GPSPointEntity, b: GPSPointEntity): Double {
        val earthRadius = 6_371_000.0
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * earthRadius * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    companion object {
        internal fun downsampleRoute(
            points: List<HomeDashboardRoutePoint>,
            limit: Int,
        ): List<HomeDashboardRoutePoint> {
            if (points.size <= limit) return points
            val interiorSlots = limit - 2
            val lastIndex = points.lastIndex
            return buildList(limit) {
                add(points.first())
                for (slot in 1..interiorSlots) {
                    val index = ((slot.toLong() * lastIndex) / (limit - 1)).toInt()
                    add(points[index])
                }
                add(points.last())
            }
        }
    }
}
