package `in`.shvms.trackme.ui.live

import android.content.ComponentName
import `in`.shvms.trackme.data.remote.LiveRideManager
import `in`.shvms.trackme.data.remote.formatLiveRideErrorMessage
import `in`.shvms.trackme.domain.live.LiveRideActivity
import `in`.shvms.trackme.domain.live.LiveRideDeepLink
import `in`.shvms.trackme.domain.live.LiveRideLeaveReason
import `in`.shvms.trackme.domain.model.RidePersona
import `in`.shvms.trackme.service.TrackingState
import `in`.shvms.trackme.ui.localization.AppStrings

/**
 * Coordinates joining a paired Live ride invite safely:
 * - Requires precise location permission BEFORE reserving a roster seat or starting group sync.
 * - Releases the joined seat immediately if launching the recorder service fails or returns null.
 */
internal object LiveRideJoinCoordinator {
    sealed interface Outcome {
        data object JoinedAndStarted : Outcome
        data class PermissionRequired(val message: String) : Outcome
        data class Failed(val message: String) : Outcome
    }

    suspend fun joinAndStartRecorder(
        hasFineLocation: Boolean,
        hasCoarseLocation: Boolean,
        invite: LiveRideDeepLink,
        activity: LiveRideActivity,
        watchersCount: Int?,
        displayName: String?,
        photoUrl: String?,
        strings: AppStrings,
        liveRideManager: LiveRideManager,
        currentTrackingState: () -> TrackingState,
        onSelectPersona: (RidePersona) -> Unit,
        startRecorderService: () -> ComponentName?,
    ): Outcome {
        if (!hasFineLocation) {
            return Outcome.PermissionRequired(
                if (hasCoarseLocation) strings.preciseLocationNeededTitle else strings.locationPermissionRequired,
            )
        }
        val result = liveRideManager.joinFromInvite(
            invite = invite,
            activity = activity,
            displayName = displayName,
            photoUrl = photoUrl,
            watchersCount = watchersCount,
        )
        if (result.isFailure) {
            return Outcome.Failed(
                formatLiveRideErrorMessage(
                    error = result.exceptionOrNull(),
                    fallback = strings.liveRideJoinFailed,
                    strings = strings,
                ),
            )
        }
        if (currentTrackingState() == TrackingState.IDLE) {
            onSelectPersona(activity.toRidePersona())
            val startedComponent = runCatching { startRecorderService() }.getOrNull()
            if (startedComponent == null) {
                liveRideManager.stopOrLeave(reason = LiveRideLeaveReason.RIDER_STOPPED)
                return Outcome.Failed(strings.liveRideJoinFailed)
            }
        }
        return Outcome.JoinedAndStarted
    }
}
