package `in`.shvms.trackme.domain.live

import `in`.shvms.trackme.ui.localization.AppStrings
import `in`.shvms.trackme.ui.localization.SUPPORTED_LANGUAGE_CODES
import `in`.shvms.trackme.ui.localization.getAppStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMapCameraPolicyTest {
    private val en = AppStrings()
    private val origin = GeoPoint(12.9716, 77.5946)
    // ~2.5 km north
    private val nearbyRider = GeoPoint(12.9941, 77.5946)
    // ~3.5 km north
    private val farRider = GeoPoint(13.0031, 77.5946)

    @Test
    fun watchViewCyclesHostYouBothHostWhenAllowed() {
        assertEquals(LiveWatchView.YOU, LiveWatchCamera.next(LiveWatchView.HOST, LiveWatchLocationAccess.ALLOWED))
        assertEquals(LiveWatchView.BOTH, LiveWatchCamera.next(LiveWatchView.YOU, LiveWatchLocationAccess.ALLOWED))
        assertEquals(LiveWatchView.HOST, LiveWatchCamera.next(LiveWatchView.BOTH, LiveWatchLocationAccess.ALLOWED))
    }

    @Test
    fun watchViewStaysOnHostWithoutPermission() {
        assertEquals(LiveWatchView.HOST, LiveWatchCamera.next(LiveWatchView.HOST, LiveWatchLocationAccess.DENIED))
        assertEquals(LiveWatchView.HOST, LiveWatchCamera.next(LiveWatchView.YOU, LiveWatchLocationAccess.DENIED))
        assertEquals(LiveWatchView.HOST, LiveWatchCamera.next(LiveWatchView.HOST, LiveWatchLocationAccess.NOT_ASKED))
    }

    @Test
    fun permissionPromptOnlyOnFirstTapFromHostWhenNotAsked() {
        assertTrue(LiveWatchCamera.needsPermissionPrompt(LiveWatchView.HOST, LiveWatchLocationAccess.NOT_ASKED))
        assertFalse(LiveWatchCamera.needsPermissionPrompt(LiveWatchView.HOST, LiveWatchLocationAccess.ALLOWED))
        assertFalse(LiveWatchCamera.needsPermissionPrompt(LiveWatchView.HOST, LiveWatchLocationAccess.DENIED))
        assertFalse(LiveWatchCamera.needsPermissionPrompt(LiveWatchView.YOU, LiveWatchLocationAccess.NOT_ASKED))
    }

    @Test
    fun privacyNoteVisibleOnlyInYouAndBothWhenAllowed() {
        assertFalse(LiveWatchCamera.showsPrivacyNote(LiveWatchView.HOST, LiveWatchLocationAccess.ALLOWED))
        assertTrue(LiveWatchCamera.showsPrivacyNote(LiveWatchView.YOU, LiveWatchLocationAccess.ALLOWED))
        assertTrue(LiveWatchCamera.showsPrivacyNote(LiveWatchView.BOTH, LiveWatchLocationAccess.ALLOWED))
        assertFalse(LiveWatchCamera.showsPrivacyNote(LiveWatchView.YOU, LiveWatchLocationAccess.DENIED))
    }

    @Test
    fun watchAccessibilityLabelNamesUpcomingViewAndRespectsDenial() {
        assertEquals(
            en.liveWatchLocateYou,
            LiveWatchCamera.accessibilityLabel(LiveWatchView.HOST, LiveWatchLocationAccess.ALLOWED, "Neha", en),
        )
        assertEquals(
            en.liveWatchLocateEveryone,
            LiveWatchCamera.accessibilityLabel(LiveWatchView.YOU, LiveWatchLocationAccess.ALLOWED, "Neha", en),
        )
        assertEquals(
            "Show Neha",
            LiveWatchCamera.accessibilityLabel(LiveWatchView.BOTH, LiveWatchLocationAccess.ALLOWED, "Neha", en),
        )
        assertEquals(
            en.liveWatchLocateHostNoName,
            LiveWatchCamera.accessibilityLabel(LiveWatchView.BOTH, LiveWatchLocationAccess.ALLOWED, "   ", en),
        )
        assertEquals(
            "Show Neha",
            LiveWatchCamera.accessibilityLabel(LiveWatchView.HOST, LiveWatchLocationAccess.DENIED, "Neha", en),
        )
    }

    @Test
    fun watchPointsForBoundsHandlesMissingFixes() {
        assertEquals(listOf(origin), LiveWatchCamera.pointsForBounds(LiveWatchView.HOST, origin, nearbyRider))
        assertEquals(listOf(nearbyRider), LiveWatchCamera.pointsForBounds(LiveWatchView.YOU, origin, nearbyRider))
        assertEquals(listOf(origin, nearbyRider), LiveWatchCamera.pointsForBounds(LiveWatchView.BOTH, origin, nearbyRider))
        assertEquals(listOf(origin), LiveWatchCamera.pointsForBounds(LiveWatchView.BOTH, origin, null))
        assertTrue(LiveWatchCamera.pointsForBounds(LiveWatchView.YOU, origin, GeoPoint(Double.NaN, 0.0)).isEmpty())
    }

    @Test
    fun groupCameraFiltersWithinThreeKilometersAndFallsBackToYou() {
        assertTrue(LiveRideGroupCamera.distanceMeters(origin, nearbyRider) < LiveRideGroupCamera.GROUP_RADIUS_METERS)
        assertTrue(LiveRideGroupCamera.distanceMeters(origin, farRider) > LiveRideGroupCamera.GROUP_RADIUS_METERS)

        val invalid = GeoPoint(95.0, 77.5)
        val near = LiveRideGroupCamera.ridersInRange(origin, listOf(nearbyRider, farRider, invalid))
        assertEquals(listOf(nearbyRider), near)
        assertTrue(LiveRideGroupCamera.hasGroupView(origin, listOf(nearbyRider, farRider)))
        assertFalse(LiveRideGroupCamera.hasGroupView(origin, listOf(farRider, invalid)))
        assertEquals(LiveRideGroupView.YOU, LiveRideGroupCamera.resolved(LiveRideGroupView.GROUP, origin, listOf(farRider)))
        assertEquals(listOf(origin, nearbyRider), LiveRideGroupCamera.groupPoints(origin, listOf(nearbyRider, farRider)))
        assertTrue(LiveRideGroupCamera.groupPoints(origin, listOf(farRider)).isEmpty())
    }

    @Test
    fun allSevenLanguagesDefineNonBlankTask474Labels() {
        for (code in SUPPORTED_LANGUAGE_CODES) {
            val s = getAppStrings(code)
            assertTrue("$code liveWatchLocationOff", s.liveWatchLocationOff.isNotBlank())
            assertTrue("$code liveWatchLocationNote", s.liveWatchLocationNote.isNotBlank())
            assertTrue("$code liveWatchLocateYou", s.liveWatchLocateYou.isNotBlank())
            assertTrue("$code liveWatchLocateEveryone", s.liveWatchLocateEveryone.isNotBlank())
            assertTrue("$code liveWatchLocateHost", s.liveWatchLocateHost.contains("%1\$s"))
            assertTrue("$code liveWatchLocateHostNoName", s.liveWatchLocateHostNoName.isNotBlank())
            assertTrue("$code liveRideShowGroup", s.liveRideShowGroup.isNotBlank())
            assertEquals(
                s.liveRideShowGroup,
                LiveRideGroupCamera.accessibilityLabel(LiveRideGroupView.YOU, s),
            )
            assertEquals(
                s.liveWatchLocateYou,
                LiveRideGroupCamera.accessibilityLabel(LiveRideGroupView.GROUP, s),
            )
        }
    }
}
