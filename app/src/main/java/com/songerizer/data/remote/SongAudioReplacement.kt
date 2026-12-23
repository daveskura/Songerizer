package com.songerizer.data.remote

import android.content.Context
import android.media.MediaMetadataRetriever
import com.songerizer.data.local.audioFileFor
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.model.Song
import com.songerizer.data.repository.SongRepository
import com.songerizer.lyricsync.LyricSyncJobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Find a better mp3" (Write A Song's 📺, the web editor's button): makes [videoUrl]'s audio
 * [song]'s mp3. The download goes to the song's own artist-qualified file and replaces it only
 * once complete, so a failed download leaves the old one; an old title-only file is removed
 * unless another song shares that title (it may be that song's); and the lyrics are queued to
 * re-sync, since the old word timings follow the old recording.
 */
suspend fun replaceSongAudio(context: Context, songRepository: SongRepository, song: Song, videoUrl: String): Result<Unit> {
    val destination = audioFileFor(context, song.title, song.artist)
        ?: return Result.failure(IllegalArgumentException("Couldn't work out a file name for this title."))
    val previous = findAudioFile(context, song.title, song.artist)
    downloadYouTubeAudio(videoUrl, destination).onFailure { return Result.failure(it) }
    if (previous != null && previous.absolutePath != destination.absolutePath &&
        !songRepository.otherSongSharesFileTitle(song.id, song.title)
    ) {
        withContext(Dispatchers.IO) { previous.delete() }
    }
    songRepository.requestLyricResync(song.id)
    if (LyricSyncJobs.isSupported) LyricSyncJobs.request(song.id)
    return Result.success(Unit)
}

/** Length of an audio file in seconds, or null if it can't be read. */
fun audioFileDurationSeconds(file: File): Long? = runCatching {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(file.absolutePath)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.div(1000)
    } finally {
        retriever.release()
    }
}.getOrNull()
