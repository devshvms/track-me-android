package `in`.shvms.trackme.data.local

import `in`.shvms.trackme.data.local.dao.EffortPointRow
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomAchievementStoreTest {

    private fun ride(persona: String = "RUN", metadataVersion: Int = HOME_DASHBOARD_METADATA_VERSION) = RideEntity(
        id = 7,
        startTime = 1_000,
        endTime = 2_000_000,
        persona = persona,
        qualifiesForStats = true,
        dashboardActiveDurationMillis = 1_500_000,
        dashboardMetadataVersion = metadataVersion,
        postRideCalculation = PostRideCalculation(maxSpeed = 0f, distance = 4_996.0, avgSpeed = 0f, pauseDuration = 0L),
    )

    @Test
    fun `facts use the stored unrounded distance and the reconciled moving time`() {
        val facts = achievementFacts(ride())
        assertEquals("7", facts.rideKey)
        assertEquals(RidePersona.RUN, facts.persona)
        assertEquals(4_996.0, facts.distanceMeters, 0.0)
        assertEquals(1_500_000L, facts.movingMillis)
        assertTrue(facts.isEligible)
    }

    @Test
    fun `an unreconciled moving time is unknown, not zero, and an unknown persona earns nothing`() {
        assertNull(achievementFacts(ride(metadataVersion = 0)).movingMillis)
        assertFalse(achievementFacts(ride(persona = "SOMETHING_NEW")).isEligible)
    }

    @Test
    fun `a ride still recording is not replayed`() {
        assertTrue(isFinishedRide(ride()))
        assertFalse(isFinishedRide(ride().copy(endTime = null)))
        assertFalse(isFinishedRide(ride().copy(endTime = 0)))
    }

    @Test
    fun `any pause marker ends a timed stretch`() {
        assertFalse(effortSample(EffortPointRow(1, 10.0, isPaused = false, pauseOrigin = null)).isPauseBoundary)
        assertTrue(effortSample(EffortPointRow(1, 10.0, isPaused = true, pauseOrigin = null)).isPauseBoundary)
        assertTrue(effortSample(EffortPointRow(1, 10.0, isPaused = false, pauseOrigin = PauseOrigin.MANUAL)).isPauseBoundary)
    }
}
