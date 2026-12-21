package `in`.shvms.trackme.data.local

import `in`.shvms.trackme.data.local.dao.EffortPointRow
import `in`.shvms.trackme.data.local.dao.RideDao
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.domain.achievements.AchievementRecorder
import `in`.shvms.trackme.domain.achievements.AchievementRide
import `in`.shvms.trackme.domain.achievements.EffortSample
import `in`.shvms.trackme.domain.achievements.RunWalkRecords
import `in`.shvms.trackme.domain.achievements.AwardShelf
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.history.displayActiveDurationMillis

/** TASK-422: the ride table as [AchievementRecorder] reads and writes it. */
internal class RoomAchievementStore(private val rideDao: RideDao) : AchievementRecorder.Store {

    override suspend fun runsAndWalks(): List<AchievementRecorder.StoredRide> =
        rideDao.getRunsAndWalks().filter(::isFinishedRide).map { ride ->
            AchievementRecorder.StoredRide(ride.id, achievementFacts(ride), ride.earnedAchievementsJson)
        }

    override suspend fun effortSamples(rideId: Long): List<EffortSample> =
        rideDao.getEffortPoints(rideId).map(::effortSample)

    override suspend fun saveEarned(rideId: Long, json: String?) {
        rideDao.setEarnedAchievements(rideId, json)
    }
}

/**
 * The stored facts the ledger compares. The same figures The Award re-checks: the post-processed
 * distance and the reconciled moving time, so a claim never rests on a figure the ride no longer
 * shows.
 */
internal fun achievementFacts(ride: RideEntity) = AchievementRide(
    rideKey = ride.id.toString(),
    startedAtEpochMillis = ride.startTime,
    persona = runCatching { RidePersona.valueOf(ride.persona) }.getOrDefault(RidePersona.AUTO),
    source = ride.source,
    distanceMeters = ride.postRideCalculation?.distance ?: 0.0,
    movingMillis = displayActiveDurationMillis(ride),
    qualifiesForStats = ride.qualifiesForStats,
    isSample = ride.isSample,
    pendingDelete = ride.pendingDelete,
)

/**
 * TASK-422 Slice 2b: only finished activities are replayed. A recompute can run while a ride is
 * still recording (a cloud download landing mid-ride), and a ride in progress has partial figures,
 * so it must neither earn nor take a record until it is saved.
 */
internal fun isFinishedRide(ride: RideEntity): Boolean = (ride.endTime ?: 0L) > 0L

/** Any pause marker ends a timed stretch: time across it was not observed. */
internal fun effortSample(row: EffortPointRow) = EffortSample(
    timestampMillis = row.timestamp,
    cumulativeDistanceMeters = row.cumulativeDistanceMeters,
    isPauseBoundary = row.isPaused || row.pauseOrigin != null,
)

/** The same sample from a loaded point, for screens that already hold the ride's points. */
internal fun effortSample(point: GPSPointEntity) = EffortSample(
    timestampMillis = point.timestamp,
    cumulativeDistanceMeters = point.cumulativeDistanceMeters,
    isPauseBoundary = point.isPaused || point.pauseOrigin != null,
)

/**
 * TASK-422: My Progress → Run / Walk from the stored rides. Points are read only for rides that hold
 * a fastest award, and only while `rx_fastest_splits` is on. Call off the main thread.
 */
internal suspend fun RideDao.runWalkRecords(achievements: Boolean, fastestSplits: Boolean): List<RunWalkRecords.Section> {
    if (!achievements) return emptyList()
    val rides = getRunsAndWalks().filter { it.earnedAchievementsJson != null }.map { ride ->
        val timing = fastestSplits && AwardShelf.needsTiming(ride.earnedAchievementsJson)
        val samples = if (timing) getEffortPoints(ride.id).map { effortSample(it) } else emptyList()
        RunWalkRecords.Ride(ride.id, AwardShelf.timed(achievementFacts(ride), samples, timing), ride.earnedAchievementsJson)
    }
    return RunWalkRecords.sections(rides, achievements, fastestSplits)
}
