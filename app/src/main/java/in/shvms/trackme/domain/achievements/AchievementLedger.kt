package `in`.shvms.trackme.domain.achievements

import `in`.shvms.trackme.domain.model.RidePersona

/** The activity that holds a record, or that first completed a distance. */
data class AchievementHolder(
    val type: AchievementType,
    val persona: RidePersona,
    val rideKey: String,
    val value: Double,
    val achievedAtEpochMillis: Long,
)

data class AchievementBook(
    /** Only rides that earned something, each in presentation order. */
    val earnedByRide: Map<String, List<EarnedAchievement>>,
    /** For My Progress. Includes a baseline nobody has beaten yet, which earns no award. */
    val currentHolders: List<AchievementHolder>,
    /** The types this book speaks for. It says nothing about any other. */
    val evaluated: Set<AchievementType>,
) {
    /** What to store for [rideKey], given what its row holds now. Null when there is nothing to store. */
    fun storedJson(rideKey: String, existingJson: String?): String? =
        AchievementCodec.encode(earnedByRide[rideKey].orEmpty(), evaluated, existingJson)
}

/**
 * TASK-422: replays a rider's Run and Walk history in order and works out what each activity earned.
 *
 * Recomputing from the whole history, rather than comparing against a running best, is what makes
 * trim, delete, restore and undo correct: the answer always matches the rides that exist. It also
 * means **[derive] must be given the complete history**. Called part-way through a restore it would
 * hand out records to whichever rides had arrived.
 *
 * Run and Walk never compete with each other. The first activity with a usable figure sets the
 * baseline and earns no record, because it beat nothing.
 */
object AchievementLedger {

    /** [fastestSplits] is `rx_fastest_splits`. Off, fastest efforts are neither earned nor rewritten. */
    fun derive(rides: List<AchievementRide>, fastestSplits: Boolean): AchievementBook {
        val evaluated = AchievementType.evaluated(fastestSplits)
        val holders = LinkedHashMap<Pair<RidePersona, AchievementType>, AchievementHolder>()
        val earned = LinkedHashMap<String, List<EarnedAchievement>>()

        rides.filter { it.isEligible }
            .distinctBy { it.rideKey }
            .sortedWith(compareBy({ it.startedAtEpochMillis }, { it.rideKey }))
            .forEach { ride ->
                val awards = evaluated.mapNotNull { type -> fold(ride, type, holders) }
                if (awards.isNotEmpty()) earned[ride.rideKey] = awards
            }

        return AchievementBook(
            earnedByRide = earned.mapValues { (rideKey, awards) ->
                awards.map { award ->
                    val holder = holders.getValue(award.persona to award.type)
                    award.copy(isCurrentRecord = award.type.isRecord && holder.rideKey == rideKey)
                }
            },
            currentHolders = holders.values.sortedWith(compareBy({ it.persona }, { it.type })),
            evaluated = evaluated,
        )
    }

    private fun fold(
        ride: AchievementRide,
        type: AchievementType,
        holders: MutableMap<Pair<RidePersona, AchievementType>, AchievementHolder>,
    ): EarnedAchievement? {
        val figure = ride.figureFor(type) ?: return null
        val key = ride.persona to type
        val holder = holders[key]
        if (holder != null && !(type.isRecord && type.beats(figure, holder.value))) return null

        holders[key] = AchievementHolder(type, ride.persona, ride.rideKey, figure, ride.startedAtEpochMillis)
        if (holder == null && type.isRecord) return null
        return EarnedAchievement(type, ride.persona, figure, holder?.value, ride.startedAtEpochMillis)
    }
}
