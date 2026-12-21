package `in`.shvms.trackme.ui.history

import kotlinx.coroutines.Dispatchers
import `in`.shvms.trackme.data.local.joinDetail
import `in`.shvms.trackme.data.local.joinMembership
import `in`.shvms.trackme.data.local.validGroups
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.shvms.trackme.analytics.AnalyticsManager
import `in`.shvms.trackme.data.local.AppDatabase
import `in`.shvms.trackme.domain.sync.RideDeletion
import `in`.shvms.trackme.data.local.entity.RideWithPoints
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.withLock

/** Load lifecycle for a single ride detail — separates a slow load from a missing ride. */
enum class RideLoadState { LOADING, LOADED, NOT_FOUND }

class RideDetailViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as `in`.shvms.trackme.TrackMeApp
    private val db = app.database
    private val rideDao = db.rideDao()
    private val errorLogger = app.errorLogger

    private val _rideWithPoints = MutableStateFlow<RideWithPoints?>(null)
    val rideWithPoints: StateFlow<RideWithPoints?> = _rideWithPoints.asStateFlow()

    // Distinguishes "still loading" from "loaded, but the ride no longer exists" — otherwise a
    // deleted ride (e.g. a synced ride cleared on sign-out) is indistinguishable from a slow
    // load and the detail screen spins forever.
    private val _loadState = MutableStateFlow(RideLoadState.LOADING)
    val loadState: StateFlow<RideLoadState> = _loadState.asStateFlow()

    fun loadRide(rideId: Long) {
        viewModelScope.launch {
            if (rideId < 0) {
                db.joinMembership(app.featureFlagsManager).collectLatest { members ->
                    val loaded = if (members.validGroups().values.any { -it.first() == rideId }) {
                        withContext(Dispatchers.IO) { db.joinDetail(rideId) }
                    } else null
                    _rideWithPoints.value = loaded
                    _loadState.value = if (loaded == null) RideLoadState.NOT_FOUND else RideLoadState.LOADED
                }
                return@launch
            }
            val loaded = rideDao.getRideWithPointsById(rideId)
            _rideWithPoints.value = loaded
            _loadState.value = if (loaded != null) RideLoadState.LOADED else RideLoadState.NOT_FOUND
        }
    }

    private val actionMutex = kotlinx.coroutines.sync.Mutex()

    /**
     * SCOPE_1.8.9 §7 — caches resolved place names on the ride row and on the ride this screen holds,
     * so the templates redraw with them and the lookup never runs again for this ride.
     */
    fun savePlaceLabels(rideId: Long, start: String?, end: String?) {
        viewModelScope.launch(Dispatchers.IO) {
            rideDao.setPlaceLabels(rideId, start, end)
            val current = _rideWithPoints.value
            if (current?.ride?.id == rideId) {
                _rideWithPoints.value = current.copy(ride = current.ride.copy(placeLabelStart = start, placeLabelEnd = end))
            }
        }
    }

    fun updateTitle(rideId: Long, newTitle: String) {
        viewModelScope.launch {
            actionMutex.withLock {
                try {
                    val rideWithPoints = rideDao.getRideWithPointsById(rideId)
                    if (rideWithPoints != null) {
                        val updatedRide = rideWithPoints.ride.copy(title = newTitle, isSynced = false)
                        rideDao.updateRide(updatedRide)
                        _rideWithPoints.value = rideWithPoints.copy(ride = updatedRide)
                        
                        // Trigger sync
                        app.firestoreSyncManager.uploadRide(rideId)
                    }
                } catch (e: Exception) {
                    errorLogger.log("Failed to update title for ride $rideId")
                    errorLogger.recordException(e)
                    _uiEvent.emit(UiEvent.ShowError("Failed to update title: ${e.localizedMessage}"))
                }
            }
        }
    }

    private val _uiEvent = MutableSharedFlow<UiEvent>()
    val uiEvent: SharedFlow<UiEvent> = _uiEvent

    fun deleteRide(rideId: Long) {
        viewModelScope.launch {
            actionMutex.withLock {
                try {
                    val ride = rideDao.getRideWithPointsById(rideId)?.ride
                    if (ride != null && (ride.endTime == null || ride.endTime <= 0L || `in`.shvms.trackme.service.TrackingService.activeRideId == rideId)) {
                        _uiEvent.emit(UiEvent.ShowError("Cannot delete an ongoing ride."))
                        return@withLock
                    }

                    val cloudDocumentId = ride?.let {
                        cloudDocumentIdForDelete(
                            rideId = it.id,
                            firestoreId = it.firestoreId,
                            isSynced = it.isSynced
                        )
                    }

                    // SCOPE_1.7.3 §0 contract 5: pendingDelete locally → cloud batch → local
                    // delete. The flag is what stops a crash between the two resurrecting the ride
                    // from whichever side survived.
                    if (cloudDocumentId == null) {
                        rideDao.deletePointsForRide(rideId)
                        rideDao.deleteRide(rideId)
                        _uiEvent.emit(UiEvent.NavigateBack)
                        return@withLock
                    }

                    rideDao.setPendingDelete(rideId, true)
                    val outcome = app.firestoreSyncManager.deleteRide(cloudDocumentId)
                    if (RideDeletion.mustRestoreLocally(outcome)) {
                        rideDao.setPendingDelete(rideId, false)
                        AnalyticsManager.trackRideDeleteFailed(
                            cause = (outcome as RideDeletion.Outcome.Rejected).cause.bucket,
                            bulk = false,
                        )
                        // Cloud-first deletion prevents this ride from being downloaded again at
                        // the next sign-in. Leave the local copy visible so the user can retry.
                        _uiEvent.emit(UiEvent.DeleteRejected)
                        return@withLock
                    }

                    rideDao.deletePointsForRide(rideId)
                    rideDao.deleteRide(rideId)
                    // §0 contract 6: queued-offline is not an error, and not silent either. The
                    // row is gone locally; saying nothing would imply the cloud copy already is.
                    if (outcome is RideDeletion.Outcome.Queued) {
                        _uiEvent.emit(UiEvent.DeleteQueuedOffline)
                    }
                    _uiEvent.emit(UiEvent.NavigateBack)
                } catch (e: Exception) {
                    errorLogger.log("Failed to delete ride $rideId")
                    errorLogger.recordException(e)
                    _uiEvent.emit(UiEvent.ShowError("Failed to delete: ${e.localizedMessage}"))
                }
            }
        }
    }
    
    sealed class UiEvent {
        object NavigateBack : UiEvent()
        data class ShowError(val message: String) : UiEvent()

        /**
         * SCOPE_1.7.3 §0 contract 6. Emitted as *facts*, not strings: this ViewModel holds no
         * Context, so it says what happened and RideDetailScreen — which has LocalAppStrings —
         * decides how to say it. Same split as HomeViewModel's UiEvent.
         */
        object DeleteRejected : UiEvent()
        object DeleteQueuedOffline : UiEvent()
    }
}
