package `in`.shvms.trackme.domain.recap

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PendingRecapRequest(
    val period: RecapPeriod,
    val source: String = SOURCE_NOTIFICATION,
) {
    companion object {
        const val SOURCE_NOTIFICATION = "notification"
        const val SOURCE_HISTORY = "history"
    }
}

class RecapOpenState {
    private val _pendingRequest = MutableStateFlow<PendingRecapRequest?>(null)
    val pendingRequest: StateFlow<PendingRecapRequest?> = _pendingRequest.asStateFlow()

    private val _pendingPeriod = MutableStateFlow<RecapPeriod?>(null)
    val pendingPeriod: StateFlow<RecapPeriod?> = _pendingPeriod.asStateFlow()

    fun request(period: RecapPeriod, source: String = PendingRecapRequest.SOURCE_NOTIFICATION) {
        _pendingRequest.value = PendingRecapRequest(period = period, source = source)
        _pendingPeriod.value = period
    }

    fun consume(): PendingRecapRequest? {
        val value = _pendingRequest.value
        _pendingRequest.value = null
        _pendingPeriod.value = null
        return value
    }
}
