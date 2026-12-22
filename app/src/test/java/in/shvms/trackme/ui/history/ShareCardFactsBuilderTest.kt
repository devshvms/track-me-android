package `in`.shvms.trackme.ui.history

import `in`.shvms.trackme.data.local.HOME_DASHBOARD_METADATA_VERSION
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.domain.UnitFormatter
import `in`.shvms.trackme.domain.export.card.ShareCardChoices
import `in`.shvms.trackme.domain.export.card.ShareCardContent
import `in`.shvms.trackme.domain.export.card.ShareCardField
import `in`.shvms.trackme.domain.export.card.shareCardLink
import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.domain.achievements.AchievementType
import `in`.shvms.trackme.domain.achievements.EarnedAchievement
import `in`.shvms.trackme.domain.export.card.ShareCardComposition
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.ui.achievements.cardAwardName
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** TASK-421 Slice 2d-1. A synthetic straight-line activity: no real ride data. */
class ShareCardFactsBuilderTest {
    private val strings = AppStrings()
    private val locale = Locale.UK

    /** [steps] points 10 m apart heading north at 3 m/s from a fixed origin. */
    private fun ride(
        persona: String = "RUN",
        steps: Int = 341,
        title: String? = "Evening run by the lake",
        elevation: Double? = 84.0,
        avgMps: Float = 3f,
        reconciled: Boolean = true,
    ): RideWithPoints {
        val points = List(steps) { i ->
            GPSPointEntity(
                rideId = 1, latitude = 12.97 + i * 10 / 111_320.0, longitude = 77.59, altitude = 900.0 + (i % 40),
                accuracy = 5f, speed = 3f, timestamp = 1_000_000L + i * 3_333L, isPaused = false,
            )
        }
        return RideWithPoints(
            ride = RideEntity(
                id = 1,
                startTime = 1_000_000L,
                endTime = 1_000_000L + 1_200_000L,
                dashboardActiveDurationMillis = 1_133_000L,
                dashboardMetadataVersion = if (reconciled) HOME_DASHBOARD_METADATA_VERSION else 0,
                title = title,
                persona = persona,
                postRideCalculation = PostRideCalculation(
                    maxSpeed = 3.4f, distance = (steps - 1) * 10.0, avgSpeed = avgMps, pauseDuration = 0L,
                    elevationGainMeters = elevation,
                ),
            ),
            points = points,
        )
    }

    private fun facts(r: RideWithPoints = ride(), imperial: Boolean = false, awards: List<EarnedAchievement> = emptyList()) =
        ShareCardFactsBuilder.build(r, awards, strings, imperial, { "Sun 20 Dec" }, locale)

    @Test
    fun `figures are the Ride Details screen's own labels and values`() {
        val f = facts().figures
        assertEquals(strings.distance, f.getValue(ShareCardField.DISTANCE).label)
        assertEquals(UnitFormatter.rideDistance(3400.0, false, locale), f.getValue(ShareCardField.DISTANCE).value)
        assertEquals(strings.duration, f.getValue(ShareCardField.MOVING_TIME).label)
        assertEquals("18:53", f.getValue(ShareCardField.MOVING_TIME).value)
        assertEquals(strings.total, f.getValue(ShareCardField.ELAPSED_TIME).label)
        assertEquals("20:00", f.getValue(ShareCardField.ELAPSED_TIME).value)
        assertEquals(strings.avgPace, f.getValue(ShareCardField.EFFORT).label)
        assertEquals(UnitFormatter.pace(3.0, false, locale), f.getValue(ShareCardField.EFFORT).value)
        assertEquals(UnitFormatter.elevation(84.0, false, locale), f.getValue(ShareCardField.ELEVATION_GAIN).value)
        assertEquals(strings.templateFastestKm, f.getValue(ShareCardField.FASTEST_SPLIT).label)
    }

    @Test
    fun `effort is speed for every persona that is not Run or Walk, in the rider's unit`() {
        val f = facts(ride(persona = "BIKE_DRIVE", avgMps = 12f), imperial = true).figures
        assertEquals(strings.avgSpeed, f.getValue(ShareCardField.EFFORT).label)
        assertEquals(UnitFormatter.speed(12.0, true, locale), f.getValue(ShareCardField.EFFORT).value)
        assertEquals(strings.templateFastestMi, f.getValue(ShareCardField.FASTEST_SPLIT).label)
    }

    @Test
    fun `unsupported figures are absent, never zero`() {
        val f = facts(ride(elevation = null, avgMps = 0f)).figures
        assertFalse(ShareCardField.ELEVATION_GAIN in f)
        assertFalse(ShareCardField.EFFORT in f)
    }

    @Test
    fun `an unreconciled ride shows no moving time rather than a guess`() {
        val f = facts(ride(reconciled = false)).figures
        assertFalse(ShareCardField.MOVING_TIME in f)
        assertEquals("20:00", f.getValue(ShareCardField.ELAPSED_TIME).value)
    }

