package com.songerizer.lyricsync

import android.content.Context
import android.util.Log
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.repository.LyricSync
import com.songerizer.data.repository.SongRepository
import com.songerizer.data.repository.lyricSyncOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class LyricSyncStatus(
    val running: Boolean = false,
    val songId: Int? = null,
    val songTitle: String? = null,
    /** What the current song is at, e.g. "Listening 42%". */
    val step: String? = null,
    /** Songs waiting after the current one. */
    val queued: Int = 0,
    /** How the last song (or the whole run) ended. */
    val message: String? = null
)

/**
 * On-device lyric sync: works out when each lyric word is sung, the same job align_lyrics.py does
 * on the PC, but on the tablet -- whisper.cpp (WhisperNative) listens to the mp3, then
 * LyricAlignment matches what it heard against the written lyrics and the result is saved to
 * songs.word_timings in the same JSON format, so everything that reads timings works either way.
 *
 * Songs run one at a time on a process-owned worker (like EnrichmentJobs), so a sync started from
 * the web editor keeps going after the request returns, and the native screens can watch it.
 *
 * What gets synced:
 *  - [request]: one song, now (the editors' ⏱ button). Downloads the model first if needed.
 *  - [requestAllOutOfDate]: every song with lyrics and audio that isn't up to date (Admin).
 *  - [nudge]: called after saves and audio downloads; queues only songs that were already synced
 *    (or flagged with ⏱) whose lyrics or audio changed since -- never-synced songs wait for an
 *    explicit request, so editing a song doesn't quietly start a library-wide CPU marathon.
 *    Only runs once the model has been downloaded.
 */
object LyricSyncJobs {
    private const val TAG = "LyricSync"
    // Beam search, as faster-whisper uses: greedy decoding is faster but, with this model, hears
    // only "[MUSIC]" on much of a sung track (tested on a Galaxy A15: beam 5 runs ~1x real time).
    private const val BEAM_SIZE = 5

    /** Where the gap pass tries starting, in seconds after the gap begins. */
    private val GAP_START_SHIFTS = listOf(0.0, 4.0, 8.0)

    /** Heard words that are words -- not "[MUSIC]", "(applause)" or "♪". */
    private fun realWords(heard: List<LyricAlignment.HeardWord>) = heard.count {
        val w = it.w.trim()
        !w.startsWith("[") && !w.startsWith("(") && LyricAlignment.norm(w).isNotEmpty()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var appContext: Context
    private lateinit var repository: SongRepository
    private val queue = LinkedHashSet<Int>()
    // Guarded by queue's lock, so a song queued just as the worker runs dry is never stranded.
    private var workerRunning = false
    // "id:audioBytes:lyricsSha" of songs that failed -- nudge() won't retry those until the
    // lyrics or audio change (an explicit ⏱ still does).
    private val failedKeys = mutableSetOf<String>()
    @Volatile private var stopRequested = false
    private var whisperContext = 0L

    private val _status = MutableStateFlow(LyricSyncStatus())
    val status: StateFlow<LyricSyncStatus> = _status

    /** Call once with an application context (MainActivity and AppServerService both do); later calls are ignored. */
    @Synchronized
    fun init(context: Context, songRepository: SongRepository) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        repository = songRepository
    }

    val isSupported: Boolean get() = WhisperNative.isAvailable

    fun isModelDownloaded(): Boolean = WhisperModel.isDownloaded(appContext)

    /** Sync [songId] as soon as the worker gets to it (the ⏱ button). */
    fun request(songId: Int) = enqueue(listOf(songId))

    /** Queue every song with lyrics and audio whose timings are missing or out of date. Returns how many. */
    suspend fun requestAllOutOfDate(): Int {
        val ids = outOfDate(includeNeverSynced = true)
        enqueue(ids)
        return ids.size
    }

    /** Re-sync previously synced songs whose lyrics or audio changed. Cheap to call; see the class doc. */
    fun nudge() {
        if (!::appContext.isInitialized || !isSupported || !isModelDownloaded()) return
        // Debounced: a save renames the song's files right after writing the row, so look a
        // moment later, and let a burst of saves collapse into one scan.
        synchronized(this) {
            nudgeJob?.cancel()
            nudgeJob = scope.launch {
                delay(2_000)
                runCatching { enqueue(outOfDate(includeNeverSynced = false)) }
                    .onFailure { Log.w(TAG, "nudge failed", it) }
            }
        }
    }
    private var nudgeJob: Job? = null

