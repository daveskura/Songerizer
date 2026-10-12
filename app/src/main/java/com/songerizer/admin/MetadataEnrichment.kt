package com.songerizer.admin

import android.content.Context
import com.songerizer.data.local.TechnicalMetadataExtractor
import com.songerizer.data.local.TempoDetector
import com.songerizer.data.local.WordDensityDetector
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.remote.DescriptiveTagFetcher
import com.songerizer.data.remote.DescriptiveTagResult
import com.songerizer.data.repository.SongRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// Adjustable: songs processed per call, and the pause between Claude calls to stay under the
// API's rate limit. Tune if quota/limits change.
private const val DESCRIPTIVE_TAGS_BATCH_SIZE = 100
private const val DESCRIPTIVE_TAGS_DELAY_MS = 4_000L

/**
 * The four metadata-enrichment passes (technical properties, tempo, word density, Claude-fetched
 * descriptive tags) -- extracted from MainActivity's AdminScreen so the same logic runs behind
 * both the native Admin screen and the HTTP server's `/api/admin/enrich/...` routes (see
 * com.songerizer.server.routes.AdminRoutes) instead of two copies drifting apart. [onProgress]
 * is a no-op by default; the Compose screen and the HTTP routes both drive it through
 * EnrichmentJobs, which also supplies [shouldStop].
 *
 * [shouldStop] is checked between songs (word density also checks it between chunks within a
 * song, see WordDensityDetector) so a cancelled run stops *after* whatever's currently in flight
 * finishes and gets saved, rather than discarding it -- otherwise the song being worked on when
 * Cancel is hit would never get written, and the next run would redo it from scratch.
 */
object MetadataEnrichment {

    // Local-only pass -- reads bitrate/sample rate/channels/duration/file size straight off
    // each song's mp3 (see TechnicalMetadataExtractor), no network involved, so the whole
    // library is reprocessed every call rather than needing batching/rate limiting.
    suspend fun runTechnical(
        context: Context,
        songRepository: SongRepository,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        shouldStop: () -> Boolean = { false }
    ): String {
        val songs = songRepository.getAllSongs("title COLLATE NOCASE")
        var updated = 0
        var missingAudio = 0
        var cancelled = false
        for ((index, song) in songs.withIndex()) {
            if (shouldStop()) { cancelled = true; break }
            onProgress(index + 1, songs.size)
            val audioFile = findAudioFile(context, song.title, song.artist)
            if (audioFile == null) {
                missingAudio++
            } else {
                val properties = withContext(Dispatchers.IO) { TechnicalMetadataExtractor.extract(audioFile) }
                songRepository.updateTechnicalProperties(
                    songId = song.id,
                    bitrateKbps = properties.bitrateKbps,
                    sampleRateHz = properties.sampleRateHz,
                    channels = properties.channels,
                    durationMs = properties.durationMs,
                    fileSizeBytes = properties.fileSizeBytes
                )
                updated++
            }
        }
        return "Updated $updated song(s); $missingAudio had no local audio file." + cancelledSuffix(cancelled)
    }

    // Local-only pass, like runTechnical -- no network. Unlike that one, this actually decodes
    // audio (see TempoDetector) rather than just reading container headers, which is genuinely
    // slow, so it only processes songs with no tempo_bpm yet -- re-running after adding new
    // songs only costs time for those new songs, not a full re-decode of everything.
    suspend fun runTempo(
        context: Context,
        songRepository: SongRepository,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        shouldStop: () -> Boolean = { false }
    ): String {
        val songs = songRepository.getSongsNeedingTempo()
        if (songs.isEmpty()) return "All songs already have a tempo estimate."
        var updated = 0
        var missingAudio = 0
        var undetected = 0
        var cancelled = false
        for ((index, song) in songs.withIndex()) {
            if (shouldStop()) { cancelled = true; break }
            onProgress(index + 1, songs.size)
            val audioFile = findAudioFile(context, song.title, song.artist)
            if (audioFile == null) {
                missingAudio++
            } else {
                val bpm = withContext(Dispatchers.Default) { TempoDetector.detect(audioFile) }
                if (bpm == null) {
                    undetected++
                } else {
                    songRepository.updateTempo(song.id, bpm)
                    updated++
                }
            }
        }
        return "Updated $updated song(s); $missingAudio had no local audio file; $undetected couldn't be " +
            "analyzed." + cancelledSuffix(cancelled)
    }

