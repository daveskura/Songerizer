package com.songerizer.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.songerizer.MainActivity
import com.songerizer.data.local.AppSettings

/**
 * Car Audio's player. Unlike DJ Bees (a bare MediaPlayer living inside its composable), playback
 * here sits behind a Media3 MediaSession, which is what Android's Bluetooth stack (AVRCP) talks
 * to: the session's metadata -- title/artist/album, track N of M, the MP3's embedded cover art --
 * is what a car head unit displays, and the car's steering-wheel next/prev/play/pause buttons
 * arrive back here as session commands. Running it in a service also keeps the music going with
 * the screen off or the app in the background, and gives it the standard media notification.
 *
 * CarAudioScreen only ever drives this through a MediaController, so it sees the same state
 * changes the car causes.
 */
class CarAudioService : MediaSessionService() {
    private var mediaSession: MediaSession? = null
    private var lyricsTicker: CarLyrics.AlbumFieldTicker? = null

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(applicationContext)
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true
            )
            // Pause (rather than blast through the phone speaker) when the car's Bluetooth drops.
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.addListener(SkipBadTracks(player))
        // The line being sung, in the album field the car displays (when turned on).
        lyricsTicker = CarLyrics.AlbumFieldTicker(player).also { player.addListener(it) }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(LocalFileCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        lyricsTicker?.release()
        lyricsTicker = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    /**
     * An unplayable file would otherwise stop the player dead -- not something to fix from the
     * driver's seat -- so move on to the next track instead, the way DJ Bees skips songs it can't
     * find. Gives up once every track in the queue has failed in a row (the queue repeats, so
     * there's always a "next").
     */
    private class SkipBadTracks(private val player: Player) : Player.Listener {
        private var consecutiveFailures = 0

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) consecutiveFailures = 0
        }

        override fun onPlayerError(error: PlaybackException) {
            consecutiveFailures++
            if (consecutiveFailures >= player.mediaItemCount || !player.hasNextMediaItem()) return
            player.seekToNextMediaItem()
            player.prepare()
            player.play()
        }
    }

    /**
     * MediaItems can arrive from a controller without their playback URI (Media3 strips
     * MediaItem.localConfiguration when items cross a process boundary), so CarAudioScreen also
     * stashes each file's URI in requestMetadata.mediaUri and this puts it back.
     */
    private object LocalFileCallback : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.map { item ->
                if (item.localConfiguration != null) item
                else item.buildUpon().setUri(item.requestMetadata.mediaUri).build()
            }.toMutableList()
        )
    }
}
