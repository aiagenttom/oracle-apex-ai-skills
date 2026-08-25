package io.github.aiagenttom.miclive.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.aiagenttom.miclive.MainActivity
import io.github.aiagenttom.miclive.R
import io.github.aiagenttom.miclive.audio.AudioEngine
import io.github.aiagenttom.miclive.audio.EngineStatus
import io.github.aiagenttom.miclive.audio.LoopbackState
import io.github.aiagenttom.miclive.audio.RouteMode
import io.github.aiagenttom.miclive.audio.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Keeps the microphone open while the app is in the background. Android requires a
 * foreground service of type `microphone` for that, which is also what puts the
 * permanent "recording" indicator in the status bar.
 */
class AudioLoopbackService : Service() {

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private lateinit var engine: AudioEngine
    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        engine = AudioEngine(applicationContext) {
            // The engine ended on its own (error, device gone, focus lost).
            scope.launch { stopSelf() }
        }
        val store = SettingsStore.get(this)
        scope.launch {
            store.settings.drop(1).collect { settings ->
                if (engine.isRunning) engine.applySettings(settings)
            }
        }
        scope.launch {
            LoopbackState.route.collect { updateNotification() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                engine.stop()
                stopSelf()
                return START_NOT_STICKY
            }

            else -> {
                startForegroundInternal()
                engine.start(SettingsStore.get(this).settings.value)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Wait briefly so the microphone is free again before a new session can start.
        engine.stop(waitMillis = 750)
        scope.cancel()
        LoopbackState.setStatus(EngineStatus.STOPPED)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("InlinedApi") // ServiceCompat maps the type for API levels below 30.
    private fun startForegroundInternal() {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        )
        foregroundStarted = true
    }

    private fun updateNotification() {
        if (!foregroundStarted) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            // Without the permission the ongoing notification is invisible anyway; the
            // foreground service itself keeps running.
            return
        }
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AudioLoopbackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val route = LoopbackState.route.value
        val text = when {
            route == null -> "Wird gestartet …"
            route.routeMode == RouteMode.HEADSET ->
                "${route.outputName} · SCO · ${route.sampleRate / 1000} kHz"

            else -> "${route.outputName} · ${route.sampleRate / 1000} kHz · ~${route.bufferMs} ms Puffer"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setContentIntent(contentIntent)
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "miclive_live"
        const val ACTION_START = "io.github.aiagenttom.miclive.START"
        const val ACTION_STOP = "io.github.aiagenttom.miclive.STOP"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context) {
            val intent = Intent(context, AudioLoopbackService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, AudioLoopbackService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
