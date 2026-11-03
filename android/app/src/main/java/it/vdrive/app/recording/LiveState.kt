package it.vdrive.app.recording

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveData(
    val state: RecorderState = RecorderState.Idle,
    val speedKmh: Int? = null,
    val rpm: Int? = null,
    val coolantC: Int? = null,
    val voltageV: Double? = null,
    val gpsReady: Boolean = false,
    val adapterConnected: Boolean = false,
)

object LiveState {
    private val mutable = MutableStateFlow(LiveData())
    val data: StateFlow<LiveData> = mutable.asStateFlow()

    fun update(change: (LiveData) -> LiveData) {
        mutable.value = change(mutable.value)
    }
}
