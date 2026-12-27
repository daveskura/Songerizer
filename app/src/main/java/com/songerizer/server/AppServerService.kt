package com.songerizer.server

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
import com.songerizer.MainActivity
import com.songerizer.R
import com.songerizer.data.local.AppSettings
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.data.repository.PlaylistRepository
import com.songerizer.data.repository.SavedFrequencyRepository
import com.songerizer.data.repository.SongRepository
import com.songerizer.ml.MiniLmEmbedder
import java.net.NetworkInterface

/**
 * Foreground service hosting [SongerizerServer] so the web UI keeps working while the app is
 * backgrounded or the screen is locked -- a plain holder object (like the old AdminServerHolder)
 * would get killed the moment Android reclaims the process, which would defeat the point of
 * using a phone/tablet as the host.
 *
 * Owns its own repositories/database connection rather than reusing MainActivity's, so it keeps
 * working independent of whether the Activity is alive. That does mean the on-device MiniLM
 * embedder can end up loaded twice (once for the Activity's Einstein screen, once here) if both
 * are used in the same session -- an acceptable simplification for now given the model is only
 * ~23MB.
 */
class AppServerService : Service() {

    private var server: SongerizerServer? = null
    private val miniLmEmbedder by lazy { MiniLmEmbedder.load(applicationContext) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppSettings.init(applicationContext)
        val usbOnly = intent?.getBooleanExtra(EXTRA_USB_ONLY, false) ?: false
        // Before anything that can fail: Android kills the app if a foreground service stops
        // without having called startForeground().
        showNotification()
        if (server?.isAlive != true) {
            val localDatabase = LocalDatabase(applicationContext)
            val songRepository = SongRepository(localDatabase)
            com.songerizer.lyricsync.LyricSyncJobs.init(applicationContext, songRepository)
            val playlistRepository = PlaylistRepository(localDatabase)
            val einsteinRepository = EinsteinRepository(localDatabase)
            val savedFrequencyRepository = SavedFrequencyRepository(localDatabase)
            val newServer = SongerizerServer(
                context = applicationContext,
                localDatabase = localDatabase,
                songRepository = songRepository,
                playlistRepository = playlistRepository,
                einsteinRepository = einsteinRepository,
                savedFrequencyRepository = savedFrequencyRepository,
                miniLmEmbedder = { miniLmEmbedder },
                bindAddress = if (usbOnly) "127.0.0.1" else "0.0.0.0"
            )
            try {
                newServer.start()
                server = newServer
                AppServerState.usbOnly = usbOnly
                AppServerState.addresses =
                    if (usbOnly) listOf("http://localhost:${SongerizerServer.PORT}  (after: adb forward tcp:${SongerizerServer.PORT} tcp:${SongerizerServer.PORT})")
                    else collectAddresses()
                AppServerState.isAlive = true
                AppServerState.lastError = null
            } catch (e: Exception) {
                AppServerState.isAlive = false
                AppServerState.lastError = e.message
                stopSelf()
                return START_NOT_STICKY
            }
        }
        showNotification() // again, now that the addresses are known
        return START_NOT_STICKY
    }

    private fun showNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        AppServerState.isAlive = false
        AppServerState.addresses = emptyList()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Web server", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val addressText = AppServerState.addresses.joinToString(", ").ifEmpty { "starting…" }
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("The Music I Love server running")
            .setContentText(addressText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    // Every non-loopback, non-IPv6 address on any up interface -- covers both the home WiFi
    // interface and whatever virtual interface Tailscale installs (a 100.x.x.x address) with no
    // Tailscale-specific code needed here at all.
    private fun collectAddresses(): List<String> {
        val addresses = mutableListOf<String>()
        try {
            NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { iface ->
                if (!iface.isUp || iface.isLoopback) return@forEach
                iface.inetAddresses?.toList()?.forEach { addr ->
                    val host = addr.hostAddress ?: return@forEach
                    if (host.contains(':')) return@forEach // skip IPv6 for a simpler address list
                    addresses.add("http://$host:${SongerizerServer.PORT}")
                }
            }
        } catch (_: Exception) {
        }
        return addresses.sorted()
    }

    companion object {
        private const val NOTIFICATION_ID = 4201
        private const val CHANNEL_ID = "songerizer_server"

        private const val EXTRA_USB_ONLY = "usb_only"

        fun start(context: Context, usbOnly: Boolean = false) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AppServerService::class.java).putExtra(EXTRA_USB_ONLY, usbOnly)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AppServerService::class.java))
        }
    }
}
