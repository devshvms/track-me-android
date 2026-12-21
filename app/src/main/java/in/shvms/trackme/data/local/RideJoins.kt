package `in`.shvms.trackme.data.local

import androidx.room.withTransaction
import `in`.shvms.trackme.data.local.dao.HistoryRideSummary
import `in`.shvms.trackme.data.local.entity.*
import `in`.shvms.trackme.data.remote.FeatureFlag
import `in`.shvms.trackme.data.remote.FeatureFlagsManager
import `in`.shvms.trackme.domain.processor.RideGaps
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Source keys match the document ID used by the ride uploader, including before first sync. */
internal val RideEntity.sourceKey get() = firestoreId ?: id.toString()
internal val RideEntity.metres get() = postRideCalculation?.distance ?: 0.0

internal data class JoinPlan(val legs: List<RideWithPoints>) {
    val gaps = legs.zipWithNext { a, b -> b.ride.startTime - checkNotNull(a.ride.endTime) }
    val distance = legs.sumOf { it.ride.metres }
    val credit = legs.filter { RideSource.earnsProgress(it.ride.source) && it.ride.qualifiesForStats }
    val creditedDistance = credit.sumOf { it.ride.metres }

    // A negative navigation ID cannot be mistaken for an editable Room source row.
    fun project(): RideWithPoints {
        val first = legs.first().ride
        val end = checkNotNull(legs.last().ride.endTime)
        val moving = legs.sumOf { it.ride.dashboardActiveDurationMillis }
        val stats = PostRideCalculation(
            maxSpeed = legs.maxOf { it.ride.postRideCalculation?.maxSpeed ?: 0f },
            distance = distance,
            avgSpeed = if (moving > 0) (distance * 1000 / moving).toFloat() else 0f,
            pauseDuration = (end - first.startTime - moving).coerceAtLeast(0),
            elevationGainMeters = legs.mapNotNull { it.ride.postRideCalculation?.elevationGainMeters }
                .takeIf { it.size == legs.size }?.sum()
        )
        val projected = RideEntity(
            id = -first.id, startTime = first.startTime, endTime = end, startZoneId = first.startZoneId,
            persona = first.persona, title = first.title, postRideCalculation = stats,
            dashboardActiveDurationMillis = moving, dashboardMetadataVersion = first.dashboardMetadataVersion,
            dashboardPointCount = legs.sumOf { it.points.size },
            qualifiesForStats = legs.all { it.ride.qualifiesForStats },
            source = if (credit.size == legs.size) RideSource.RECORDED else RideSource.IMPORTED,
        )
        var offset = 0.0
        val points = buildList {
            legs.forEachIndexed { index, leg ->
                leg.points.forEachIndexed { i, p ->
                    val seam = index < legs.lastIndex && i == leg.points.lastIndex
                    add(p.copy(
                        cumulativeDistanceMeters = p.cumulativeDistanceMeters?.plus(offset),
                        pauseOrigin = if (seam) PauseOrigin.MANUAL else p.pauseOrigin,
                        isPaused = seam || p.isPaused,
                    ))
                }
                offset += leg.ride.metres
            }
        }
        return RideWithPoints(projected, points)
    }
}

internal fun joinPlan(rides: List<RideWithPoints>): JoinPlan? {
    if (rides.size < 2 || rides.distinctBy { it.ride.sourceKey }.size != rides.size) return null
    val sorted = rides.sortedBy { it.ride.startTime }.map { leg ->
        val ride = leg.ride
        if (ride.pendingDelete || ride.isSample || ride.endTime == null || ride.endTime <= ride.startTime ||
            ride.persona != rides.first().ride.persona || leg.points.isEmpty()) return null
        leg.copy(points = leg.points.sortedBy { it.timestamp })
    }
    for ((a, b) in sorted.zipWithNext()) {
        val gap = b.ride.startTime - checkNotNull(a.ride.endTime)
        val tail = a.points.last()
        val head = b.points.first()
        if (gap !in 0L..3_600_000L || tail.timestamp >= head.timestamp) return null
        if (listOf(tail, head).any { it.latitude !in -90.0..90.0 || it.longitude !in -180.0..180.0 }) return null
        if (RideGaps.haversineMetres(tail, head) > 100.0) return null
    }
    return JoinPlan(sorted)
}

data class Membership(val groupId: String, val localId: Long?, val legOrder: Int, val synced: Boolean)

