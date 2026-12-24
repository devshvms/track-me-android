package `in`.shvms.trackme.domain.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK-444 (SCOPE_1.9.7 D8): elevation gain reads "—", not "0 m", with no altitude data. */
class ElevationGainStatTest {

    @Test
    fun `a ride whose every altitude is zero has no altitude data`() {
        assertFalse(ElevationGainStat.hasAltitudeData(sequenceOf(0.0, 0.0, 0.0)))
        assertFalse(ElevationGainStat.hasAltitudeData(emptySequence()))
    }

    @Test
    fun `one real altitude is enough, below sea level included`() {
        assertTrue(ElevationGainStat.hasAltitudeData(sequenceOf(0.0, 212.4, 0.0)))
        assertTrue(ElevationGainStat.hasAltitudeData(sequenceOf(-3.0)))
    }

    @Test
    fun `the figure shows until the points are read`() {
        assertTrue(ElevationGainStat.showsFigure(null))
        assertTrue(ElevationGainStat.showsFigure(true))
        assertFalse(ElevationGainStat.showsFigure(false))
        assertEquals("—", ElevationGainStat.UNAVAILABLE_TEXT)
    }
}
