package io.github.aiagenttom.miclive

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import io.github.aiagenttom.miclive.service.AudioLoopbackService

class MicLiveApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            AudioLoopbackService.CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
