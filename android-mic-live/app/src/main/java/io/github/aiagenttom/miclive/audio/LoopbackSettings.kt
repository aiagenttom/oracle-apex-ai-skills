package io.github.aiagenttom.miclive.audio

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How the captured audio is routed to the speaker.
 *
 * [MEDIA] plays through the normal media path. A connected Bluetooth speaker receives the
 * signal over A2DP: good quality, but 150-250 ms of codec/transport latency.
 *
 * [HEADSET] switches the phone into communication mode and uses the Bluetooth SCO/HFP link.
 * Latency is far lower, audio is narrow band mono and only Bluetooth *headsets* (devices with
 * a microphone profile) support it - most passive speakers do not.
 */
enum class RouteMode { MEDIA, HEADSET }

/** Buffer sizing trade-off: smaller buffers mean less delay but more drop-out risk. */
enum class LatencyPreset(val bufferMultiplier: Int) {
    LOW(1),
    BALANCED(2),
    STABLE(4)
}

data class LoopbackSettings(
    val routeMode: RouteMode = RouteMode.MEDIA,
    val gain: Float = 1.0f,
    val muted: Boolean = false,
    val latency: LatencyPreset = LatencyPreset.BALANCED,
    val echoCanceler: Boolean = false,
    val noiseSuppressor: Boolean = true,
    val autoGainControl: Boolean = false,
    /** Refuse to start (and stop automatically) when no Bluetooth output is connected. */
    val requireBluetooth: Boolean = true,
    /** [android.media.AudioDeviceInfo.getId] of the preferred output, or 0 for "let Android decide". */
    val preferredDeviceId: Int = 0
) {
    /** True when the change can be applied without reopening the audio streams. */
    fun onlyLiveControlsDifferFrom(other: LoopbackSettings): Boolean =
        copy(gain = other.gain, muted = other.muted) == other
}

/** Single process wide store for the user's settings, backed by [SharedPreferences]. */
class SettingsStore private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("miclive_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<LoopbackSettings> = _settings.asStateFlow()

    fun update(transform: (LoopbackSettings) -> LoopbackSettings) {
        val updated = transform(_settings.value)
        write(updated)
        _settings.value = updated
    }

    private fun read(): LoopbackSettings {
        val defaults = LoopbackSettings()
        return LoopbackSettings(
            routeMode = enumValueOrDefault(prefs.getString(KEY_ROUTE, null), defaults.routeMode),
            gain = prefs.getFloat(KEY_GAIN, defaults.gain),
            muted = prefs.getBoolean(KEY_MUTED, defaults.muted),
            latency = enumValueOrDefault(prefs.getString(KEY_LATENCY, null), defaults.latency),
            echoCanceler = prefs.getBoolean(KEY_AEC, defaults.echoCanceler),
            noiseSuppressor = prefs.getBoolean(KEY_NS, defaults.noiseSuppressor),
            autoGainControl = prefs.getBoolean(KEY_AGC, defaults.autoGainControl),
            requireBluetooth = prefs.getBoolean(KEY_REQUIRE_BT, defaults.requireBluetooth),
            preferredDeviceId = prefs.getInt(KEY_DEVICE, defaults.preferredDeviceId)
        )
    }

    private fun write(value: LoopbackSettings) {
        prefs.edit()
            .putString(KEY_ROUTE, value.routeMode.name)
            .putFloat(KEY_GAIN, value.gain)
            .putBoolean(KEY_MUTED, value.muted)
            .putString(KEY_LATENCY, value.latency.name)
            .putBoolean(KEY_AEC, value.echoCanceler)
            .putBoolean(KEY_NS, value.noiseSuppressor)
            .putBoolean(KEY_AGC, value.autoGainControl)
            .putBoolean(KEY_REQUIRE_BT, value.requireBluetooth)
            .putInt(KEY_DEVICE, value.preferredDeviceId)
            .apply()
    }

    private inline fun <reified T : Enum<T>> enumValueOrDefault(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    companion object {
        private const val KEY_ROUTE = "route_mode"
        private const val KEY_GAIN = "gain"
        private const val KEY_MUTED = "muted"
        private const val KEY_LATENCY = "latency"
        private const val KEY_AEC = "aec"
        private const val KEY_NS = "ns"
        private const val KEY_AGC = "agc"
        private const val KEY_REQUIRE_BT = "require_bluetooth"
        private const val KEY_DEVICE = "preferred_device"

        @Volatile
        private var instance: SettingsStore? = null

        fun get(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context).also { instance = it }
            }
    }
}
