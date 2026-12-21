package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.domain.model.RidePersona

/**
 * TASK-422: My Progress → Run / Walk. Every award each persona holds, with the activity that earned
 * it. A personal best stays listed on the day it was earned after it is beaten; the current record is
 * labelled by [EarnedAchievement.isCurrentRecord].
 */
object RunWalkRecords {

    data class Entry(val rideId: Long, val award: EarnedAchievement)

    data class Section(val persona: RidePersona, val entries: List<Entry>)

    /** One stored Run or Walk, with its fastest efforts timed if it holds a fastest award. */
    data class Ride(val rideId: Long, val facts: AchievementRide, val earnedJson: String?)

    /**
     * Run, then Walk; a persona with nothing is left out. Within one, types in presentation order;
     * within a type, the current record first, then the newest. Only claims the ride as stored now
     * still supports, through the same [AwardShelf] Ride Details uses, so the two never disagree.
     */
    fun sections(rides: List<Ride>, achievements: Boolean, fastestSplits: Boolean): List<Section> {
        if (!achievements) return emptyList()
        val entries = rides.flatMap { ride ->
            AwardShelf.shown(ride.earnedJson, ride.facts, achievements, fastestSplits).map { Entry(ride.rideId, it) }
        }
        val order = compareBy<Entry> { it.award.type.ordinal }
            .thenByDescending { it.award.isCurrentRecord }
            .thenByDescending { it.award.earnedAtEpochMillis }
        return listOf(RidePersona.RUN, RidePersona.WALK).mapNotNull { persona ->
            entries.filter { it.award.persona == persona }
                .sortedWith(order)
                .takeIf { it.isNotEmpty() }
                ?.let { Section(persona, it) }
        }
    }
}
