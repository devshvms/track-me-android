package `in`.shvms.trackme.data.remote

import androidx.work.ListenableWorker
import `in`.shvms.trackme.utils.logger.ErrorLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FirestoreSyncSafetyTest {

    private class RecordingErrorLogger : ErrorLogger {
        val messages = mutableListOf<String>()
        val exceptions = mutableListOf<Throwable>()
        override fun init() {}
        override fun setUserId(userId: String?) {}
        override fun setCustomKey(key: String, value: String) {}
        override fun recordException(throwable: Throwable) {
            exceptions.add(throwable)
        }
        override fun log(message: String) {
            messages.add(message)
        }
    }

    @Test
    fun launchSyncTaskSwallowsFailuresInsteadOfCrashing() = runTest {
        // v1.5.11 P0: "Not signed in" thrown out of a bare syncScope.launch killed
        // the process. If launchSyncTask stops swallowing, the exception propagates
        // to the test scope and this test fails.
        val logger = RecordingErrorLogger()

        launchSyncTask(logger, "uploadRide") {
            throw IllegalStateException("Not signed in")
        }.join()

        assertTrue(logger.messages.any { it.contains("uploadRide") && it.contains("Not signed in") })
    }

    @Test
    fun launchSyncTaskRunsTheTaskAndLogsNothingOnSuccess() = runTest {
        val logger = RecordingErrorLogger()
        var ran = false

        launchSyncTask(logger, "uploadRide") { ran = true }.join()

        assertTrue(ran)
        assertEquals(emptyList<String>(), logger.messages)
    }

    @Test
    fun launchSyncTaskDoesNotTreatCancellationAsFailure() = runTest {
        val logger = RecordingErrorLogger()

        val job = launchSyncTask(logger, "uploadRide") { awaitCancellation() }
        testScheduler.runCurrent()
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertEquals(emptyList<String>(), logger.messages)
    }

    @Test
    fun uploadRidesWithIsolationContinuesPastSingleFailingRide() = runTest {
        val attempted = mutableListOf<Long>()
        val outcome = uploadRidesWithIsolation(listOf(10L, 11L, 12L)) { rideId ->
            attempted += rideId
            if (rideId == 10L) throw IllegalStateException("Upload failed for ride 10")
            true
        }

        assertEquals(listOf(10L, 11L, 12L), attempted)
        assertEquals(2, outcome.uploadedCount)
        assertEquals(1, outcome.failedCount)
        assertEquals("Upload failed for ride 10", outcome.firstFailureMessage)
    }

    @Test(expected = CancellationException::class)
    fun uploadRidesWithIsolationRethrowsCancellation() = runTest {
        uploadRidesWithIsolation(listOf(10L)) {
            throw CancellationException("worker cancelled")
        }
    }

    @Test
    fun periodicSyncThrottleEnforcesCooldownUntilExpiredOrSucceeded() {
        var nowMs = 1_000_000L
        val throttle = PeriodicSyncThrottle(minFailureCooldownMs = 60_000L, clockMs = { nowMs })

        assertFalse(throttle.shouldSkipDueToCooldown())

        throttle.recordFailure()
        assertTrue(throttle.shouldSkipDueToCooldown())

        nowMs += 59_999L
        assertTrue(throttle.shouldSkipDueToCooldown())

        nowMs += 1L
        assertFalse(throttle.shouldSkipDueToCooldown())

        throttle.recordFailure()
        assertTrue(throttle.shouldSkipDueToCooldown())
        throttle.recordSuccess()
        assertFalse(throttle.shouldSkipDueToCooldown())
    }

    @Test
    fun resolveSyncWorkerResultBoundsRetriesAfterMaxAttempts() {
        assertEquals(
            ListenableWorker.Result.success(),
            resolveSyncWorkerResult(SyncResult.Success(1, 0), runAttemptCount = 5),
        )
        assertEquals(
            ListenableWorker.Result.retry(),
            resolveSyncWorkerResult(SyncResult.Error("transient"), runAttemptCount = 2),
        )
        assertEquals(
            ListenableWorker.Result.failure(),
            resolveSyncWorkerResult(SyncResult.Error("poison"), runAttemptCount = MAX_RETRY_ATTEMPTS),
        )
    }

    @Test
    fun firestoreSyncManagerNeverLoadsAllRidesWithPointsIntoHeap() {
        var dir: File? = File("").absoluteFile
        var sourceFile: File? = null
        val rel = "app/src/main/java/in/shvms/trackme/data/remote/FirestoreSyncManager.kt"
        while (dir != null && sourceFile == null) {
            sourceFile = File(dir, rel).takeIf(File::exists)
                ?: File(dir, rel.removePrefix("app/")).takeIf(File::exists)
            dir = dir.parentFile
        }
        val source = requireNotNull(sourceFile) { "FirestoreSyncManager.kt not found" }.readText()
        assertFalse(
            "FirestoreSyncManager must use lightweight ID projections instead of getAllRidesWithPoints()",
            source.contains("getAllRidesWithPoints("),
        )
    }
}
