package com.songerizer.ui

import android.media.MediaPlayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.songerizer.data.local.AppSettings
import com.songerizer.server.SharedPlayback
import kotlinx.coroutines.delay

private const val SOURCE = "android"
private const val REPORT_EVERY_MS = 500L

/**
 * While [songId] is the shared song and [player] holds its audio (paused included), tells
 * [SharedPlayback] where it is about twice a second, so shared.html scrolls and highlights in step.
 * [timed] is false when the audio isn't the recording the word timings were made from (the guitar
 * track). The report stops when the player goes away, the song changes or the screen closes.
 */
@Composable
fun ReportSharedPlayback(songId: Int, player: MediaPlayer?, playerReady: Boolean, timed: Boolean) {
    val currentPlayer by rememberUpdatedState(player)
    val currentReady by rememberUpdatedState(playerReady)
    val currentTimed by rememberUpdatedState(timed)
    LaunchedEffect(songId) {
        try {
            while (true) {
                val p = currentPlayer?.takeIf { currentReady && AppSettings.sharedSongId == songId }
                val position = p?.let { runCatching { it.currentPosition to it.isPlaying }.getOrNull() }
                if (p != null && position != null) {
                    val duration = runCatching { p.duration }.getOrDefault(0).coerceAtLeast(0)
                    SharedPlayback.report(
                        SOURCE, songId, position.first.toLong(), position.second, currentTimed, duration.toLong()
                    )
                } else {
                    SharedPlayback.stop(SOURCE)
                }
                delay(REPORT_EVERY_MS)
            }
        } finally {
            SharedPlayback.stop(SOURCE)
        }
    }
}
