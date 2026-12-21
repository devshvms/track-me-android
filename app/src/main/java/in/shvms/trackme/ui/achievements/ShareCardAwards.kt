package `in`.shvms.trackme.ui.achievements

import `in`.shvms.trackme.domain.achievements.EarnedAchievement
import `in`.shvms.trackme.domain.export.card.ShareCardBadge
import `in`.shvms.trackme.ui.localization.AppStrings
import java.util.Locale

/**
 * TASK-422: the awards a share card may carry, for `ShareCardFacts.badges`. Pass [earnedAwardsFor]'s
 * result: only claims the ride still supports, lead first, so the card's default is the award Ride
 * Details leads with (SCOPE_1.9.6 §4).
 *
 * The same name, value and unit as Ride Details and My Progress (RIDE_EXPERIENCE_BRIEF §4). A record
 * names its figure and what it beat; a first 5 km or 10 km is its name, since the card shows the
 * distance. [ShareCardBadge.key] is the award's wire name, which `achievement_added_to_card` reports.
 */
internal fun shareCardBadges(
    awards: List<EarnedAchievement>,
    strings: AppStrings,
    imperial: Boolean,
    locale: Locale,
): List<ShareCardBadge> = awards.map { award ->
    val name = strings.achievementName(award.type)
    ShareCardBadge(
        key = award.type.wireName,
        headline = if (award.type.isRecord) "$name · ${awardFigure(award.type, award.value, imperial, locale)}" else name,
        subline = award.previousBest?.let {
            strings.awardPreviousBest.format(locale, awardFigure(award.type, it, imperial, locale))
        },
    )
}
