package it.vdrive.app.recording

enum class RecorderState { Idle, WaitingAdapter, Ready, Recording, Reconnecting, Finishing }

enum class RecorderEvent {
    CarConnected,
    AdapterConnected,
    EngineRunning,
    LinkLost,
    AdapterUnavailable,
    EngineOffTimeout,
    StopRequested,
    Finished,
}

/** Regole dei passaggi di stato. Gli eventi non previsti lasciano lo stato invariato. */
object RecorderMachine {
    fun next(state: RecorderState, event: RecorderEvent): RecorderState = when (event) {
        RecorderEvent.CarConnected ->
            if (state == RecorderState.Idle) RecorderState.WaitingAdapter else state

        RecorderEvent.AdapterConnected -> when (state) {
            RecorderState.WaitingAdapter -> RecorderState.Ready
            RecorderState.Reconnecting -> RecorderState.Recording
            else -> state
        }

        RecorderEvent.EngineRunning ->
            if (state == RecorderState.Ready) RecorderState.Recording else state

        RecorderEvent.LinkLost -> when (state) {
            RecorderState.Recording -> RecorderState.Reconnecting
            RecorderState.Ready -> RecorderState.WaitingAdapter
            else -> state
        }

        RecorderEvent.AdapterUnavailable -> when (state) {
            RecorderState.Reconnecting -> RecorderState.Finishing
            RecorderState.WaitingAdapter -> RecorderState.Idle
            else -> state
        }

        RecorderEvent.EngineOffTimeout ->
            if (state == RecorderState.Recording) RecorderState.Finishing else state

        RecorderEvent.StopRequested -> when (state) {
            RecorderState.Recording, RecorderState.Reconnecting -> RecorderState.Finishing
            RecorderState.Finishing -> state
            else -> RecorderState.Idle
        }

        RecorderEvent.Finished -> RecorderState.Idle
    }
}
