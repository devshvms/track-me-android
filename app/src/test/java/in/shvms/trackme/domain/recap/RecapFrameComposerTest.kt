package `in`.shvms.trackme.domain.recap

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class RecapFrameComposerTest {
    @Test
    fun `cumulative route length adds each projected segment in pixels`() {
        // (0,0) → (3,4) → (3,10): segments of 5 px and 6 px.
        val lengths = RecapFrameComposer.cumulativeLengths(floatArrayOf(0f, 0f, 3f, 4f, 3f, 10f))
        assertArrayEquals(floatArrayOf(0f, 5f, 11f), lengths, 1e-4f)
    }

    @Test
    fun `a single point has zero length`() {
        assertArrayEquals(floatArrayOf(0f), RecapFrameComposer.cumulativeLengths(floatArrayOf(7f, 9f)), 0f)
    }
}
