package `in`.shvms.trackme.domain.achievements

/**
 * TASK-422: the awards one activity shows, on Ride Details and as its share-card badges.
 *
 * Only claims the ride **as stored now** still supports, so a trim that took a run under 5 km also
 * takes its "first 5 km" away. Only types whose switch is on: with `rx_achievements` off nothing
 * shows, and with `rx_fastest_splits` off the fastest efforts are hidden but stay stored. In
 * presentation order, so the first is the lead on Ride Details and the card's default.
 *
 * [EarnedAchievement.isCurrentRecord] tells "earned on this date" apart from "still the record".
 */
object AwardShelf {

    fun shown(
        earnedJson: String?,
        ride: AchievementRide,
        achievements: Boolean,
        fastestSplits: Boolean,
    ): List<EarnedAchievement> {
        if (!achievements) return emptyList()
        val visible = AchievementType.evaluated(fastestSplits)
        return AchievementCodec.decode(earnedJson)
            .filter { it.type in visible && it.holdsFor(ride) }
            .sortedBy { it.type.ordinal }
    }

    /** Whether [earnedJson] holds a fastest effort, which needs the ride's points to be re-checked. */
    fun needsTiming(earnedJson: String?): Boolean = AchievementCodec.decode(earnedJson)
        .any { it.type == AchievementType.FASTEST_1K || it.type == AchievementType.FASTEST_5K }

    /**
     * [ride] with its fastest efforts timed from [samples], which a fastest claim needs before
     * [EarnedAchievement.holdsFor] can re-check it. Untouched while `rx_fastest_splits` is off.
     */
    fun timed(ride: AchievementRide, samples: List<EffortSample>, fastestSplits: Boolean): AchievementRide =
        if (!fastestSplits) {
            ride
        } else {
            ride.copy(
                fastest1kMillis = FastestEffort.fastestMillis(samples, 1_000.0, ride.persona),
                fastest5kMillis = FastestEffort.fastestMillis(samples, 5_000.0, ride.persona),
            )
        }
}