    // Local-only pass, like runTempo -- no network, but even slower: each song is several
    // on-device SpeechRecognizer round-trips (see WordDensityDetector). Stores word_count/
    // word_density_wpm as a standalone metric, not folded into tempo_bpm -- words-per-second
    // isn't a reliable proxy for a song's BPM, but it is a useful queryable signal on its own
    // (e.g. flagging rap-heavy vs. instrumental tracks). Only processes songs with no
    // word_density_wpm yet, same batching rationale as runTempo. [shouldStop] is also threaded
    // into WordDensityDetector.detect so a cancel mid-song saves the chunks already recognized
    // instead of discarding them. [limit], unlike the other passes, matters here -- a whole
    // library can be many hours of speech recognition, so the Admin UI defaults this pass to a
    // handful of songs per run rather than the all-or-nothing behavior of runTempo/runTechnical.
    suspend fun runWordDensity(
        context: Context,
        songRepository: SongRepository,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        shouldStop: () -> Boolean = { false },
        limit: Int? = null
    ): String {
        // Checked once, up front, rather than per-song: if the device can't do this at all
        // (pre-Android 13, or no on-device recognizer), every song would fail for the exact same
        // reason -- no point decoding audio and attempting SpeechRecognizer for each one just to
        // find that out five times over.
        WordDensityDetector.unavailableReason(context)?.let { reason ->
            return "Can't run word density on this device: $reason."
        }

        val songs = songRepository.getSongsNeedingWordDensity(limit)
        if (songs.isEmpty()) return "All songs already have a word-density estimate."
        var updated = 0
        var missingAudio = 0
        var undetected = 0
        var cancelled = false
        var lastUndetectedReason: String? = null
        for ((index, song) in songs.withIndex()) {
            if (shouldStop()) { cancelled = true; break }
            onProgress(index + 1, songs.size)
            val audioFile = findAudioFile(context, song.title, song.artist)
            if (audioFile == null) {
                missingAudio++
            } else {
                when (val outcome = WordDensityDetector.detect(context, audioFile, shouldStop)) {
                    is WordDensityDetector.Outcome.Unavailable -> {
                        undetected++
                        lastUndetectedReason = outcome.reason
                    }
                    is WordDensityDetector.Outcome.Analyzed -> {
                        val minutes = outcome.analyzedDurationMs / 60_000.0
                        val wordsPerMinute = if (minutes > 0) outcome.wordCount / minutes else null
                        songRepository.updateWordDensity(song.id, outcome.wordCount, wordsPerMinute)
                        updated++
                    }
                }
            }
        }
        val remaining = if (limit != null && !cancelled) songRepository.countSongsNeedingWordDensity() else 0
        val remainingSuffix = if (remaining > 0) " $remaining song(s) left -- run again for the next batch." else ""
        val undetectedSuffix = if (undetected > 0) " (e.g. $lastUndetectedReason)" else ""
        return "Updated $updated song(s); $missingAudio had no local audio file; $undetected couldn't be " +
            "analyzed$undetectedSuffix." + cancelledSuffix(cancelled) + remainingSuffix
    }

    // Claude-backed pass -- only processes DESCRIPTIVE_TAGS_BATCH_SIZE songs per call (with a
    // delay between calls) to stay under API rate limits, and only songs that haven't had a
    // lookup attempted yet, so repeated calls walk the whole library instead of repeating songs.
    suspend fun runDescriptiveTags(
        songRepository: SongRepository,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        shouldStop: () -> Boolean = { false }
    ): String {
        val songs = songRepository.getSongsNeedingDescriptiveTags(DESCRIPTIVE_TAGS_BATCH_SIZE)
        if (songs.isEmpty()) return "All songs already have descriptive tags."
        var updated = 0
        var skipped = 0
        for ((index, song) in songs.withIndex()) {
            if (shouldStop()) return "Updated $updated song(s); $skipped couldn't be parsed." + cancelledSuffix(true)
            onProgress(index + 1, songs.size)
            when (val result = DescriptiveTagFetcher.fetch(song.title, song.artist)) {
                is DescriptiveTagResult.Success -> {
                    val tags = result.tags
                    songRepository.updateDescriptiveTags(
                        songId = song.id,
                        album = tags.album,
                        trackNumber = tags.trackNumber,
                        year = tags.year,
                        genre = tags.genre,
                        albumArtist = tags.albumArtist,
                        composer = tags.composer,
                        discNumber = tags.discNumber
                    )
                    updated++
                }
                is DescriptiveTagResult.ParseFailed -> {
                    songRepository.markMetadataFetchAttempted(song.id)
                    skipped++
                }
                is DescriptiveTagResult.RequestFailed -> {
                    return "Stopped after $updated — Claude request failed: ${result.error.message}"
                }
            }
            if (index < songs.size - 1) delay(DESCRIPTIVE_TAGS_DELAY_MS)
        }
        return "Updated $updated song(s); $skipped couldn't be parsed."
    }

    private fun cancelledSuffix(cancelled: Boolean) = if (cancelled) " Stopped early — cancelled." else ""
}
