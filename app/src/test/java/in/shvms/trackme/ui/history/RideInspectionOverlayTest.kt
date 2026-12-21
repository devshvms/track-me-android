package `in`.shvms.trackme.ui.history

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import `in`.shvms.trackme.data.local.entity.GPSPointEntity
import `in`.shvms.trackme.domain.stats.RideChartReadModel
import `in`.shvms.trackme.domain.stats.RideChartViewport
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.getAppStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RideInspectionOverlayTest {
    @get:Rule
    val rule = createRobolectricComposeRule()

    private fun pts(n: Int, startMillis: Long = 1_700_000_000_000L) = (0 until n).map {
        GPSPointEntity(
            rideId = 1,
            latitude = 12.0 + it * 1e-5,
            longitude = 77.0,
            altitude = 100.0 + it % 50,
            accuracy = 4f,
            speed = 3f,
            timestamp = startMillis + it * 1000L,
            isPaused = false,
            cumulativeDistanceMeters = it * 3.0,
        )
    }

    @Composable
    private fun Chart(
        points: List<GPSPointEntity>,
        model: RideChartReadModel,
        vp: RideChartViewport,
        scrubIndex: Int = points.lastIndex,
        onScrub: (Int) -> Unit = {},
        onFinished: () -> Unit = {},
        onVp: (RideChartViewport) -> Unit = {},
    ) {
        MaterialTheme {
            RideBoundedInspectionChart(
                points = points,
                readModel = model,
                viewport = vp,
                onViewportChange = onVp,
                showAutoPauses = true,
                usesPace = false,
                minSpeed = 0f,
                maxSpeed = 20f,
                minAlt = 90f,
                maxAlt = 160f,
                speedColor = Color.Blue,
                altColor = Color.Green,
                scrubIndex = scrubIndex,
                onScrub = onScrub,
                onScrubFinished = onFinished,
                imperial = false,
                liveShareIntervals = emptyList(),
                strings = getAppStrings("en"),
                modifier = Modifier.fillMaxWidth().height(190.dp).testTag("chart"),
            )
        }
    }

    private fun showFullRecording(trimmed: Int, full: Int) {
        var points by mutableStateOf(pts(trimmed))
        val rideStart = 1_700_000_000_000L
        var size = -1
        lateinit var host: View
        rule.setContent {
            val syncModel = remember(points, rideStart) {
                if (points.size <= 512) RideChartReadModel.fromEntities(points, rideStartMillis = rideStart) else null
            }
            val asyncModel by produceState<RideChartReadModel?>(initialValue = null, key1 = points, key2 = rideStart) {
                value = if (points.size > 512) {
                    withContext(Dispatchers.Default) {
                        RideChartReadModel.fromEntities(points, rideStartMillis = rideStart)
                    }
                } else {
                    null
                }
            }
            val chartReadModel = syncModel ?: asyncModel ?: RideChartReadModel.empty()
            size = chartReadModel.samples.size
            host = LocalView.current
            Chart(points, chartReadModel, RideChartViewport.FULL)
        }
        fun draw() = rule.runOnIdle {
            val bmp = Bitmap.createBitmap(host.width.coerceAtLeast(1), host.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bmp))
        }
        draw()
        assertEquals(trimmed, size)
        points = pts(full)
        draw()
        assertEquals("read model must follow points synchronously for <= 512", full, size)
    }

    @Test
    fun shortRideShowFullRecordingDoesNotCrash() = showFullRecording(200, 400)

    @Test
    fun shortRideHideInactivityUpdatesReadModel() = showFullRecording(400, 200)

    @Test
    fun staleMismatchedReadModelAndScrubIndexDoesNotCrash() {
        val points = pts(400)
        val staleModel = RideChartReadModel.fromEntities(pts(200))
        lateinit var host: View
        rule.setContent {
            host = LocalView.current
            Chart(points, staleModel, RideChartViewport.FULL, scrubIndex = 399)
        }
        rule.runOnIdle {
            val bmp = Bitmap.createBitmap(host.width.coerceAtLeast(1), host.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            host.draw(Canvas(bmp))
        }
    }

    @Test
    fun pinchThreeTimesZoomsThreeTimesWithHoistedViewport() {
        var vp by mutableStateOf(RideChartViewport.FULL)
        var calls = 0
        val points = pts(400)
        val model = RideChartReadModel.fromEntities(points)
        rule.setContent {
            Chart(points, model, vp) {
                calls++
                vp = it
            }
        }
        rule.waitForIdle()
        val node = rule.onNodeWithTag("chart")
        node.performTouchInput {
            down(0, Offset(centerX - 40f, centerY * 0.6f))
            down(1, Offset(centerX + 40f, centerY * 0.6f))
        }
        repeat(10) { i ->
            node.performTouchInput {
                val d = 40f + (i + 1) * 8f
                updatePointerTo(0, Offset(centerX - d, centerY * 0.6f))
                updatePointerTo(1, Offset(centerX + d, centerY * 0.6f))
                move()
            }
            rule.waitForIdle()
        }
        node.performTouchInput {
            up(0)
            up(1)
        }
        assertTrue("expected multi-step pinch callbacks, got $calls", calls >= 8)
        assertEquals(1f / 3f, vp.span, 0.08f)
    }

    @Test
    fun verticalSwipeOnChartLetsPageScroll() {
        val state = ScrollState(0)
        val points = pts(400)
        val model = RideChartReadModel.fromEntities(points)
        rule.setContent {
            MaterialTheme {
                Column(Modifier.height(400.dp).verticalScroll(state)) {
                    Chart(points, model, RideChartViewport.FULL)
                    Spacer(Modifier.height(1500.dp))
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("chart").performTouchInput {
            swipeUp(startY = height * 0.7f, endY = height * 0.1f, durationMillis = 250)
        }
        rule.waitForIdle()
        assertTrue("expected vertical swipe to scroll parent, got ${state.value}", state.value > 0)
    }

    @Test
    fun dragUpdatesSelectionBeforeCommittingTheCameraOnce() {
        val points = pts(400)
        val model = RideChartReadModel.fromEntities(points)
        var selection = -1
        var committed = 0
        rule.setContent {
            Chart(
                points, model, RideChartViewport.FULL,
                onScrub = { selection = it }, onFinished = { committed++ },
            )
        }
        val node = rule.onNodeWithTag("chart")
        node.performTouchInput {
            down(Offset(width * 0.2f, height * 0.3f))
            moveTo(Offset(width * 0.65f, height * 0.3f))
            moveTo(Offset(width * 0.8f, height * 0.3f))
        }
        rule.runOnIdle {
            assertTrue(selection in 1 until points.lastIndex)
            assertEquals(0, committed)
        }
        node.performTouchInput { up() }
        rule.runOnIdle { assertEquals(1, committed) }
    }

    @Test
    fun elapsedMillisFollowsRideStartRegardlessOfTrim() {
        val rideStart = 1_700_000_000_000L
        val trimmedPts = pts(10, startMillis = rideStart + 120_000L)
        val model = RideChartReadModel.fromEntities(trimmedPts, rideStartMillis = rideStart)
        assertEquals(120_000L, model.elapsedMillisForRawIndex(0))
        assertEquals(125_000L, model.elapsedMillisForRawIndex(5))
    }
}
