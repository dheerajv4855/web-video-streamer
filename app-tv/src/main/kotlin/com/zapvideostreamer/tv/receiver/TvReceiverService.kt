package com.zapvideostreamer.tv.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.zapvideostreamer.tv.MainActivity
import com.zapvideostreamer.tv.R

private fun ignoreErrors(block: () -> Unit) {
    val result = runCatching(block)
    if (result.isFailure) return
}

class TvReceiverService : Service() {
    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
        val text = title ?: getString(R.string.tv_ready_notification_text)
        startInForeground(text)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun startInForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.tv_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    companion object {
        private const val CHANNEL_ID = "wvc_tv_receiver"
        private const val NOTIFICATION_ID = 4301
        private const val EXTRA_TITLE = "title"

        fun start(context: Context) {
            val intent = Intent(context, TvReceiverService::class.java)
            ignoreErrors { ContextCompat.startForegroundService(context, intent) }
        }

        fun update(
            context: Context,
            text: String,
        ) {
            val intent = Intent(context, TvReceiverService::class.java).putExtra(EXTRA_TITLE, text)
            val started = runCatching { context.startService(intent) }
            if (started.isFailure) {
                ignoreErrors { ContextCompat.startForegroundService(context, intent) }
            }
        }

        fun stop(context: Context) {
            ignoreErrors { context.stopService(Intent(context, TvReceiverService::class.java)) }
        }
    }
}
