package `in`.shvms.trackme.ui.achievements

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.local.achievementFacts
import `in`.shvms.trackme.data.local.effortSample
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.achievements.AchievementType
import `in`.shvms.trackme.domain.achievements.AwardShelf
import `in`.shvms.trackme.domain.achievements.EarnedAchievement
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * TASK-422: the awards this ride shows on Ride Details, lead first. Points are timed only when a
 * stored fastest award needs re-checking, so most rides never walk their points here.
 */
internal fun earnedAwardsFor(
    ride: RideEntity,
    points: List<GPSPointEntity>,
    achievements: Boolean,
    fastestSplits: Boolean,
): List<EarnedAchievement> {
    val json = ride.earnedAchievementsJson
    if (!achievements || json == null) return emptyList()
    val needsTiming = fastestSplits && AwardShelf.needsTiming(json)
    val facts = AwardShelf.timed(
        achievementFacts(ride),
        if (needsTiming) points.sortedBy { it.timestamp }.map(::effortSample) else emptyList(),
        needsTiming,
    )
    return AwardShelf.shown(json, facts, achievements, fastestSplits)
}

/** One award as the panel words it. */
internal data class AwardLine(
    val title: String,
    val value: String,
    val previousBest: String?,
    /** "Current record" while it stands, otherwise the date it was earned. */
    val status: String,
    val isCurrentRecord: Boolean,
)

internal fun awardLine(
    award: EarnedAchievement,
    strings: AppStrings,
    imperial: Boolean,
    locale: Locale,
    formatDate: (Long) -> String,
): AwardLine {
    fun figure(value: Double): String = awardFigure(award.type, value, imperial, locale)
    return AwardLine(
        title = strings.achievementName(award.type),
        value = figure(award.value),
        previousBest = award.previousBest?.let { strings.awardPreviousBest.format(locale, figure(it)) },
        status = if (award.isCurrentRecord) {
            strings.achievementCurrentRecord
        } else {
            strings.achievementEarnedOn.format(locale, formatDate(award.earnedAtEpochMillis))
        },
        isCurrentRecord = award.isCurrentRecord,
    )
}

/** An award's figure in its own unit: a distance, or a time as a clock. Shared with the share card. */
internal fun awardFigure(type: AchievementType, value: Double, imperial: Boolean, locale: Locale): String =
    if (type.isTime()) clock(value.toLong(), locale) else UnitFormatter.rideDistance(value, imperial, locale)

/** Seconds matter for a fastest kilometre, so times are a clock rather than "4min". */
internal fun clock(millis: Long, locale: Locale): String {
    val total = (millis / 1_000).coerceAtLeast(0)
    val hours = total / 3_600
    val minutes = (total % 3_600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        String.format(locale, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(locale, "%d:%02d", minutes, seconds)
    }
}

private fun AchievementType.isTime() =
    this == AchievementType.FASTEST_1K || this == AchievementType.FASTEST_5K || this == AchievementType.LONGEST_MOVING_TIME

/**
 * "Earned on this run/walk": the lead award, with the rest on tap (SCOPE_1.9.6 §4). Shows nothing
 * for a ride with no award or a persona that earns none.
 */
@Composable
internal fun EarnedAwardsCard(
    awards: List<EarnedAchievement>,
    persona: RidePersona,
    imperial: Boolean,
    strings: AppStrings,
    modifier: Modifier = Modifier,
) {
    val heading = strings.earnedOnThisActivity(persona) ?: return
    if (awards.isEmpty()) return
    val locale = Locale.getDefault()
    val dateFormat = remember(locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale) }
    var showAll by rememberSaveable { mutableStateOf(false) }

    Card(
        modifier = modifier.padding(horizontal = 16.dp).fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = heading,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
            val shown = if (showAll) awards else awards.take(1)
            shown.forEachIndexed { index, award ->
                AwardRow(awardLine(award, strings, imperial, locale) { dateFormat.format(Date(it)) }, lead = index == 0)
            }
            val hidden = awards.size - 1
            if (!showAll && hidden > 0) {
                TextButton(onClick = { showAll = true }) {
                    Text(strings.achievementMore.format(locale, hidden))
                }
            }
        }
    }
}

@Composable
internal fun AwardRow(line: AwardLine, lead: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            text = line.title,
            style = if (lead) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = listOfNotNull(line.value, line.previousBest).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = line.status,
            style = MaterialTheme.typography.bodySmall,
            color = if (line.isCurrentRecord) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
