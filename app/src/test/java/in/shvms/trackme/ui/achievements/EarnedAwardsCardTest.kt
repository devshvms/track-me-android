package `in`.shvms.trackme.ui.achievements

import `in`.shvms.trackme.data.local.HOME_DASHBOARD_METADATA_VERSION
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.domain.achievements.AchievementCodec
import `in`.shvms.trackme.domain.achievements.AchievementType
import `in`.shvms.trackme.domain.achievements.EarnedAchievement
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.localization.AppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class EarnedAwardsCardTest {
    private val strings = AppStrings()
    private val all = AchievementType.evaluated(fastestSplits = true)

    private fun award(type: AchievementType, value: Double, previousBest: Double? = null, current: Boolean = false) =
        EarnedAchievement(type, RidePersona.RUN, value, previousBest, 1_000L, isCurrentRecord = current)

    private fun line(award: EarnedAchievement) = awardLine(award, strings, imperial = false, Locale.US) { "21 Dec 2026" }

    @Test
    fun `a standing record says so and shows what it beat`() {
        val shown = line(award(AchievementType.LONGEST_DISTANCE, 10_200.0, previousBest = 9_000.0, current = true))

        assertEquals("Longest distance", shown.title)
        assertEquals("10.2 km", shown.value)
        assertEquals("Previous best 9.0 km", shown.previousBest)
        assertEquals("Current record", shown.status)
        assertTrue(shown.isCurrentRecord)
    }

    @Test
    fun `a first 5 km or a beaten record shows the day it was earned`() {
        val first = line(award(AchievementType.FIRST_5K, 5_012.0))
        val beaten = line(award(AchievementType.LONGEST_DISTANCE, 9_000.0, previousBest = 8_000.0))

        assertNull(first.previousBest)
        assertEquals("Earned 21 Dec 2026", first.status)
        assertEquals("Earned 21 Dec 2026", beaten.status)
        assertFalse(beaten.isCurrentRecord)
    }

    @Test
    fun `times keep their seconds`() {
        assertEquals("4:39", line(award(AchievementType.FASTEST_1K, 279_600.0)).value)
        assertEquals("1:02:05", line(award(AchievementType.LONGEST_MOVING_TIME, 3_725_000.0)).value)
        assertEquals("Previous best 4:40", line(award(AchievementType.FASTEST_1K, 279_600.0, previousBest = 280_000.0)).previousBest)
    }

    private fun ride(json: String?, distance: Double = 10_200.0) = RideEntity(
        id = 7,
        startTime = 1_000,
        endTime = 4_000_000,
        persona = "RUN",
        qualifiesForStats = true,
        dashboardActiveDurationMillis = 3_600_000,
        dashboardMetadataVersion = HOME_DASHBOARD_METADATA_VERSION,
        postRideCalculation = PostRideCalculation(maxSpeed = 0f, distance = distance, avgSpeed = 0f, pauseDuration = 0L),
        earnedAchievementsJson = json,
    )

    /** A point every 5 s at 4 m/s. */
    private val points = (0..60).map {
        GPSPointEntity(rideId = 7, latitude = 0.0, longitude = 0.0, altitude = 0.0, accuracy = 5f, speed = 4f,
            timestamp = 1_000L + it * 5_000L, isPaused = false, cumulativeDistanceMeters = it * 20.0)
    }

    @Test
    fun `the screen shows only what the stored ride still supports, and nothing while switched off`() {
        val json = AchievementCodec.encode(
            listOf(
                award(AchievementType.LONGEST_DISTANCE, 10_200.0, previousBest = 9_000.0, current = true),
                award(AchievementType.FIRST_10K, 10_200.0),
                award(AchievementType.FASTEST_1K, 250_000.0, previousBest = 300_000.0, current = true),
            ),
            all,
        )

        val shown = earnedAwardsFor(ride(json), points, achievements = true, fastestSplits = true)
        assertEquals(
            listOf(AchievementType.FIRST_10K, AchievementType.FASTEST_1K, AchievementType.LONGEST_DISTANCE),
            shown.map { it.type },
        )
        assertEquals(
            listOf(AchievementType.FIRST_10K, AchievementType.LONGEST_DISTANCE),
            earnedAwardsFor(ride(json), points, achievements = true, fastestSplits = false).map { it.type },
        )
        assertEquals(listOf(AchievementType.FASTEST_1K), earnedAwardsFor(ride(json, distance = 8_000.0), points, true, true).map { it.type })
        assertTrue(earnedAwardsFor(ride(json), points, achievements = false, fastestSplits = true).isEmpty())
        assertTrue(earnedAwardsFor(ride(null), points, achievements = true, fastestSplits = true).isEmpty())
    }
}
