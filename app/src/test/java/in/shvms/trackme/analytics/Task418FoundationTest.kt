package `in`.shvms.trackme.analytics

import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PauseOrigin
import `in`.shvms.trackme.data.local.entity.PauseOriginConverters
import `in`.shvms.trackme.data.local.entity.isConfirmedAutoPause
import `in`.shvms.trackme.data.local.entity.isExplicitAutoPause
import `in`.shvms.trackme.data.local.entity.isManualPauseBoundary
import `in`.shvms.trackme.data.local.entity.isUnknownPauseOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Task418FoundationTest {

    @Test
    fun `rideCompletedProperties normalizes persona and source_kind without location data`() {
        val runRecorded = AnalyticsManager.rideCompletedProperties(
            rideId = "42",
            durationSeconds = 1845L,
            distanceKm = 12.34,
            persona = "RUN",
            sourceKind = "RECORDED",
        )
        assertEquals("42", runRecorded["ride_id"])
        assertEquals(1845L, runRecorded["duration_seconds"])
        assertEquals(12.34, runRecorded["distance_km"])
        assertEquals("run", runRecorded["persona"])
        assertEquals("recorded", runRecorded["source_kind"])
        assertFalse(runRecorded.containsKey("latitude"))
        assertFalse(runRecorded.containsKey("longitude"))
        assertFalse(runRecorded.containsKey("place"))

        val importedWalk = AnalyticsManager.rideCompletedProperties(
            rideId = "43",
            durationSeconds = 900L,
            distanceKm = 1.2,
            persona = "WALK",
            sourceKind = "IMPORTED",
        )
        assertEquals("walk", importedWalk["persona"])
        assertEquals("imported", importedWalk["source_kind"])

        val fallback = AnalyticsManager.rideCompletedProperties(
            rideId = "44",
            durationSeconds = 60L,
            distanceKm = 0.5,
            persona = "UNKNOWN_PERSONA",
            sourceKind = "THIRD_PARTY",
        )
        assertEquals("auto", fallback["persona"])
        assertEquals("recorded", fallback["source_kind"])
    }

    @Test
    fun `PauseOrigin strict 3-way helpers distinguish AUTO, MANUAL, and legacy UNKNOWN`() {
        fun pt(isPaused: Boolean, origin: PauseOrigin?) = GPSPointEntity(
            rideId = 1L,
            latitude = 0.0,
            longitude = 0.0,
            altitude = 0.0,
            accuracy = 5f,
            speed = 0f,
            timestamp = 1_000L,
            isPaused = isPaused,
            pauseOrigin = origin,
        )

        val auto = pt(true, PauseOrigin.AUTO)
        assertTrue(auto.isConfirmedAutoPause)
        assertFalse(auto.isUnknownPauseOrigin)
        assertFalse(auto.isManualPauseBoundary)

        val manual = pt(true, PauseOrigin.MANUAL)
        assertFalse(manual.isConfirmedAutoPause)
        assertFalse(manual.isUnknownPauseOrigin)
        assertTrue(manual.isManualPauseBoundary)

        val legacyUnknown = pt(true, null)
        assertFalse("Legacy null pauseOrigin must NOT be hidden as confirmed AUTO", legacyUnknown.isConfirmedAutoPause)
        assertTrue(legacyUnknown.isUnknownPauseOrigin)
        assertFalse(legacyUnknown.isManualPauseBoundary)
        // Legacy helper kept intact for pre-TASK-419 callers
        assertTrue(legacyUnknown.isExplicitAutoPause)
    }

    @Test
    fun `PauseOrigin fromStoredValue and converter reject malformed values identically to iOS`() {
        val converter = PauseOriginConverters()
        assertEquals(PauseOrigin.AUTO, PauseOrigin.fromStoredValue("AUTO"))
        assertEquals(PauseOrigin.MANUAL, PauseOrigin.fromStoredValue("MANUAL"))
        assertEquals(PauseOrigin.AUTO, converter.fromStoredValue("AUTO"))
        assertEquals(PauseOrigin.MANUAL, converter.fromStoredValue("MANUAL"))

        val malformed = listOf(null, "", " ", " AUTO ", "MANUAL\n", "auto", "manual", "UNKNOWN", "BOGUS")
        malformed.forEach { raw ->
            assertNull("Expected null for PauseOrigin.fromStoredValue($raw)", PauseOrigin.fromStoredValue(raw))
            assertNull("Expected null for converter.fromStoredValue($raw)", converter.fromStoredValue(raw))
        }
    }
}
