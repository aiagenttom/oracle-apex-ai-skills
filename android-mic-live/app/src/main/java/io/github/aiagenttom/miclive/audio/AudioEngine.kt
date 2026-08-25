package io.github.aiagenttom.miclive.audio

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Captures the microphone and writes the samples straight back out to the selected audio
 * output. Everything runs on one dedicated audio thread; the public methods only flip
 * volatile flags, so they are safe to call from the main thread.
 */
class AudioEngine(
    private val context: Context,
    /** Invoked on the audio thread once the session has fully ended. */
    private val onStopped: () -> Unit
) {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var settings = LoopbackSettings()
    @Volatile private var running = false
    @Volatile private var restartRequested = false
    @Volatile private var gain = 1.0f
    @Volatile private var muted = false
    @Volatile private var record: AudioRecord? = null

    private var track: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var focusRequest: AudioFocusRequest? = null
    @Volatile private var thread: Thread? = null
    private var previousAudioMode = AudioManager.MODE_NORMAL

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                // The output device vanished. Keep going would mean blasting the microphone
                // through the phone speaker right next to it - instant feedback loop.
                stopWithMessage("Ausgabegerät getrennt – Übertragung gestoppt.")
            }
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) {
            if (!running || !settings.requireBluetooth) return
            if (audioManager.bluetoothOutputs().isEmpty()) {
                stopWithMessage("Bluetooth-Verbindung verloren – Übertragung gestoppt.")
            }
        }
    }

    val isRunning: Boolean get() = running

    fun start(newSettings: LoopbackSettings) {
        if (running) {
            applySettings(newSettings)
            return
        }
        settings = newSettings
        gain = newSettings.gain
        muted = newSettings.muted
        running = true
        restartRequested = false
        LoopbackState.postMessage(null)
        LoopbackState.setStatus(EngineStatus.STARTING)
        thread = Thread({ runSession() }, "MicLive-Audio").also { it.start() }
    }

    /**
     * Gain and mute take effect immediately; everything else needs the streams reopened,
     * which the audio thread does on its own.
     */
    fun applySettings(newSettings: LoopbackSettings) {
        val previous = settings
        settings = newSettings
        gain = newSettings.gain
        muted = newSettings.muted
        if (running && !previous.onlyLiveControlsDifferFrom(newSettings)) {
            restartRequested = true
            record?.stop()
        }
    }

    /**
     * @param waitMillis how long to block until the audio thread has released the microphone.
     * Pass a value when the next thing that happens may reopen the device.
     */
    fun stop(waitMillis: Long = 0L) {
        if (!running) return
        running = false
        // Unblocks the pending read() so the audio thread can wind down immediately.
        runCatching { record?.stop() }
        if (waitMillis > 0) runCatching { thread?.join(waitMillis) }
    }

    private fun stopWithMessage(message: String) {
        LoopbackState.postMessage(message)
        stop()
    }

    // --- audio thread ------------------------------------------------------------------

    private fun runSession() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        registerSystemCallbacks()
        try {
            while (running) {
                restartRequested = false
                val session = try {
                    openStreams(settings)
                } catch (error: Exception) {
                    LoopbackState.postMessage(error.message ?: "Audio konnte nicht gestartet werden.")
                    break
                }
                LoopbackState.setRoute(session)
                LoopbackState.setStatus(EngineStatus.RUNNING)
                val keepGoing = pump()
                closeStreams()
                if (!keepGoing) break
            }
        } finally {
            closeStreams()
            unregisterSystemCallbacks()
            running = false
            LoopbackState.setStatus(EngineStatus.STOPPED)
            onStopped()
        }
    }

    /** @return true when the loop should restart with new settings, false when it should end. */
    private fun pump(): Boolean {
        val input = record ?: return false
        val output = track ?: return false
        val buffer = ShortArray(chunkShorts)
        var lastLevelPost = 0L
        var sumSquares = 0.0
        var samplesSincePost = 0L
        var clippedSincePost = false

        while (running && !restartRequested) {
            val read = input.read(buffer, 0, buffer.size)
            if (read < 0) {
                if (running && !restartRequested) {
                    LoopbackState.postMessage("Mikrofon-Fehler ($read) – Übertragung gestoppt.")
                    return false
                }
                break
            }
            if (read == 0) continue

            val currentGain = gain
            val silent = muted
            for (i in 0 until read) {
                val raw = buffer[i].toInt()
                sumSquares += raw.toDouble() * raw.toDouble()
                if (silent) {
                    buffer[i] = 0
                } else {
                    var amplified = (raw * currentGain).toInt()
                    if (amplified > Short.MAX_VALUE) {
                        amplified = Short.MAX_VALUE.toInt()
                        clippedSincePost = true
                    } else if (amplified < Short.MIN_VALUE) {
                        amplified = Short.MIN_VALUE.toInt()
                        clippedSincePost = true
                    }
                    buffer[i] = amplified.toShort()
                }
            }
            samplesSincePost += read

            var written = 0
            while (written < read) {
                val result = output.write(buffer, written, read - written)
                if (result < 0) {
                    if (running && !restartRequested) {
                        LoopbackState.postMessage("Wiedergabe-Fehler ($result) – Übertragung gestoppt.")
                        return false
                    }
                    break
                }
                written += result
            }

            val now = SystemClock.elapsedRealtime()
            if (now - lastLevelPost >= LEVEL_INTERVAL_MS && samplesSincePost > 0) {
                val rms = sqrt(sumSquares / samplesSincePost)
                LoopbackState.setLevel(toDbfs(rms), clippedSincePost)
                lastLevelPost = now
                sumSquares = 0.0
                samplesSincePost = 0
                clippedSincePost = false
            }
        }
        return restartRequested && running
    }

    // --- stream setup ------------------------------------------------------------------

    private var chunkShorts = 1024

    private fun openStreams(config: LoopbackSettings): RouteInfo {
        check(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        ) { "Keine Mikrofon-Berechtigung." }

        val bluetoothOutputs = audioManager.bluetoothOutputs()
        if (config.requireBluetooth && bluetoothOutputs.isEmpty()) {
            error("Kein Bluetooth-Gerät verbunden. Verbinde den Lautsprecher oder schalte die Bluetooth-Pflicht aus.")
        }

        if (config.routeMode == RouteMode.HEADSET) {
            check(enableCommunicationRoute()) {
                "Kein Bluetooth-Headset für den SCO-Modus gefunden. Reine Lautsprecher unterstützen nur den A2DP-Modus."
            }
        }

        val source = when {
            config.routeMode == RouteMode.HEADSET -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            config.echoCanceler || config.noiseSuppressor || config.autoGainControl ->
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            else -> MediaRecorder.AudioSource.MIC
        }
        val rates = if (config.routeMode == RouteMode.HEADSET) SCO_RATES else MEDIA_RATES
        val sampleRate = rates.firstOrNull { supportsRate(it) }
            ?: error("Keine unterstützte Abtastrate gefunden.")

        val minInputBytes = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, ENCODING)
        val minOutputBytes = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, ENCODING)
        val multiplier = config.latency.bufferMultiplier
        chunkShorts = (minInputBytes / 2).coerceAtLeast(256)

        val usage = if (config.routeMode == RouteMode.HEADSET) {
            AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
            AudioAttributes.USAGE_MEDIA
        }
        val playbackAttributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val newTrack = AudioTrack.Builder()
            .setAudioAttributes(playbackAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(ENCODING)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minOutputBytes * multiplier)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(
                if (config.latency == LatencyPreset.LOW) {
                    AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
                } else {
                    AudioTrack.PERFORMANCE_MODE_NONE
                }
            )
            .build()
        track = newTrack
        check(newTrack.state == AudioTrack.STATE_INITIALIZED) { "Wiedergabe konnte nicht geöffnet werden." }

        val preferred = config.preferredDeviceId.takeIf { it != 0 }?.let { audioManager.findOutput(it) }
        if (preferred != null) newTrack.preferredDevice = preferred

        val newRecord = AudioRecord.Builder()
            .setAudioSource(source)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(ENCODING)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minInputBytes * multiplier)
            .build()
        record = newRecord
        check(newRecord.state == AudioRecord.STATE_INITIALIZED) { "Mikrofon konnte nicht geöffnet werden." }

        attachEffects(newRecord.audioSessionId, config)
        if (config.routeMode == RouteMode.MEDIA) requestAudioFocus(playbackAttributes)

        newTrack.play()
        newRecord.startRecording()
        check(newRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            "Mikrofon wird von einer anderen App belegt."
        }

        val outputFrames = minOutputBytes * multiplier / 2
        return RouteInfo(
            outputName = describeActiveOutput(preferred),
            sampleRate = sampleRate,
            bufferMs = (outputFrames * 1000L / sampleRate).toInt(),
            routeMode = config.routeMode
        )
    }

    private fun closeStreams() {
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { automaticGainControl?.release() }
        automaticGainControl = null
        abandonAudioFocus()
        disableCommunicationRoute()
        LoopbackState.setRoute(null)
    }

    private fun attachEffects(sessionId: Int, config: LoopbackSettings) {
        if (config.echoCanceler && AcousticEchoCanceler.isAvailable()) {
            echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
        }
        if (config.noiseSuppressor && NoiseSuppressor.isAvailable()) {
            noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
        }
        if (config.autoGainControl && AutomaticGainControl.isAvailable()) {
            automaticGainControl = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
        }
    }

    private fun supportsRate(rate: Int): Boolean {
        val input = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, ENCODING)
        val output = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, ENCODING)
        return input > 0 && output > 0
    }

    private fun describeActiveOutput(preferred: AudioDeviceInfo?): String {
        val fromPreference = preferred?.id?.let { id ->
            audioManager.selectableOutputs().firstOrNull { it.id == id }?.name
        }
        if (fromPreference != null) return fromPreference
        val bluetooth = audioManager.bluetoothOutputs().firstOrNull()
        return bluetooth?.name ?: "Systemausgabe"
    }

    // --- routing and focus -------------------------------------------------------------

    private fun requestAudioFocus(attributes: AudioAttributes) {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener({ change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    stopWithMessage("Audio-Fokus verloren – Übertragung gestoppt.")
                }
            }, mainHandler)
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    /** Switches the phone to the Bluetooth SCO/HFP link. @return true when it came up. */
    private fun enableCommunicationRoute(): Boolean {
        previousAudioMode = audioManager.mode
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val device = audioManager.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
                ?: return false
            return audioManager.setCommunicationDevice(device)
        }
        if (audioManager.findScoOutput() == null && !audioManager.isBluetoothScoAvailableOffCall) return false
        @Suppress("DEPRECATION")
        audioManager.startBluetoothSco()
        @Suppress("DEPRECATION")
        audioManager.isBluetoothScoOn = true
        val deadline = SystemClock.elapsedRealtime() + SCO_CONNECT_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            @Suppress("DEPRECATION")
            if (audioManager.isBluetoothScoOn) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun disableCommunicationRoute() {
        if (audioManager.mode != AudioManager.MODE_IN_COMMUNICATION) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoOn = false
            @Suppress("DEPRECATION")
            audioManager.stopBluetoothSco()
        }
        audioManager.mode = previousAudioMode
    }

    private fun registerSystemCallbacks() {
        ContextCompat.registerReceiver(
            context,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
    }

    private fun unregisterSystemCallbacks() {
        runCatching { context.unregisterReceiver(noisyReceiver) }
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    }

    private fun toDbfs(rms: Double): Float {
        if (rms <= 1.0) return LoopbackState.SILENCE_DB
        return (20.0 * log10(rms / Short.MAX_VALUE.toDouble())).toFloat()
            .coerceIn(LoopbackState.SILENCE_DB, 0f)
    }

    private companion object {
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val LEVEL_INTERVAL_MS = 60L
        const val SCO_CONNECT_TIMEOUT_MS = 4000L
        val MEDIA_RATES = intArrayOf(48000, 44100, 32000, 16000)
        val SCO_RATES = intArrayOf(16000, 8000)
    }
}
