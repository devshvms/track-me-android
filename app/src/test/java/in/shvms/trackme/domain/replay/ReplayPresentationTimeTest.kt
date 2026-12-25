package `in`.shvms.trackme.domain.replay

import `in`.shvms.trackme.domain.model.RidePersona
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplayPresentationTimeTest {
    @Test
    fun `frame n plays at n over fps seconds`() {
        assertEquals(0L, replayPresentationTimeUs(0, 30))
        assertEquals(33_333L, replayPresentationTimeUs(1, 30))
        assertEquals(1_000_000L, replayPresentationTimeUs(30, 30))
        assertEquals(500_000L, replayPresentationTimeUs(12, 24))
    }

    @Test
    fun `a 15 second replay at 30 fps ends one frame before 15 s whatever the render speed`() {
        val config = ReplayExportConfig(targetDurationSeconds = 15, fps = 30, persona = RidePersona.CYCLING)
        val frames = config.targetDurationSeconds * config.fps
        val last = replayPresentationTimeUs(frames - 1, config.fps)
        assertEquals(14_966_666L, last)
    }

    @Test
    fun `timestamps stay exact past the Int range of microseconds`() {
        assertEquals(2_400_000_000L, replayPresentationTimeUs(72_000, 30))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a negative frame is rejected`() {
        replayPresentationTimeUs(-1, 30)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `fps above 60 is rejected`() {
        replayPresentationTimeUs(0, 61)
    }
}
