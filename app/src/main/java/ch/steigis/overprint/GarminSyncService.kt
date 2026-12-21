package ch.steigis.overprint

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that keeps the process out of Doze while a Garmin sync runs.
 * The actual work stays in [AppViewModel]; this only holds the notification.
 */
class GarminSyncService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.garmin_sync_notification))
            .setOngoing(true)
            .setSilent(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.garmin_sync_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "garmin_sync"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "ch.steigis.overprint.STOP_SYNC_SERVICE"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context.applicationContext,
                    Intent(context.applicationContext, GarminSyncService::class.java),
                )
            }
        }

        /**
         * Stops the service once it is running. A plain stopService right after [start] can land
         * before onCreate has called startForeground, and Android then kills the app for a
         * foreground service that never started; a stop request queued behind the start cannot.
         * Call only after [start].
         */
        fun stop(context: Context) {
            val app = context.applicationContext
            runCatching {
                app.startService(Intent(app, GarminSyncService::class.java).setAction(ACTION_STOP))
            }.onFailure {
                // Not allowed to start a service now (the app is in the background): the service
                // is long running, so a plain stop is safe.
                runCatching { app.stopService(Intent(app, GarminSyncService::class.java)) }
            }
        }
    }
}
