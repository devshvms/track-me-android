package `in`.shvms.trackme.ui.achievements

import `in`.shvms.trackme.domain.achievements.AchievementType
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings

/** TASK-422: an award's name, as Ride Details, My Progress and the share card show it. */
fun AppStrings.achievementName(type: AchievementType): String = when (type) {
    AchievementType.FIRST_10K -> achievementFirst10k
    AchievementType.FIRST_5K -> achievementFirst5k
    AchievementType.FASTEST_5K -> achievementFastest5k
    AchievementType.FASTEST_1K -> achievementFastest1k
    AchievementType.LONGEST_DISTANCE -> achievementLongestDistance
    AchievementType.LONGEST_MOVING_TIME -> achievementLongestMovingTime
}

/** The Ride Details heading. Null for a persona that earns no awards. */
fun AppStrings.earnedOnThisActivity(persona: RidePersona): String? = when (persona) {
    RidePersona.RUN -> achievementEarnedOnRun
    RidePersona.WALK -> achievementEarnedOnWalk
    else -> null
}