internal fun List<Membership>.validGroups(): Map<String, List<Long>> =
    groupBy { it.groupId }.mapNotNull { (key, rows) ->
        val ids = rows.sortedBy { it.legOrder }.mapNotNull { it.localId }
        if (ids.size >= 2 && ids.size == rows.size && ids.distinct().size == ids.size) key to ids else null
    }.toMap()

internal fun AppDatabase.joinMembership(flags: FeatureFlagsManager): Flow<List<Membership>> =
    combine(rideGroupDao().observeMembership(), flags.flags) { rows, values ->
        if (values[FeatureFlag.RX_JOIN_RIDES] == true) rows else emptyList()
    }.distinctUntilChanged()

internal fun projectHistory(rows: List<HistoryRideSummary>, groups: Map<String, List<Long>>): List<HistoryRideSummary> {
    if (groups.isEmpty()) return rows
    val index = rows.associateBy { it.id }
    val hidden = mutableSetOf<Long>()
    val joined = groups.values.mapNotNull { ids ->
        val legs = ids.mapNotNull(index::get)
        if (legs.size != ids.size || legs.any { it.pendingDelete }) return@mapNotNull null
        hidden += ids
        val moving = legs.sumOf { it.dashboardActiveDurationMillis }
        val distance = legs.sumOf { it.distance ?: 0.0 }
        legs.first().copy(
            id = -ids.first(), endTime = legs.last().endTime, distance = distance,
            avgSpeed = if (moving > 0) (distance * 1000 / moving).toFloat() else null,
            dashboardActiveDurationMillis = moving, dashboardRoutePolyline = null,
            dashboardPointCount = legs.sumOf { it.dashboardPointCount },
            isSynced = legs.all { it.isSynced }, firestoreId = null,
            isBroadcasted = legs.any { it.isBroadcasted }, liveShareMode = null,
            wasGroupRide = false, groupRiderCount = null,
        )
    }
    return (rows.filterNot { it.id in hidden } + joined).sortedByDescending { it.startTime }
}

internal suspend fun AppDatabase.planForIds(ids: Collection<Long>): JoinPlan? =
    joinPlan(ids.map { rideDao().getRideWithPointsById(it) ?: return null })

internal suspend fun AppDatabase.createJoin(ids: Set<Long>, flags: FeatureFlagsManager): Boolean = withTransaction {
    val dao = rideGroupDao()
    val plan = planForIds(ids) ?: return@withTransaction false
    if (!flags.isEnabled(FeatureFlag.RX_JOIN_RIDES)) return@withTransaction false
    val rows = dao.membership()
    if (rows.validGroups().values.any { it.any(ids::contains) }) return@withTransaction false
    val now = System.currentTimeMillis()
    rows.filter { it.localId in ids }.map { it.groupId }.distinct().forEach { dao.deactivateGroup(it, now) }
    val id = UUID.randomUUID().toString()
    dao.upsertGroup(RideGroupEntity(id, persona = plan.legs.first().ride.persona,
        createdAtMillis = now, updatedAtMillis = now, seamsJson = plan.gaps.joinToString(",", "[", "]")))
    dao.insertLegs(plan.legs.mapIndexed { index, leg ->
        RideGroupLegEntity(groupId = id, sourceRideId = leg.ride.sourceKey, legOrder = index)
    })
    true
}

internal suspend fun AppDatabase.joinDetail(id: Long): RideWithPoints? {
    val ids = rideGroupDao().membership().validGroups().values.firstOrNull { it.first() == -id }
        ?: return null
    return planForIds(ids)?.project()
}

/** Two projections over the same source rows. Only the progress projection excludes imports. */
internal fun projectDashboard(
    rows: List<`in`.shvms.trackme.data.local.dao.HomeDashboardRideProjection>,
    groups: Map<String, List<Long>>,
    progress: Boolean,
): List<`in`.shvms.trackme.data.local.dao.HomeDashboardRideProjection> {
    if (groups.isEmpty()) return rows
    val index = rows.associateBy { it.localId }
    val hidden = groups.values.flatten().toSet()
    val joined = groups.values.mapNotNull { ids ->
        val legs = ids.mapNotNull(index::get).filter { !progress || RideSource.earnsProgress(it.sourceRaw) }
        val first = legs.firstOrNull() ?: return@mapNotNull null
        val moving = legs.sumOf { it.activeDurationMillis }
        val distance = legs.sumOf { it.distanceMeters }
        first.copy(
            localId = -ids.first(), activeDurationMillis = moving, distanceMeters = distance,
            avgSpeedMps = if (moving > 0) distance * 1000 / moving else 0.0,
            hasRoute = false,
        )
    }
    return rows.filterNot { it.localId in hidden } + joined
}
