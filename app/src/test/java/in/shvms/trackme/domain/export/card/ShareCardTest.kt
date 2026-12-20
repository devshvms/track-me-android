package `in`.shvms.trackme.domain.export.card

import `in`.shvms.trackme.domain.export.isTrackMeArtifactDeepLink
import `in`.shvms.trackme.domain.export.template.ElevationProfile
import `in`.shvms.trackme.domain.export.template.PlaceReference
import `in`.shvms.trackme.domain.export.template.SplitBar
import `in`.shvms.trackme.domain.processor.RouteCoordinate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK-421: what a shared card may disclose. Twin of iOS's `ShareCardTests`. */
class ShareCardTest {
    private val line = listOf(RouteCoordinate(12.345678, 77.654321), RouteCoordinate(12.345999, 77.654999))
    private val route = ShareCardRoute(
        runs = listOf(line), joins = listOf(line), runIntensities = listOf(listOf(0.1f, 0.9f)),
        fastestSegment = line, endsTrimmed = true,
    )
    private val facts = ShareCardFacts(
        title = "Morning Run",
        figures = mapOf(
            ShareCardField.DISTANCE to ShareCardFigure("DISTANCE", "10.0 km"),
            ShareCardField.MOVING_TIME to ShareCardFigure("MOVING TIME", "1:00:45"),
            ShareCardField.EFFORT to ShareCardFigure("AVG PACE", "6:04 /km"),
            ShareCardField.ELEVATION_GAIN to ShareCardFigure("ELEVATION", "84 m"),
        ),
        route = route,
        placeStart = "Nagavara", placeFinish = "Nagavara",
        dateLine = "SUN 20 DEC",
        badges = listOf(ShareCardBadge("first_10k", "First 10 km", null), ShareCardBadge("longest_distance", "Longest run", "Previous best 8.2 km")),
        riderCondition = "Rainy",
        elevation = ElevationProfile(listOf(0.1f, 0.5f), 84.0),
        splits = listOf(SplitBar(1f, 1f, isFastest = true, isPartial = false)),
        rideLink = "https://trackme.shvms.in/r/abc123def456",
    )

    private fun card(choices: ShareCardChoices = ShareCardChoices(), from: ShareCardFacts = facts) = ShareCardContent.of(from, choices)

    @Test
    fun `defaults show the route, date, leading badge and written condition but never the place`() {
        val card = card()
        assertEquals(route, card.route)
        assertNull(card.placeLine)
        assertEquals("SUN 20 DEC", card.dateLine)
        assertEquals("first_10k", card.badge?.key)
        assertEquals("Rainy", card.conditionLine)
        assertEquals(listOf("10.0 km", "1:00:45", "6:04 /km"), card.figures.map { it.value })
        assertEquals("https://trackme.shvms.in/r/abc123def456?utm_source=share_card", card.link)
    }

    @Test
    fun `route off leaves nothing of the route in any composition or size`() {
        for (composition in ShareCardComposition.entries) for (size in ShareCardSize.entries) {
            val card = card(ShareCardChoices(composition, size, showRoute = false))
            assertNull(card.route)
            assertEquals("https://trackme.shvms.in/r/?utm_source=share_card", card.link)
            val everything = card.toString()
            for (trace in listOf("12.345", "77.654", "abc123def456", "Nagavara")) {
                assertFalse("$composition $size leaks $trace", everything.contains(trace))
            }
            // A chart-only card still tells the story of the run.
            assertNotNull(card.elevation)
            assertTrue(card.splits.isNotEmpty())
        }
    }

    @Test
    fun `turning the route off changes the cache key`() {
        assertNotEquals(card(), card(ShareCardChoices(showRoute = false)))
        assertEquals(card(), card())
    }

    @Test
    fun `a route whose ends could not be trimmed is not shown, and neither is its link`() {
        val short = card(from = facts.copy(route = route.copy(endsTrimmed = false)))
        assertNull(short.route)
        assertFalse(short.link.contains("abc123def456"))
        assertEquals(false, short.telemetryProperties["route"])
        assertNull(card(from = facts.copy(route = route.copy(runs = listOf(line.take(1))))).route)
        assertNull(card(from = facts.copy(route = null)).route)
    }

    @Test
    fun `place is a separate choice and an unresolved one prints nothing`() {
        val placed = card(ShareCardChoices(showRoute = false, place = PlaceReference.START_AND_FINISH))
        assertEquals("Nagavara", placed.placeLine)
        assertNull(placed.route)
        val unresolved = card(ShareCardChoices(place = PlaceReference.START_AND_FINISH), facts.copy(placeStart = null, placeFinish = null))
        assertNull(unresolved.placeLine)
        assertEquals(false, unresolved.telemetryProperties["place"])
    }

    @Test
    fun `fields keep the rider's order and drop what this activity cannot support`() {
        val fields = listOf(
            ShareCardField.ELEVATION_GAIN, ShareCardField.FASTEST_SPLIT, ShareCardField.DISTANCE, ShareCardField.ELEVATION_GAIN,
        )
        assertEquals(listOf("84 m", "10.0 km"), card(ShareCardChoices(fields = fields)).figures.map { it.value })
    }

    @Test
    fun `one badge at most, and a chosen one that is gone is never replaced by another`() {
        assertEquals("longest_distance", card(ShareCardChoices(badgeKey = "longest_distance")).badge?.key)
        // The rider chose "longest run", then trimmed the ride so that it no longer is.
        val trimmed = card(ShareCardChoices(badgeKey = "longest_distance"), facts.copy(badges = facts.badges.take(1)))
        assertNull(trimmed.badge)
        assertEquals(false, trimmed.telemetryProperties["badge"])
        assertNull(card(ShareCardChoices(showBadge = false)).badge)
        assertNull(card(from = facts.copy(badges = emptyList())).badge)
    }

    @Test
    fun `the rider's condition has its own choice and shows only when they wrote one`() {
        for (composition in ShareCardComposition.entries) for (size in ShareCardSize.entries) {
            val choices = ShareCardChoices(composition, size)
            assertEquals("Rainy", card(choices).conditionLine)
            assertNull(card(choices.copy(showCondition = false)).conditionLine)
        }
        // Independent both ways: hiding it hides nothing else, and hiding everything else keeps it.
        assertEquals(card().copy(conditionLine = null), card(ShareCardChoices(showCondition = false)))
        val onlyCondition = card(ShareCardChoices(showRoute = false, showDate = false, showBadge = false))
        assertEquals("Rainy", onlyCondition.conditionLine)
        for (unwritten in listOf(null, "", "  \n")) assertNull(card(from = facts.copy(riderCondition = unwritten)).conditionLine)
        assertEquals("Rainy", card(from = facts.copy(riderCondition = " Rainy\n")).conditionLine)
        assertFalse(card().telemetryProperties.values.contains("Rainy"))
    }

    @Test
    fun `telemetry names what the card shows and carries no values`() {
        assertEquals(
            mapOf("composition" to "photo_stickers", "size" to "story", "route" to true, "place" to false, "badge" to true),
            card(ShareCardChoices(ShareCardComposition.PHOTO_STICKERS, ShareCardSize.STORY)).telemetryProperties,
        )
    }

    @Test
    fun `only a TrackMe ride link can be printed`() {
        assertEquals("https://trackme.shvms.in/r/?utm_source=share_card", shareCardLink("https://example.com/r/abc"))
        // The existing renderer refuses links that fail this check.
        assertTrue(isTrackMeArtifactDeepLink(shareCardLink(null)))
        assertTrue(isTrackMeArtifactDeepLink(shareCardLink(facts.rideLink)))
    }
}
