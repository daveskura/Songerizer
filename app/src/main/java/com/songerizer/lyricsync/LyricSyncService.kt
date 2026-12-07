package com.songerizer.lyricsync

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
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.songerizer.MainActivity
import com.songerizer.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps on-device lyric sync running with the screen off. Without it, once the screen sleeps
 * Android dozes the device and freezes the app mid-song (seen on a Galaxy A15: a sync sat at 0%
 * CPU until the screen came back on). A foreground service plus a CPU wake lock is what's allowed
 * to keep working through that; its notification shows which song is syncing and how far along.
 *
 * Started by LyricSyncJobs when its worker starts; stops itself once the worker goes idle.
 * The work itself stays in LyricSyncJobs -- this only holds the device awake and reports.
 */
class LyricSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification(LyricSyncJobs.status.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "songerizer:lyric-sync")
                .apply { acquire(WAKE_LOCK_TIMEOUT_MS) } // a backstop; released as soon as the queue is done
            scope.launch {
                LyricSyncJobs.status.collect { status ->
                    if (!status.running) {
                        stopSelf()
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(status))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        super.onDestroy()
    }

    private fun buildNotification(status: LyricSyncStatus): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Lyric sync", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = status.songTitle?.let { "Syncing lyrics: $it" } ?: "Syncing lyrics"
        val text = (status.step ?: "starting") + if (status.queued > 0) " · ${status.queued} more queued" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "lyric_sync"
        private const val NOTIFICATION_ID = 2
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L

        /**
         * Starts the service if Android allows it from here. It may not (e.g. a sync requested
         * through the web server while the app is in the background on newer Android) -- the
         * sync still runs then, it just won't survive the screen sleeping.
         */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, LyricSyncService::class.java))
            } catch (e: Exception) {
                Log.w("LyricSync", "couldn't start the foreground service; syncing without it", e)
            }
        }
    }
}
