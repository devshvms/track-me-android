package `in`.shvms.trackme.domain.replay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SurfaceVideoEncoderTest {
    @Test
    fun `explicit timestamps put frame n at n over fps seconds`() {
        assertEquals(0L, presentationTimeUsForFrame(0, 30))
        assertEquals(33_333L, presentationTimeUsForFrame(1, 30))
        assertEquals(1_000_000L, presentationTimeUsForFrame(30, 30))
    }

    @Test
    fun `a 50 second recap at 30 fps stamps its last frame one frame before 50 s`() {
        val frames = 50 * 30
        val last = presentationTimeUsForFrame(frames - 1, 30)
        // Plus one 33 ms frame, the file plays for 50 s, however long the phone took to draw it.
        assertEquals(49_966_666L, last)
    }

    @Test
    fun `timestamps stay exact past the Int range of microseconds`() {
        // 40 min at 30 fps: frame * 1_000_000 overflows Int, so the maths must be Long.
        assertEquals(2_400_000_000L, presentationTimeUsForFrame(72_000, 30))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a negative frame is rejected`() {
        presentationTimeUsForFrame(-1, 30)
    }

    @Test
    fun `the replay keeps surface timestamps and the software canvas by default`() {
        val spec = VideoEncoderSpec(width = 1080, height = 1920, fps = 30, bitRate = 8_000_000)
        assertFalse(spec.explicitTimestamps)
        assertFalse(spec.hardwareCanvas)
        assertEquals(1, spec.iFrameIntervalSeconds)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `fps above 60 is rejected`() {
        VideoEncoderSpec(width = 1080, height = 1920, fps = 61, bitRate = 6_000_000)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a zero bit rate is rejected`() {
        VideoEncoderSpec(width = 1080, height = 1920, fps = 30, bitRate = 0)
    }
}
