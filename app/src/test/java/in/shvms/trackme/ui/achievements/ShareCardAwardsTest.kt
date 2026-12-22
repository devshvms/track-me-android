package `in`.shvms.trackme.ui.achievements

import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.domain.achievements.AchievementType
import `in`.shvms.trackme.domain.achievements.EarnedAchievement
import `in`.shvms.trackme.domain.export.card.ShareCardBadge
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class ShareCardAwardsTest {
    private val strings = AppStrings()

    private fun award(type: AchievementType, value: Double, previousBest: Double? = null) =
        EarnedAchievement(type, RidePersona.RUN, value, previousBest, 1_000L, isCurrentRecord = previousBest != null)

    @Test
    fun `a badge carries the same name, value and unit as Ride Details`() {
        val badges = shareCardBadges(
            listOf(
                award(AchievementType.FIRST_10K, 10_200.0),
                award(AchievementType.FASTEST_1K, 279_600.0, previousBest = 292_000.0),
                award(AchievementType.LONGEST_DISTANCE, 10_200.0, previousBest = 9_000.0),
            ),
            strings,
            imperial = false,
            Locale.US,
        )

        assertEquals(
            listOf(
                ShareCardBadge("first_10k", "First 10 km", null),
                ShareCardBadge("fastest_1k", "Fastest 1 km · 4:39", "Previous best 4:52"),
                // The one exception to Ride Details' name: a card has no "Earned on this run" heading, so
                // longest distance names the activity (SCOPE_1.9.6 §11.4a). The value and unit are unchanged.
                ShareCardBadge("longest_distance", "Longest run · 10.2 km", "Previous best 9.0 km"),
            ),
            badges,
        )
        val fastest = awardLine(award(AchievementType.FASTEST_1K, 279_600.0, 292_000.0), strings, false, Locale.US) { "" }
        assertEquals("${fastest.title} · ${fastest.value}", badges[1].headline)
        assertEquals(fastest.previousBest, badges[1].subline)
        // Longest distance: Ride Details' value and previous best, under the activity's name.
        val longest = awardLine(award(AchievementType.LONGEST_DISTANCE, 10_200.0, 9_000.0), strings, false, Locale.US) { "" }
        assertEquals("${strings.achievementLongestRun} · ${longest.value}", badges[2].headline)
        assertEquals(longest.previousBest, badges[2].subline)
    }

    @Test
    fun `events carry the award type only, and nothing for a key that is not an award`() {
        assertEquals(mapOf("type" to "fastest_5k"), AnalyticsManager.achievementProperties(AchievementType.FASTEST_5K))
        assertEquals(mapOf("type" to "first_5k"), AnalyticsManager.achievementAddedToCardProperties("first_5k"))
        assertNull(AnalyticsManager.achievementAddedToCardProperties("distance_pr"))
        assertNull(AnalyticsManager.achievementAddedToCardProperties(null))
    }
}
