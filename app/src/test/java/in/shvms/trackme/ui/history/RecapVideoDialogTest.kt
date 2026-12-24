package `in`.shvms.trackme.ui.history

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import kotlinx.coroutines.CompletableDeferred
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
}
