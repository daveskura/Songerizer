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

private const val VIEW_REPORT_EVERY_MS = 200L

/**
 * While [songId] is the shared song, tells [SharedPlayback] which content line sits on this song
 * screen's reading line ([anchor], fractional; null until laid out) about five times a second, so
 * shared.html mirrors the phone's scrolling -- whatever moves it -- and stays still otherwise.
 * [timedFollowing]: the screen is following the music by its word timings right now.
 */
@Composable
fun ReportSharedView(songId: Int, anchor: () -> Float?, timedFollowing: () -> Boolean) {
    val currentAnchor by rememberUpdatedState(anchor)
    val currentTimed by rememberUpdatedState(timedFollowing)
    LaunchedEffect(songId) {
        try {
            while (true) {
                val a = if (AppSettings.sharedSongId == songId) currentAnchor() else null
                if (a != null) SharedPlayback.reportView(songId, a, currentTimed()) else SharedPlayback.stopView(songId)
                delay(VIEW_REPORT_EVERY_MS)
            }
        } finally {
            SharedPlayback.stopView(songId)
        }
    }
}

/**
 * The fractional row at [y], given each row's measured top ([tops], increasing): row i plus the
 * share of the way to row i + 1. Before the first row or past the last it carries on at the
 * nearest rows' spacing, so it's negative above the lyrics and beyond the last row below them.
 * Null until at least two rows are laid out.
 */
fun fractionalRowAt(tops: FloatArray, y: Float): Float? {
    if (tops.size < 2 || tops[tops.size - 1] <= 0f) return null
    var i = 0
    while (i < tops.size - 2 && tops[i + 1] <= y) i++
    val span = tops[i + 1] - tops[i]
    if (span <= 0f) return i.toFloat()
    return i + (y - tops[i]) / span
}