    @Test
    fun `the route is privacy-trimmed, and a route too short to trim never reaches the card`() {
        val r = ride()
        val route = facts(r).route!!
        assertTrue(route.endsTrimmed)
        val first = route.runs.first().first()
        // 200 m in from the real start.
        assertTrue(first.latitude - r.points.first().latitude > 190 / 111_320.0)
        val short = facts(ride(steps = 30)) // 290 m
        assertFalse(short.route!!.endsTrimmed)
        assertNull(ShareCardContent.of(short, ShareCardChoices()).route)
    }

    @Test
    fun `split rows line up with the bars, km labels and a partial labelled by its distance`() {
        val f = facts()
        assertEquals(f.splits.size, f.splitRows.size)
        assertEquals("km 1", f.splitRows.first().label)
        assertEquals("5:33", f.splitRows.first().value)
        assertTrue(f.splits.last().isPartial)
        assertEquals(UnitFormatter.rideDistance(400.0, false, locale), f.splitRows.last().label)
    }

    @Test
    fun `default choices give distance, duration and pace, no place, and a ride link only with the route`() {
        val f = facts(ride().let { it.copy(ride = it.ride.copy(placeLabelStart = "Ulsoor", placeLabelEnd = "Ulsoor")) })
        val on = ShareCardContent.of(f, ShareCardChoices())
        assertEquals(listOf(strings.distance, strings.duration, strings.avgPace), on.figures.map { it.label })
        assertNull(on.placeLine)
        assertEquals("Sun 20 Dec", on.dateLine)
        assertTrue(on.link.endsWith("?utm_source=share_card"))
        assertEquals(shareCardLink(f.rideLink), on.link)
        // Route off: the install page, which says nothing about the activity.
        assertEquals(shareCardLink(null), ShareCardContent.of(f, ShareCardChoices(showRoute = false)).link)
    }

    @Test
    fun `the title is the rider's, or the generated default`() {
        assertEquals("Evening run by the lake", ShareCardFactsBuilder.cardTitle(ride()))
        val generated = ShareCardFactsBuilder.cardTitle(ride(title = null))
        assertTrue(generated.isNotBlank())
        assertNotEquals("Ride Details", generated)
    }

    @Test
    fun `card durations use the short form, unlike Ride Details`() {
        assertEquals("49:46", cardClock(2_986_000))
        assertEquals("1:45:12", cardClock(6_312_000))
        assertEquals("0:00", cardClock(0))
        assertEquals("5:33", cardClock(333_000))
    }

    @Test
    fun `longest distance names the activity on the card, other awards keep their names`() {
        fun award(type: AchievementType, persona: RidePersona) =
            EarnedAchievement(type, persona, 8_200.0, 7_600.0, 1_000L, isCurrentRecord = true)
        assertEquals("Longest run", cardAwardName(award(AchievementType.LONGEST_DISTANCE, RidePersona.RUN), strings))
        assertEquals("Longest walk", cardAwardName(award(AchievementType.LONGEST_DISTANCE, RidePersona.WALK), strings))
        assertEquals(strings.achievementFastest1k, cardAwardName(award(AchievementType.FASTEST_1K, RidePersona.RUN), strings))
        val badges = facts(awards = listOf(award(AchievementType.LONGEST_DISTANCE, RidePersona.RUN))).badges
        assertTrue(badges.single().headline.startsWith("Longest run · "))
        for (lang in listOf("es", "fr", "de", "hi", "ja", "zh")) {
            assertNotEquals(lang, "Longest run", getAppStrings(lang).achievementLongestRun)
            assertNotEquals(lang, "Longest walk", getAppStrings(lang).achievementLongestWalk)
        }
    }

    @Test
    fun `edit details keeps to 3 figures on the postcard and stickers and 4 on the receipt`() {
        val all = ShareCardField.entries.toSet()
        var choices = ShareCardChoices()
        assertFalse(choices.canAdd(ShareCardField.ELEVATION_GAIN, all))
        assertEquals(choices, choices.withField(ShareCardField.ELEVATION_GAIN, on = true, supported = all))
        choices = choices.withComposition(ShareCardComposition.RECEIPT, all).withField(ShareCardField.ELEVATION_GAIN, on = true, supported = all)
        assertEquals(4, choices.shownFields(all).size)
        assertFalse(choices.canAdd(ShareCardField.FASTEST_SPLIT, all))
        assertTrue(choices.canAdd(ShareCardField.DISTANCE, all)) // already on: can always go off
        // Only figures the activity has count: without moving time, a fourth choice fits the postcard.
        val noMoving = all - ShareCardField.MOVING_TIME
        assertEquals(3, ShareCardChoices().withField(ShareCardField.ELEVATION_GAIN, true, noMoving).shownFields(noMoving).size)
        // Leaving the receipt keeps the first three, so every toggle that reads on draws.
        val back = choices.withComposition(ShareCardComposition.PHOTO_STICKERS, all)
        assertEquals(listOf(ShareCardField.DISTANCE, ShareCardField.MOVING_TIME, ShareCardField.EFFORT), back.fields)
    }
}
