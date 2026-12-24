package `in`.shvms.trackme.domain.replay

import android.graphics.Bitmap
import android.graphics.Canvas
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.data.local.entity.PostRideCalculation
import `in`.shvms.trackme.data.local.entity.RideEntity
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import `in`.shvms.trackme.domain.model.RidePersona
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun `replay export keeps explicit frame over fps timestamps through shared encoder`() {
        runBlocking {
            val config = ReplayExportConfig(
                targetDurationSeconds = 15,
                fps = 24,
                applyPrivacyTrim = false,
                persona = RidePersona.CYCLING,
            )
            val spec = replayEncoderSpec(config)
            assertTrue(spec.explicitTimestamps)
            assertFalse(spec.hardwareCanvas)
            assertEquals(24, spec.fps)
            assertEquals(8_000_000, spec.bitRate)

            var capturedSpec: VideoEncoderSpec? = null
            var capturedFrames = 0
            val exporter = MediaCodecReplayExporter.withEncoderForTest(
                renderer = object : ReplayFrameRenderer {
                    override fun renderFrame(
                        canvas: Canvas,
                        points: List<GPSPointEntity>,
                        progress: Float,
                        persona: RidePersona,
                        stats: ReplayStats,
                        deepLink: String?,
                        mapSnapshot: Bitmap?,
                        routeProjection: List<Pair<Float, Float>>?,
                        overlay: ReplayOverlay,
                    ) = Unit
                },
                surfaceEncoder = { output, encSpec, frameCount, onProgress, _ ->
                    capturedSpec = encSpec
                    capturedFrames = frameCount
                    output.writeBytes(byteArrayOf(0x00))
                    onProgress(1f)
                },
            )
            val ride = RideEntity(
                id = 1L,
                startTime = 1_000L,
                endTime = 61_000L,
                postRideCalculation = PostRideCalculation(maxSpeed = 5f, distance = 1_200.0, avgSpeed = 4f, pauseDuration = 0L),
            )
            val points = listOf(
                GPSPointEntity(rideId = 1L, latitude = 28.60, longitude = 77.20, altitude = 0.0, timestamp = 1_000L, speed = 5f, accuracy = 4f, isPaused = false),
                GPSPointEntity(rideId = 1L, latitude = 28.61, longitude = 77.21, altitude = 0.0, timestamp = 61_000L, speed = 5f, accuracy = 4f, isPaused = false),
            )
            val dir = Files.createTempDirectory("replay-ts-test").toFile()
            try {
                val result = exporter.exportReplay(RideWithPoints(ride, points), config, dir)
                assertTrue(result.isSuccess)
                val resolvedSpec = capturedSpec!!
                assertTrue(resolvedSpec.explicitTimestamps)
                assertEquals(24, resolvedSpec.fps)
                assertEquals(15 * 24, capturedFrames)
                assertEquals(
                    14_958_333L,
                    presentationTimeUsForFrame(capturedFrames - 1, resolvedSpec.fps),
                )
                result.getOrNull()?.delete()
            } finally {
                dir.deleteRecursively()
            }
        }
    }
}
