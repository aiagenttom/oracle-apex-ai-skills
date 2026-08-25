package io.github.aiagenttom.miclive

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.aiagenttom.miclive.audio.LoopbackState
import io.github.aiagenttom.miclive.audio.OutputDevice
import io.github.aiagenttom.miclive.audio.SettingsStore
import io.github.aiagenttom.miclive.audio.selectableOutputs
import io.github.aiagenttom.miclive.service.AudioLoopbackService
import io.github.aiagenttom.miclive.ui.MicLiveScreen
import io.github.aiagenttom.miclive.ui.MicLiveTheme
import io.github.aiagenttom.miclive.ui.MicLiveUiState

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MicLiveTheme {
                Surface(modifier = Modifier.consumeWindowInsets(WindowInsets.systemBars)) {
                    MicLiveRoute(
                        modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars)
                    )
                }
            }
        }
    }
}

@Composable
private fun MicLiveRoute(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val status by LoopbackState.status.collectAsStateWithLifecycle()
    val level by LoopbackState.inputLevelDb.collectAsStateWithLifecycle()
    val clipping by LoopbackState.clipping.collectAsStateWithLifecycle()
    val route by LoopbackState.route.collectAsStateWithLifecycle()
    val message by LoopbackState.message.collectAsStateWithLifecycle()

    val audioManager = remember { context.getSystemService(AudioManager::class.java) }
    var outputs by remember { mutableStateOf<List<OutputDevice>>(emptyList()) }
    val refreshOutputs = { outputs = audioManager.selectableOutputs() }

    // Keep the device list in sync while the screen is on top.
    DisposableEffect(audioManager) {
        refreshOutputs()
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refreshOutputs()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refreshOutputs()
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { audioManager.unregisterAudioDeviceCallback(callback) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted[Manifest.permission.RECORD_AUDIO] == true) {
            AudioLoopbackService.start(context)
        } else {
            LoopbackState.postMessage(
                "Ohne Mikrofon-Berechtigung kann nichts übertragen werden."
            )
        }
        refreshOutputs()
    }

    MicLiveScreen(
        modifier = modifier,
        state = MicLiveUiState(
            status = status,
            settings = settings,
            levelDb = level,
            clipping = clipping,
            route = route,
            outputs = outputs,
            message = message
        ),
        onToggleLive = {
            if (status != io.github.aiagenttom.miclive.audio.EngineStatus.STOPPED) {
                AudioLoopbackService.stop(context)
            } else {
                val missing = requiredPermissions().filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }
                if (missing.isEmpty()) {
                    AudioLoopbackService.start(context)
                } else {
                    permissionLauncher.launch(missing.toTypedArray())
                }
            }
        },
        onSettingsChange = { transform -> store.update(transform) },
        onRefreshDevices = refreshOutputs,
        onDismissMessage = { LoopbackState.clearMessage() }
    )
}

private fun requiredPermissions(): List<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        add(Manifest.permission.BLUETOOTH_CONNECT)
    }
}
