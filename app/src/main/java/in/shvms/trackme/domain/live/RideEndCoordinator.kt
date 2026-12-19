package `in`.shvms.trackme.domain.live

import kotlinx.coroutines.CancellationException

internal data class RideEndCoordinationResult(
    val saveSucceeded: Boolean,
    val saveError: Throwable? = null,
    val stopAttempted: Boolean = false,
    val stopError: Throwable? = null,
)

/**
 * Coordinates local ride finalization with Live Share teardown on ride end.
 *
 * Local persistence still runs BEFORE the network `/stop` request so normal stops finish saving
 * before waiting on the network. If draining pending writes or finalizing the ride throws a
 * non-cancellation exception (e.g. Room / SQLite or GPS-processing failure), the error is captured
 * and surfaced via [onSaveFailure], while [stopLiveShare] STILL executes for the ending session.
 * Failures inside [stopLiveShare] are likewise isolated via [onStopFailure] so post-stop cleanup
 * always runs.
 */
internal suspend fun coordinateRideEndFinalization(
    awaitPendingWrites: suspend () -> Unit,
    finalizeRide: (suspend () -> Unit)?,
    shouldStopLiveShare: () -> Boolean,
    stopLiveShare: suspend () -> Result<Unit>,
    onSaveFailure: (Throwable) -> Unit,
    onStopFailure: (Throwable) -> Unit = {},
): RideEndCoordinationResult {
    var saveError: Throwable? = null
    try {
        awaitPendingWrites()
        finalizeRide?.invoke()
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        saveError = t
        onSaveFailure(t)
    }

    var stopAttempted = false
    var stopError: Throwable? = null
    if (shouldStopLiveShare()) {
        stopAttempted = true
        try {
            val stopResult = stopLiveShare()
            stopResult.exceptionOrNull()?.let { err ->
                stopError = err
                onStopFailure(err)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            stopError = t
            onStopFailure(t)
        }
    }

    return RideEndCoordinationResult(
        saveSucceeded = saveError == null,
        saveError = saveError,
        stopAttempted = stopAttempted,
        stopError = stopError,
    )
}
