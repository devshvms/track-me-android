package `in`.shvms.trackme.ui.history

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.domain.recap.ProcessedRecapRoute
import `in`.shvms.trackme.domain.recap.RecapKeyframeCacheKey
import `in`.shvms.trackme.domain.recap.RecapKeyframes
import `in`.shvms.trackme.domain.recap.RecapPeriod
import `in`.shvms.trackme.domain.recap.RecapSelectedTrip
import `in`.shvms.trackme.domain.recap.RecapSelectionResult
import `in`.shvms.trackme.domain.recap.RecapTripCandidate
import `in`.shvms.trackme.domain.recap.RecapWindow
import `in`.shvms.trackme.testing.createRobolectricComposeRule
import `in`.shvms.trackme.ui.localization.AppStrings
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp")
class RecapVideoDialogTest {
    @get:Rule
    val composeRule = createRobolectricComposeRule()

    private val strings = AppStrings()

    private fun item(rideId: Long, label: String, km: Double, rank: Int): RecapItemUi {
        val route = ProcessedRecapRoute(
            coordinates = emptyList(),
            gapSegmentIndices = emptySet(),
            normalizedCardShape = null,
            cardGapSegments = emptySet(),
            anchorLat = null,
            anchorLng = null,
            destinationLat = null,
            destinationLng = null,
        )
        return RecapItemUi(
            rideId = rideId,
            startTimeMillis = 1_700_000_000_000L + rank * 86_400_000L,
            distanceKm = km,
            persona = RidePersona.CYCLING,
            destinationLabel = label,
            hudLine = label,
            dateLabel = label,
            countryCode = null,
            countryFlag = "",
            countryName = "",
            route = route,
            importanceRank = rank,
        )
    }

    private fun threeTripPrepared(): RecapPreparedPeriod {
        val items = listOf(
            item(1L, "CityOne", 18.0, 0),
            item(2L, "CityTwo", 20.0, 1),
            item(3L, "CityThree", 22.0, 2),
        )
        val window = RecapWindow(
            period = RecapPeriod.MONTH,
            periodKey = "2026-11",
            startMillis = 1_698_796_800_000L,
            endMillis = 1_701_388_799_999L,
            year = 2026,
            monthValue = 11,
            isoWeek = null,
        )
        val selected = items.map {
            RecapSelectedTrip(
                candidate = RecapTripCandidate(it.rideId, it.startTimeMillis, it.distanceKm, it.persona, emptyList()),
                importanceRank = it.importanceRank,
            )
        }
        return RecapPreparedPeriod(
            window = window,
            selection = RecapSelectionResult(
                window = window,
                selected = selected,
                totalTripCount = 3,
                totalKm = 60.0,
                omittedCount = 0,
                personaCounts = mapOf(RidePersona.CYCLING to 3),
                isEligible = true,
            ),
            items = items,
            totalCities = 0,
            totalCountries = 0,
        )
    }