    /** Empties the queue and stops the current song at the next chance (nothing half-done is saved). */
    fun cancel() {
        synchronized(queue) {
            queue.clear()
            if (workerRunning) stopRequested = true
        }
        if (isSupported) WhisperNative.setAbort(true)
    }

    /** The one-line status the song editors show for [songId], live while it's being synced. */
    suspend fun describe(songId: Int, title: String, artist: String): String {
        val live = _status.value
        if (live.running && live.songId == songId) return "Lyric sync: ${live.step ?: "working"}…"
        if (synchronized(queue) { songId in queue }) return "Lyric sync: queued (${live.songTitle?.let { "after \"$it\"" } ?: "starting"})"
        val audio = findAudioFile(appContext, title, artist)
        val sync = repository.getLyricSyncStatus(songId, audio?.length())
        val pct = sync.coverage?.let { "${(it * 100).toInt()}% of words heard" }
        return when {
            audio == null -> "Lyric sync: needs an audio file first"
            !isSupported -> "Lyric sync: not available in this build -- use align_lyrics.py on the PC"
            sync.state == LyricSync.State.NONE -> "Lyric sync: not synced yet -- tap ⏱ to sync"
            sync.state == LyricSync.State.STALE -> "Lyric sync: lyrics or audio changed since the last sync -- tap ⏱ to re-sync"
            sync.state == LyricSync.State.REQUESTED -> "Lyric sync: re-sync requested -- tap ⏱ to start it"
            sync.coverage != null && sync.coverage < 0.4 ->
                "Lyric sync: only $pct -- too low to use (do the lyrics match this recording?)"
            else -> "Lyric sync: up to date${pct?.let { " ($it)" } ?: ""}"
        }
    }

    private suspend fun outOfDate(includeNeverSynced: Boolean): List<Int> =
        repository.getLyricSyncRows().mapNotNull { row ->
            if (LyricAlignment.tokenizeLyrics(row.content).isEmpty()) return@mapNotNull null
            val audio = findAudioFile(appContext, row.title, row.artist) ?: return@mapNotNull null
            if (!includeNeverSynced && failureKey(row.id, audio.length(), row.content) in synchronized(failedKeys) { failedKeys.toSet() }) {
                return@mapNotNull null
            }
            when (lyricSyncOf(row.content, row.wordTimings, audio.length()).state) {
                LyricSync.State.CURRENT -> null
                LyricSync.State.NONE -> row.id.takeIf { includeNeverSynced }
                else -> row.id
            }
        }

    private fun failureKey(id: Int, audioBytes: Long, content: String) =
        "$id:$audioBytes:${LyricAlignment.lyricsSha(content)}"

    private fun enqueue(ids: List<Int>) {
        if (ids.isEmpty()) return
        synchronized(queue) {
            queue.addAll(ids)
            _status.update { it.copy(queued = queue.size) }
            if (workerRunning) return
            workerRunning = true
            stopRequested = false
            // Running from this moment, so a status check right after ⏱ doesn't read as idle.
            _status.value = LyricSyncStatus(running = true, songId = ids.first(), step = "starting", queued = queue.size - 1)
            LyricSyncService.start(appContext) // keeps it going with the screen off
            scope.launch { runQueue() }
        }
    }

    private suspend fun runQueue() {
        var done = 0
        var failed = 0
        var lastMessage: String? = null
        while (true) {
            val id = synchronized(queue) {
                val next = queue.firstOrNull()
                if (next == null) {
                    // Wind down inside the lock, so a worker started by the next enqueue never
                    // overlaps this one (or uses the model context being freed here).
                    if (whisperContext != 0L) {
                        WhisperNative.freeContext(whisperContext) // ~300 MB; reloaded when next needed
                        whisperContext = 0L
                    }
                    val summary = if (done + failed <= 1) lastMessage
                    else "Synced $done song(s)" + if (failed > 0) ", $failed failed" else ""
                    _status.value = LyricSyncStatus(running = false, message = summary)
                    workerRunning = false
                } else {
                    queue.remove(next)
                }
                // A cancel applies to the song it interrupted; anything queued after it runs.
                stopRequested = false
                next
            } ?: return
            currentFailureKey = null
            lastMessage = try {
                syncSong(id).also { done++ }
            } catch (e: InterruptedException) {
                "Stopped."
            } catch (e: Exception) {
                failed++
                Log.w(TAG, "sync failed for song $id", e)
                currentFailureKey?.let { key -> synchronized(failedKeys) { failedKeys.add(key) } }
                "Sync failed: ${e.message}"
            }
            _status.update { it.copy(message = lastMessage, step = null, queued = synchronized(queue) { queue.size }) }
        }
    }

    private var currentFailureKey: String? = null

    /** Debug builds: the last song's decoded 16 kHz audio, to check the decoder by ear / on the PC. */
    private fun writeDebugWav(samples: FloatArray) {
        val file = java.io.File(appContext.getExternalFilesDir(null), "lyricsync_last.wav")
        val data = java.nio.ByteBuffer.allocate(44 + samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(PcmDecoder.SAMPLE_RATE).putInt(PcmDecoder.SAMPLE_RATE * 2)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(samples.size * 2)
        for (v in samples) data.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        file.writeBytes(data.array())
    }

    private fun step(text: String) = _status.update { it.copy(step = text) }

    /** Syncs one song and returns a sentence saying how it went. */
    private suspend fun syncSong(id: Int): String {
        val song = repository.getById(id) ?: return "Song $id no longer exists."
        _status.update { it.copy(songId = id, songTitle = song.title, step = "starting") }
        if (!isSupported) return "Lyric sync isn't available in this build of the app."
        val content = song.content
        val lyrics = LyricAlignment.tokenizeLyrics(content)
        if (lyrics.isEmpty()) return "\"${song.title}\" has no lyrics to sync."
        val audio = findAudioFile(appContext, song.title, song.artist)
            ?: return "\"${song.title}\" has no audio file to sync to."
        val audioBytes = audio.length()
        currentFailureKey = failureKey(id, audioBytes, content)

        if (!WhisperModel.isDownloaded(appContext)) {
            step("Downloading the speech model (one time, ~${WhisperModel.APPROX_MB} MB)")
            WhisperModel.download(appContext, { pct ->
                step("Downloading the speech model (one time, ~${WhisperModel.APPROX_MB} MB) $pct%")
            }, { stopRequested })
        }
        if (whisperContext == 0L) {
            step("Loading the speech model")
            whisperContext = WhisperNative.initContext(WhisperModel.file(appContext).absolutePath, dtw = true)
            if (whisperContext == 0L) {
                WhisperModel.file(appContext).delete() // corrupt download: fetch again next time
                throw IllegalStateException("couldn't load the speech model -- it'll be downloaded again next time")
            }
        }

        step("Reading the audio")
        val decodeStarted = System.currentTimeMillis()
        val decoded = PcmDecoder.decode(audio) { stopRequested }
        run {
            var sumSq = 0.0
            var peak = 0f
            for (v in decoded.samples) { sumSq += v * v; if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v) }
            val rms = if (decoded.samples.isEmpty()) 0.0 else kotlin.math.sqrt(sumSq / decoded.samples.size)
            Log.i(TAG, "\"${song.title}\": decoded ${decoded.samples.size} samples (${decoded.durationSeconds.toInt()}s) " +
                "in ${(System.currentTimeMillis() - decodeStarted) / 1000}s, rms=%.4f peak=%.4f".format(rms, peak))
        }

        if (com.songerizer.BuildConfig.DEBUG) runCatching { writeDebugWav(decoded.samples) }
        if (stopRequested) throw InterruptedException()
        step("Listening 0%")
        val started = System.currentTimeMillis()
        val progressJob = scope.launch {
            while (isActive) {
                delay(1_000)
                step("Listening ${WhisperNative.progress()}%")
            }
        }
        val raw = try {
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            WhisperNative.transcribeWords(whisperContext, decoded.samples, threads, BEAM_SIZE, 0, 0)
        } finally {
            progressJob.cancel()
        }
        if (stopRequested) throw InterruptedException()
        raw ?: throw IllegalStateException("speech recognition failed")
        Log.i(TAG, "\"${song.title}\": transcribed ${decoded.durationSeconds.toInt()}s of audio in " +
            "${(System.currentTimeMillis() - started) / 1000}s")

        step("Matching the lyrics")
        val heard = LyricAlignment.heardFromWhisper(raw)
        Log.i(TAG, "\"${song.title}\": ${raw.lineSequence().count { it.isNotBlank() }} segments, ${heard.size} heard words: " +
            heard.take(25).joinToString(" ") { it.w } + " | raw start: " + raw.take(300).replace("\n", " / "))
        var coverage = LyricAlignment.alignWords(lyrics, heard)

        // Second pass: listen again to just the stretches where lyrics went unheard -- without DTW
        // timing, which tips whisper into hearing "[MUSIC]" on some sung passages (Jolene's opening
        // chorus) that it hears fine without. Those words get the looser token timestamps.
        val windows = LyricAlignment.missedWindows(lyrics, decoded.durationSeconds)
        if (windows.isNotEmpty()) {
            step("Listening again")
            // One ~300 MB model in memory at a time: the main one reloads for the next song.
            WhisperNative.freeContext(whisperContext)
            whisperContext = 0L
            val plainContext = WhisperNative.initContext(WhisperModel.file(appContext).absolutePath, dtw = false)
            if (plainContext == 0L) throw IllegalStateException("couldn't load the speech model")
            val reheard = mutableListOf<LyricAlignment.HeardWord>()
            try { windows.forEachIndexed { k, win ->
                // Starting right on an instrumental intro is what makes whisper write the stretch
                // off as "[MUSIC]" -- a few seconds later it usually hears it. So try up to three
                // starts and keep the one that heard the most words, stopping once it's enough.
                var best = emptyList<LyricAlignment.HeardWord>()
                for (shift in GAP_START_SHIFTS) {
                    val start = win.start + shift
                    if (win.end - start < 3.0) break
                    if (stopRequested) throw InterruptedException()
                    step("Listening again ${k + 1}/${windows.size}")
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                    val again = WhisperNative.transcribeWords(
                        plainContext, decoded.samples, threads, BEAM_SIZE,
                        (start * 1000).toInt(), ((win.end - start) * 1000).toInt()
                    ) ?: continue
                    val words = LyricAlignment.heardFromWhisper(again).filter { it.t >= win.start && it.t < win.end }
                    if (realWords(words) > realWords(best)) best = words
                    if (realWords(best) >= win.words * 0.6) break
                }
                reheard.addAll(best)
            } } finally {
                WhisperNative.freeContext(plainContext)
            }
            if (stopRequested) throw InterruptedException()
            val retry = LyricAlignment.tokenizeLyrics(content)
            val retryCoverage = LyricAlignment.alignWords(retry, LyricAlignment.replaceHeard(heard, windows, reheard))
            Log.i(TAG, "\"${song.title}\": second pass over ${windows.size} gap(s) " +
                windows.joinToString { "%.1f-%.1fs".format(it.start, it.end) } +
                ": coverage ${"%.3f".format(coverage)} -> ${"%.3f".format(retryCoverage)}; heard " +
                reheard.take(30).joinToString(" ") { it.w })
            if (retryCoverage > coverage) {
                retry.forEachIndexed { k, w -> lyrics[k].t = w.t; lyrics[k].te = w.te; lyrics[k].m = w.m }
                coverage = retryCoverage
            }
        }
        val json = LyricAlignment.toJson(
            lyrics, LyricAlignment.lyricsSha(content), audioBytes,
            "whisper.cpp ${WhisperModel.NAME}", decoded.durationSeconds, coverage
        )
        if (com.songerizer.BuildConfig.DEBUG) runCatching {
            java.io.File(appContext.getExternalFilesDir(null), "lyricsync_last.json").writeText(json)
        }
        // Never trade good timings for worse ones made from the same lyrics and audio (e.g. a
        // re-sync that heard less this time, or tablet timings over the PC's) -- only changed
        // lyrics/audio justify replacing them with fewer words heard.
        val previous = repository.getLyricSyncStatus(id, audioBytes)
        if (previous.state != LyricSync.State.STALE && previous.coverage != null && previous.coverage > coverage) {
            repository.clearLyricResyncFlag(id)
            return "Kept the existing sync for \"${song.title}\" (${(previous.coverage * 100).toInt()}% of words heard) -- " +
                "this try only heard ${(coverage * 100).toInt()}%."
        }
        repository.saveWordTimings(id, json)
        return "Synced \"${song.title}\": ${(coverage * 100).toInt()}% of words heard" +
            if (coverage < 0.4) " -- too low to use; check the lyrics match this recording" else ""
    }
}
