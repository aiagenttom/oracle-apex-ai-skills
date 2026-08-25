package io.github.aiagenttom.miclive.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class EngineStatus { STOPPED, STARTING, RUNNING }

/** Everything the UI needs to know about the currently open audio path. */
data class RouteInfo(
    val outputName: String,
    val sampleRate: Int,
    val bufferMs: Int,
    val routeMode: RouteMode
)

/**
 * Process wide, observable state of the audio loop. The engine runs inside a foreground
 * service, so the UI cannot own it - it observes this instead.
 */
object LoopbackState {

    private val _status = MutableStateFlow(EngineStatus.STOPPED)
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    /** Input level in dBFS, -90 when silent. */
    private val _inputLevelDb = MutableStateFlow(SILENCE_DB)
    val inputLevelDb: StateFlow<Float> = _inputLevelDb.asStateFlow()

    private val _clipping = MutableStateFlow(false)
    val clipping: StateFlow<Boolean> = _clipping.asStateFlow()

    private val _route = MutableStateFlow<RouteInfo?>(null)
    val route: StateFlow<RouteInfo?> = _route.asStateFlow()

    /** Last error or hint for the user, consumed by the UI via [clearMessage]. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    internal fun setStatus(status: EngineStatus) {
        _status.value = status
        if (status == EngineStatus.STOPPED) {
            _inputLevelDb.value = SILENCE_DB
            _clipping.value = false
            _route.value = null
        }
    }

    internal fun setLevel(db: Float, clipping: Boolean) {
        _inputLevelDb.value = db
        _clipping.value = clipping
    }

    internal fun setRoute(route: RouteInfo?) {
        _route.value = route
    }

    internal fun postMessage(message: String?) {
        _message.value = message
    }

    fun clearMessage() {
        _message.value = null
    }

    const val SILENCE_DB = -90f
}