    private fun eightTripCappedWeekPrepared(): RecapPreparedPeriod {
        val items = (1..7).map { idx -> item(idx.toLong(), "City$idx", 10.0, idx - 1) }
        val window = RecapWindow(
            period = RecapPeriod.WEEK,
            periodKey = "2026-W51",
            startMillis = 1_765_670_400_000L,
            endMillis = 1_766_275_199_999L,
            year = 2026,
            monthValue = 12,
            isoWeek = 51,
        )
        val selected = items.map {
            RecapSelectedTrip(
                candidate = RecapTripCandidate(it.rideId, it.startTimeMillis, it.distanceKm, it.persona, emptyList()),
                importanceRank = it.importanceRank,
            )
        }
        return RecapPreparedPeriod(
            window = window,
            selection = RecapSelectionResult(
                window = window,
                selected = selected,
                totalTripCount = 8,
                totalKm = 80.0,
                omittedCount = 1,
                personaCounts = mapOf(RidePersona.CYCLING to 8),
                isEligible = true,
            ),
            items = items,
            totalCities = 0,
            totalCountries = 0,
        )
    }

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun `removing first of three trips then sharing immediately rejects stale keyframes during delayed recapture`() {
        val prepared = threeTripPrepared()
        val initialCaptureGate = CompletableDeferred<RecapKeyframes?>()
        val delayedRecaptureGate = CompletableDeferred<RecapKeyframes?>()
        var captureCalls = 0
        var exportedRideIds: List<Long>? = null
        var exportedExistingKeyframes: RecapKeyframes? = null
        val tempDir = Files.createTempDirectory("recap-dialog-delayed").toFile()

        try {
            composeRule.setContent {
                RecapVideoDialogContent(
                    initialPeriod = RecapPeriod.MONTH,
                    strings = strings,
                    language = "en",
                    imperial = false,
                    reduceMotion = true,
                    loadPeriod = { _, _ -> prepared },
                    captureKeyframes = { period, items, plan ->
                        captureCalls++
                        val key = RecapKeyframeCacheKey(period, items.map { it.rideId })
                        if (items.map { it.rideId } == listOf(1L, 2L, 3L)) {
                            initialCaptureGate.complete(RecapVideoPipeline.buildFallbackKeyframes(items, plan, cacheKey = key))
                            initialCaptureGate.await()
                        } else {
                            delayedRecaptureGate.await()
                        }
                    },
                    exportVideo = { _, items, _, _, _, _, existingKeyframes, _ ->
                        exportedRideIds = items.map { it.rideId }
                        exportedExistingKeyframes = existingKeyframes
                        File(tempDir, "out.mp4").apply { writeBytes(byteArrayOf(0x01)) }
                    },
                    onExportSuccess = { _, file, _ -> file.delete() },
                    onDismiss = {},
                )
            }

            composeRule.waitForIdle()
            assertTrue("Initial capture should have run", initialCaptureGate.isCompleted)
            // Reduce Motion card omits unknown 0 cities / 0 countries.
            composeRule.onNodeWithText("3 trips").assertIsDisplayed()

            // Remove the first of the three trips (CityOne / rideId=1L) while recapture is delayed.
            composeRule.onNodeWithText("CityOne · 18.0 km").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Immediately share before delayedRecaptureGate completes.
            composeRule.onNodeWithText(strings.recapShareVideo).performScrollTo().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(2L, 3L), exportedRideIds)
            assertNull("Stale [1,2,3] keyframes must not be passed to export after removing trip 1", exportedExistingKeyframes)
            assertFalse(delayedRecaptureGate.isCompleted)
            assertTrue(captureCalls >= 2)
        } finally {
            delayedRecaptureGate.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `removing first of three trips then sharing after failed recapture passes null existingKeyframes`() {
        val prepared = threeTripPrepared()
        var exportedRideIds: List<Long>? = null
        var exportedExistingKeyframes: RecapKeyframes? = null
        val tempDir = Files.createTempDirectory("recap-dialog-failed").toFile()

        try {
            composeRule.setContent {
                RecapVideoDialogContent(
                    initialPeriod = RecapPeriod.MONTH,
                    strings = strings,
                    language = "en",
                    imperial = false,
                    reduceMotion = true,
                    loadPeriod = { _, _ -> prepared },
                    captureKeyframes = { period, items, plan ->
                        if (items.map { it.rideId } == listOf(1L, 2L, 3L)) {
                            RecapVideoPipeline.buildFallbackKeyframes(
                                items,
                                plan,
                                cacheKey = RecapKeyframeCacheKey(period, items.map { it.rideId }),
                            )
                        } else {
                            null // Simulate failed recapture on [2, 3].
                        }
                    },
                    exportVideo = { _, items, _, _, _, _, existingKeyframes, _ ->
                        exportedRideIds = items.map { it.rideId }
                        exportedExistingKeyframes = existingKeyframes
                        File(tempDir, "out.mp4").apply { writeBytes(byteArrayOf(0x01)) }
                    },
                    onExportSuccess = { _, file, _ -> file.delete() },
                    onDismiss = {},
                )
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithText("CityOne · 18.0 km").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(strings.recapShareVideo).performScrollTo().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(2L, 3L), exportedRideIds)
            assertNull("Stale [1,2,3] keyframes must be cleared when [2,3] recapture fails", exportedExistingKeyframes)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `capped week shows 8 and 80 then 7 and 70 across TalkBack and Reduce Motion after excluding one`() {
        val prepared = eightTripCappedWeekPrepared()
        val tempDir = Files.createTempDirectory("recap-dialog-capped").toFile()
        var exportedTripsLine = ""

        try {
            composeRule.setContent {
                RecapVideoDialogContent(
                    initialPeriod = RecapPeriod.WEEK,
                    strings = strings,
                    language = "en",
                    imperial = false,
                    reduceMotion = true,
                    loadPeriod = { _, _ -> prepared },
                    captureKeyframes = { _, _, _ -> null },
                    exportVideo = { _, _, _, _, text, _, _, _ ->
                        exportedTripsLine = text.outroLines.first()
                        File(tempDir, "out.mp4").apply { writeBytes(byteArrayOf(0x01)) }
                    },
                    onExportSuccess = { _, file, _ -> file.delete() },
                    onDismiss = {},
                )
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithText("80.0 km").assertIsDisplayed()
            composeRule.onNodeWithText("8 trips").assertIsDisplayed()
            composeRule.onNode(
                hasContentDescription("80.0 km", substring = true) and hasContentDescription("8 trips", substring = true)
            ).assertExists()

            // Exclude City1 -> TalkBack, Reduce Motion card, and export all drop to 7 / 70.
            composeRule.onNodeWithText("City1 · 10.0 km").performScrollTo().performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("70.0 km").assertIsDisplayed()
            composeRule.onNodeWithText("7 trips").assertIsDisplayed()
            composeRule.onNode(
                hasContentDescription("70.0 km", substring = true) and hasContentDescription("7 trips", substring = true)
            ).assertExists()

            composeRule.onNodeWithText(strings.recapShareVideo).performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals("7 trips", exportedTripsLine)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `backgrounding on ON_STOP cancels capture without calling save or chooser`() {
        val prepared = threeTripPrepared()
        val captureStarted = CountDownLatch(1)
        val lifecycleOwner = FakeLifecycleOwner()
        var captureCancelled = false
        var exportSuccessCalls = 0
        val outcomes = mutableListOf<String>()

        composeRule.setContent {
            RecapVideoDialogContent(
                initialPeriod = RecapPeriod.MONTH,
                strings = strings,
                language = "en",
                imperial = false,
                reduceMotion = true,
                lifecycleOwner = lifecycleOwner,
                loadPeriod = { _, _ -> prepared },
                captureKeyframes = { _, _, _ -> null },
                exportVideo = { _, _, _, _, _, _, _, _ ->
                    captureStarted.countDown()
                    try {
                        awaitCancellation()
                    } catch (e: CancellationException) {
                        captureCancelled = true
                        throw e
                    }
                },
                onExportSuccess = { _, _, _ -> exportSuccessCalls++ },
                onExportOutcome = { _, _, result -> outcomes += result },
                onDismiss = {},
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText(strings.recapSaveVideo).performScrollTo().performClick()
        assertTrue(captureStarted.await(2, TimeUnit.SECONDS))

        composeRule.runOnIdle { lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
        composeRule.waitForIdle()

        assertTrue(captureCancelled)
        assertEquals(0, exportSuccessCalls)
        assertEquals(listOf("cancelled"), outcomes)
    }

    @Test
    fun `backgrounding on ON_STOP cancels encoding and deletes partial file`() {
        val prepared = threeTripPrepared()
        val tempDir = Files.createTempDirectory("recap-dialog-bg-enc").toFile()
        val encodingStarted = CountDownLatch(1)
        val lifecycleOwner = FakeLifecycleOwner()
        val partialFile = File(tempDir, "partial_recap.mp4")
        var saveOrChooserCalls = 0
        val outcomes = mutableListOf<String>()

        try {
            composeRule.setContent {
                RecapVideoDialogContent(
                    initialPeriod = RecapPeriod.MONTH,
                    strings = strings,
                    language = "en",
                    imperial = false,
                    reduceMotion = true,
                    lifecycleOwner = lifecycleOwner,
                    loadPeriod = { _, _ -> prepared },
                    captureKeyframes = { _, _, _ -> null },
                    exportVideo = { _, _, _, _, _, _, _, onProgress ->
                        withContext(Dispatchers.IO) { partialFile.writeBytes(byteArrayOf(1, 2, 3)) }
                        onProgress(0.4f)
                        encodingStarted.countDown()
                        try {
                            awaitCancellation()
                        } catch (e: CancellationException) {
                            partialFile.delete()
                            throw e
                        }
                    },
                    onExportSuccess = { _, _, _ -> saveOrChooserCalls++ },
                    onExportOutcome = { _, _, result -> outcomes += result },
                    onDismiss = {},
                )
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithText(strings.recapShareVideo).performScrollTo().performClick()
            assertTrue(encodingStarted.await(2, TimeUnit.SECONDS))
            assertTrue(partialFile.exists())

            composeRule.runOnIdle { lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
            composeRule.waitForIdle()

            assertFalse("Partial MP4 must be deleted on ON_STOP", partialFile.exists())
            assertEquals(0, saveOrChooserCalls)
            assertEquals(listOf("cancelled"), outcomes)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `flag off disposes dialog and cancels active export`() {
        val prepared = threeTripPrepared()
        var rxRecap by mutableStateOf(true)
        val started = CountDownLatch(1)
        var cancelled = false
        var successCalls = 0
        val tempDir = Files.createTempDirectory("recap-dialog-flagoff").toFile()

        try {
            composeRule.setContent {
                if (rxRecap) {
                    RecapVideoDialogContent(
                        initialPeriod = RecapPeriod.MONTH,
                        strings = strings,
                        language = "en",
                        imperial = false,
                        reduceMotion = true,
                        loadPeriod = { _, _ -> prepared },
                        captureKeyframes = { _, _, _ -> null },
                        exportVideo = { _, _, _, _, _, _, _, _ ->
                            started.countDown()
                            try {
                                awaitCancellation()
                            } catch (e: CancellationException) {
                                cancelled = true
                                throw e
                            }
                        },
                        onExportSuccess = { _, _, _ -> successCalls++ },
                        onDismiss = {},
                    )
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithText(strings.recapSaveVideo).performScrollTo().performClick()
            assertTrue(started.await(2, TimeUnit.SECONDS))

            composeRule.runOnIdle { rxRecap = false }
            composeRule.waitForIdle()

            assertTrue(cancelled)
            assertEquals(0, successCalls)
            composeRule.onAllNodesWithText(strings.recapVideoTitle).assertCountEquals(0)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `preview playback loops cleanly after final frame and replay button restarts from zero`() {
        // Pure cursor reaches dur, holds 0.8s, and wraps back to 0.0 instead of clamping forever.
        val dur = 12.0
        var cursor = dur
        repeat(16) { cursor = advancePreviewCursor(cursor, dtSeconds = 0.05, durationSeconds = dur) }
        assertTrue("Expected wrap after 0.8s hold, was $cursor", cursor < 0.05)

        val prepared = threeTripPrepared()
        val observedTimes = mutableListOf<Double>()
        val tempDir = Files.createTempDirectory("recap-dialog-replay").toFile()

        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                RecapVideoDialogContent(
                    initialPeriod = RecapPeriod.MONTH,
                    strings = strings,
                    language = "en",
                    imperial = false,
                    reduceMotion = false,
                    loadPeriod = { _, _ -> prepared },
                    captureKeyframes = { _, _, _ -> null },
                    exportVideo = { _, _, _, _, _, _, _, _ ->
                        delay(10)
                        File(tempDir, "out.mp4").apply { writeBytes(byteArrayOf(0x01)) }
                    },
                    onExportSuccess = { _, file, _ -> file.delete() },
                    onPreviewTimeChanged = { t -> observedTimes += t },
                    onDismiss = {},
                )
            }
            composeRule.mainClock.advanceTimeBy(100)
            composeRule.waitForIdle()

            val plan = RecapVideoPipeline.buildPlanAndTrips(
                prepared,
                prepared.items.map { it.rideId }.toSet(),
                strings,
                imperial = false,
            )!!.first
            val stepMs = 40L
            val stepsForFullLoop = (((plan.durationSeconds + 1.4) * 1000.0) / stepMs).toInt()
            repeat(stepsForFullLoop) {
                composeRule.mainClock.advanceTimeBy(stepMs)
            }
            composeRule.waitForIdle()

            val peak = observedTimes.maxOrNull() ?: 0.0
            assertTrue("Expected playback to reach plan duration ${plan.durationSeconds}, peak=$peak", peak >= plan.durationSeconds - 0.1)
            val firstPeakIndex = observedTimes.indexOfFirst { it >= plan.durationSeconds - 0.05 }
            val afterPeak = observedTimes.drop(firstPeakIndex + 1)
            assertTrue("Expected loop wrap to 0.0 after final frame: $afterPeak", afterPeak.any { it == 0.0 })
            val wrapIndex = afterPeak.indexOfFirst { it == 0.0 }
            assertTrue("Expected replay to continue advancing after wrap: ${afterPeak.drop(wrapIndex)}",
                afterPeak.drop(wrapIndex + 1).any { it > 0.1 })

            // Pause near end then click Play -> immediately jumps back to 0.0 if already at end.
            val pauseUntilEnd = (((plan.durationSeconds) * 1000.0) / stepMs).toInt()
            repeat(pauseUntilEnd) {
                composeRule.mainClock.advanceTimeBy(stepMs)
                if (observedTimes.lastOrNull() ?: 0.0 >= plan.durationSeconds - 0.01) return@repeat
            }
            if ((observedTimes.lastOrNull() ?: 0.0) >= plan.durationSeconds - 0.01) {
                composeRule.onNodeWithContentDescription(strings.recapPauseLabel).performClick()
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.onNodeWithContentDescription(strings.recapPlayLabel).performClick()
                composeRule.mainClock.advanceTimeByFrame()
                assertTrue(observedTimes.last() < 0.2)
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
