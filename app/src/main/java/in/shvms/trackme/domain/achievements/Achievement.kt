package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.data.local.entity.RideSource
import `in`.shvms.trackme.domain.model.RidePersona

/**
 * TASK-422: what a single Run or Walk can earn.
 *
 * [wireName] is the persisted value, the `achievement_earned {type}` telemetry value and iOS's value,
 * so it must never be renamed. Declaration order is presentation order: the first one an activity
 * earned leads its panel and is the default for its share card. The order is Product's decision
 * (SCOPE_1.9.6 §4): first 10 km, first 5 km, fastest 5 km, fastest 1 km, longest distance, longest
 * moving time.
 *
 * These are deliberately not `RevealKind` values. `revealMilestoneCount` means total ride count, and
 * a 5 km milestone stored there would be read by shipped clients as "your 5th ride".
 */
enum class AchievementType(val wireName: String) {
    FIRST_10K("first_10k"),
    FIRST_5K("first_5k"),
    FASTEST_5K("fastest_5k"),
    FASTEST_1K("fastest_1k"),
    LONGEST_DISTANCE("longest_distance"),
    LONGEST_MOVING_TIME("longest_moving_time");

    /** A record can be beaten later; a first 5 km or 10 km cannot. */
    val isRecord: Boolean get() = this != FIRST_5K && this != FIRST_10K

    private val isFastestEffort: Boolean get() = this == FASTEST_5K || this == FASTEST_1K

    companion object {
        /**
         * The types that may be earned, rewritten and shown while `rx_fastest_splits` is in this
         * position. A type left out was **not looked at**, which is not the same as not earned: its
         * stored awards stay exactly as they are until the switch is on again.
         */
        fun evaluated(fastestSplits: Boolean): Set<AchievementType> =
            entries.filterTo(LinkedHashSet()) { fastestSplits || !it.isFastestEffort }

        fun fromWireName(value: String?): AchievementType? = entries.firstOrNull { it.wireName == value }
    }
}

/**
 * The stored facts of one activity. Distances are final, unrounded metres: a ride shown as "5.0 km"
 * that measured 4,996 m has not reached 5 km.
 *
 * The caller supplies joined activities as their original legs, so nothing is counted twice. It may
 * skip timing the fastest efforts while `rx_fastest_splits` is off; they are ignored then.
 */
data class AchievementRide(
    /** Unique among the rides passed together. Only decides order when two rides start together. */
    val rideKey: String,
    val startedAtEpochMillis: Long,
    val persona: RidePersona,
    val source: String,
    val distanceMeters: Double,
    val movingMillis: Long?,
    val qualifiesForStats: Boolean = true,
    val isSample: Boolean = false,
    val pendingDelete: Boolean = false,
    val fastest1kMillis: Long? = null,
    val fastest5kMillis: Long? = null,
) {
    val isEligible: Boolean
        get() = (persona == RidePersona.RUN || persona == RidePersona.WALK) &&
            RideSource.earnsProgress(source) && qualifiesForStats && !isSample && !pendingDelete

    /** The figure [type] compares: metres or milliseconds. Null when the ride has no usable one. */
    internal fun figureFor(type: AchievementType): Double? = when (type) {
        AchievementType.FIRST_5K -> distanceMeters.takeIf { it >= 5_000.0 }
        AchievementType.FIRST_10K -> distanceMeters.takeIf { it >= 10_000.0 }
        AchievementType.LONGEST_DISTANCE -> distanceMeters
        AchievementType.LONGEST_MOVING_TIME -> movingMillis?.toDouble()
        AchievementType.FASTEST_1K -> fastest1kMillis?.toDouble()
        AchievementType.FASTEST_5K -> fastest5kMillis?.toDouble()
    }?.takeIf { it.isFinite() && it > 0.0 }
}

/** One outcome with the evidence for it, as it stood when the activity earned it. */
data class EarnedAchievement(
    val type: AchievementType,
    val persona: RidePersona,
    /** Metres for distance types, milliseconds for time types. */
    val value: Double,
    /** The record this beat, in the same unit. Null for a first 5 km or 10 km. */
    val previousBest: Double?,
    val earnedAtEpochMillis: Long,
    /** Whether it still stands. Recomputed; always false for a first 5 km or 10 km. */
    val isCurrentRecord: Boolean = false,
) {
    /**
     * Whether the ride **as stored now** still supports this claim. A trim can shorten a ride after
     * the award was saved, and no surface may show a claim the ride no longer backs. This is the
     * same discipline `AwardEligibility` applies to the legacy reveal.
     */
    fun holdsFor(ride: AchievementRide): Boolean {
        if (!ride.isEligible || ride.persona != persona) return false
        val figure = ride.figureFor(type) ?: return false
        if (!type.isRecord) return true
        return previousBest != null && type.beats(figure, previousBest)
    }
}

/** Strict, so a tie leaves the record with whoever set it first. */
internal fun AchievementType.beats(candidate: Double, record: Double): Boolean = when (this) {
    AchievementType.FASTEST_1K, AchievementType.FASTEST_5K -> candidate < record
    else -> candidate > record
}
