package com.songerizer.data.local

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * Rough on-device "lyric density" estimate -- words recognized per minute of audio -- stored as
 * its own standalone song metric (word_count/word_density_wpm), not blended into TempoDetector's
 * BPM estimate. Words-per-second isn't a reliable proxy for tempo (a slow ballad can be lyrically
 * dense, a fast instrumental has none), so this is meant for its own queries -- e.g. flagging
 * rap-heavy or instrumental tracks -- not for correcting BPM.
 *
 * Requires Android 13+: RecognizerIntent.EXTRA_AUDIO_SOURCE, which lets SpeechRecognizer
 * transcribe a PCM file instead of only live mic input, was added in API 33. Also requires a
 * device with on-device speech recognition available. Anything else -- or a file that can't be
 * decoded -- makes [detect] return null; see MetadataEnrichment.runWordDensity for how that's
 * surfaced ("couldn't be analyzed").
 *
 * This is genre-blind, best-effort transcription of sung/rapped vocals under a music bed, using
 * the platform's short-command speech recognizer rather than a dictation/transcription model --
 * accuracy is well below transcribing plain speech. Treat the result as a coarse signal, not a
 * literal lyric count.
 */
object WordDensityDetector {

    /** [detect]'s result: either real data, or [Unavailable] with a human-readable reason why not. */
    sealed class Outcome {
        data class Analyzed(val wordCount: Int, val analyzedDurationMs: Long) : Outcome()
        data class Unavailable(val reason: String) : Outcome()
    }

    // A sample of the song, not the whole thing, to keep a library-wide pass from taking forever
    // (each chunk is a full SpeechRecognizer round-trip, much slower than TempoDetector's plain
    // autocorrelation). Spread across a few windows rather than one block from 0:00 -- a single
    // contiguous sample from the start would mostly capture a song's intro (often instrumental)
    // for anything with more than a few seconds of lead-in, which was skewing word counts low.
    // See analysisWindowStartsUs for placement.
    private const val WINDOW_SECONDS = 30
    private val ANALYSIS_WINDOW_FRACTIONS = listOf(0.10, 0.45, 0.80)
    private const val CHUNK_SECONDS = 15
    private const val TARGET_SAMPLE_RATE_HZ = 16000
    private const val FALLBACK_SAMPLE_RATE_HZ = 44100
    // Comfortably more than CHUNK_SECONDS of real-time pacing (see PACE_MS in recognizeChunk)
    // plus the recognizer's own processing time after the last byte lands.
    private const val CHUNK_TIMEOUT_MS = 45_000L
    // How often the writer thread feeds the pipe, in wall-clock ms of audio per write -- paced to
    // roughly real-time so the recognizer's buffer (sized for live mic input) isn't handed 15
    // seconds of audio in one instant read. See recognizeChunk.
    private const val PACE_MS = 100L
    // How long to wait, after all of a chunk's audio has been written AND no further
    // onResults/onError has arrived, before treating the chunk as finished. Needs to be long
    // enough for the recognizer's currently in-flight segment (if any) to reach its own natural
    // finalization -- ending too early is what silently discarded real recognized text before.
    private const val QUIET_PERIOD_MS = 4_000L
    private const val TAG = "WordDensityDetector"

    // Errors that mean the recognizer/audio-source itself isn't usable on this device (missing
    // language pack, no permission, the audio-source extra unsupported, etc.) -- abort the whole
    // song rather than record a misleading "zero words". Anything else (no speech detected in
    // this chunk, timeout waiting for speech) just means this chunk was quiet -- count zero words
    // for it and keep going, since plenty of real chunks (instrumental intros, bridges) are.
    private val FATAL_ERRORS = setOf(
        SpeechRecognizer.ERROR_AUDIO,
        SpeechRecognizer.ERROR_CLIENT,
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED
    )

    /**
     * Null if the device/OS can do file-based on-device speech recognition; otherwise the reason
     * it can't, for [detect] and MetadataEnrichment.runWordDensity to report instead of a generic
     * "couldn't be analyzed" for every song.
     */
    fun unavailableReason(context: Context): String? = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ->
            "needs Android 13+ (this device is running API ${Build.VERSION.SDK_INT})"
        // SpeechRecognizer requires RECORD_AUDIO even here, where it's transcribing a PCM file
        // we already decoded rather than listening live -- and nothing else in the app prompts
        // for that permission except the Recording Studio screen, so on a device where that's
        // never been used it's simply never been granted. isRecognitionAvailable() below doesn't
        // catch this (it only checks whether a recognizer service exists) -- without this check,
        // the failure only surfaces once a song is actually attempted, as an opaque
        // ERROR_CLIENT/"recognizer client error" from SpeechRecognizer itself.
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED ->
            "needs microphone permission -- open a screen that records audio (e.g. Recording " +
                "Studio) once to grant it, or enable it in Android Settings > Apps > The Music I Love > Permissions"
        !SpeechRecognizer.isRecognitionAvailable(context) ->
            "no speech recognition service available on this device"
        else -> null
    }

    /**
     * [shouldStop] is checked between chunks (not mid-chunk -- a chunk in flight is left to
     * finish, at most [CHUNK_TIMEOUT_MS]) so a cancelled run still returns whatever chunks were
     * already recognized instead of discarding that work: as long as at least one chunk
     * completed, the result covers just the audio actually analyzed rather than the full budget,
     * which the caller can still save.
     */
    suspend fun detect(context: Context, file: File, shouldStop: () -> Boolean = { false }): Outcome {
        unavailableReason(context)?.let { return Outcome.Unavailable(it) }

        val decoded = withContext(Dispatchers.Default) { decodeMonoResampled(file) }
            ?: return Outcome.Unavailable("couldn't decode this file's audio")
        val (samples, sampleRateHz) = decoded
        if (samples.isEmpty()) return Outcome.Unavailable("couldn't decode this file's audio")

        val chunkSamples = CHUNK_SECONDS * sampleRateHz
        var wordCount = 0
        var offset = 0
        while (offset < samples.size) {
            if (shouldStop()) return partialOutcome(wordCount, offset, sampleRateHz, "cancelled")
            val end = (offset + chunkSamples).coerceAtMost(samples.size)
            val chunkOutcome = withTimeoutOrNull(CHUNK_TIMEOUT_MS) {
                recognizeChunk(context, samples, offset, end, sampleRateHz)
            }
            when (chunkOutcome) {
                is ChunkOutcome.Words -> wordCount += chunkOutcome.count
                // Fatal recognizer error, or this chunk timed out -- stop here rather than fail
                // the whole song, since earlier chunks (if any) already have valid word counts.
                is ChunkOutcome.Unsupported ->
                    return partialOutcome(wordCount, offset, sampleRateHz, chunkOutcome.reason)
                null -> return partialOutcome(wordCount, offset, sampleRateHz, "recognizer timed out")
            }
            offset = end
        }
        return partialOutcome(wordCount, offset, sampleRateHz, "cancelled")
    }

    /** Falls back to [Outcome.Unavailable] with [reason] only if no chunk completed at all. */
    private fun partialOutcome(wordCount: Int, offsetSamples: Int, sampleRateHz: Int, reason: String): Outcome {
        if (offsetSamples == 0) return Outcome.Unavailable(reason)
        return Outcome.Analyzed(wordCount, offsetSamples.toLong() * 1000 / sampleRateHz)
    }

    private sealed class ChunkOutcome {
        data class Words(val count: Int) : ChunkOutcome()
        data class Unsupported(val reason: String) : ChunkOutcome()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun recognizeChunk(
        context: Context,
        samples: ShortArray,
        from: Int,
        to: Int,
        sampleRateHz: Int
    ): ChunkOutcome =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
                val chunkBytes = (to - from) * 2
                var readSide: ParcelFileDescriptor? = null
                var writeSide: ParcelFileDescriptor? = null
                var writerThread: Thread? = null
                var audioFullyWritten = false
                var wordCount = 0
                // Running word count for whatever utterance is currently in flight -- onResults
                // turned out to be unreliable here (confirmed via device logs: forcing it via
                // stopListening() reliably comes back empty even seconds after onPartialResults
                // showed real recognized text for that same utterance). onPartialResults, though,
                // does carry real content, and is cumulative within one utterance -- so that's
                // what's trusted for word counting; onResults/onBeginningOfSpeech are only used as
                // segment-boundary signals to commit it into [wordCount] and start fresh for the
                // next utterance. commitPartial() is idempotent (resets to 0 after committing) so
                // it's safe to call from multiple boundary signals for the same boundary.
                var currentPartialWords = 0
                val mainHandler = Handler(Looper.getMainLooper())
                lateinit var finalizeRunnable: Runnable

                fun commitPartial() {
                    wordCount += currentPartialWords
                    currentPartialWords = 0
                }

                fun finish(outcome: ChunkOutcome) {
                    if (cont.isActive) cont.resume(outcome)
                    mainHandler.removeCallbacks(finalizeRunnable)
                    recognizer.destroy()
                    writerThread?.interrupt()
                    try {
                        readSide?.close()
                    } catch (_: Exception) {
                    }
                    try {
                        writeSide?.close()
                    } catch (_: Exception) {
                    }
                }

                finalizeRunnable = Runnable {
                    commitPartial()
                    finish(ChunkOutcome.Words(wordCount))
                }

                // This recognizer doesn't treat one result as "done" -- confirmed via device
                // logs, it free-runs through onStartOfSpeech/onEndOfSpeech/onResults cycles for as
                // long as audio keeps arriving, one cycle per utterance-like segment it detects,
                // and closing the pipe alone isn't read as "audio ended" (it just idles). So:
                // once all audio is written, (re)schedule a quiet-period finalize on every
                // boundary signal -- a burst of segments each pushes it back instead of cutting
                // one off mid-flight -- and commit the in-flight partial when it actually fires.
                fun scheduleFinalizeIfDone() {
                    if (audioFullyWritten) {
                        mainHandler.removeCallbacks(finalizeRunnable)
                        mainHandler.postDelayed(finalizeRunnable, QUIET_PERIOD_MS)
                    }
                }

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle) {
                        val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        Log.i(TAG, "segment recognized: \"$text\" (sampleRateHz=$sampleRateHz, $chunkBytes bytes)")
                        commitPartial()
                        scheduleFinalizeIfDone()
                    }

                    override fun onError(error: Int) {
                        Log.w(
                            TAG,
                            "chunk failed: error=$error (${recognizerErrorReason(error)}), " +
                                "fatal=${error in FATAL_ERRORS}, sampleRateHz=$sampleRateHz, " +
                                "chunkBytes=$chunkBytes, sdk=${Build.VERSION.SDK_INT}, " +
                                "device=${Build.MANUFACTURER} ${Build.MODEL}"
                        )
                        if (error in FATAL_ERRORS) {
                            finish(ChunkOutcome.Unsupported(recognizerErrorReason(error)))
                        } else {
                            // e.g. NO_MATCH for a quiet/instrumental segment -- not fatal, the
                            // recognizer moves on to the next segment on its own.
                            commitPartial()
                            scheduleFinalizeIfDone()
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle) {
                        val text = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        if (text.isNotEmpty()) Log.i(TAG, "partial: \"$text\"")
                        currentPartialWords = countWords(text)
                    }
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {
                        // A new utterance is starting -- whatever was accumulating in
                        // currentPartialWords belongs to the previous one; bank it now.
                        commitPartial()
                    }
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val writeSideLocal: ParcelFileDescriptor
                try {
                    val pipe = ParcelFileDescriptor.createPipe()
                    readSide = pipe[0]
                    writeSide = pipe[1]
                    writeSideLocal = pipe[1]
                } catch (e: Exception) {
                    Log.e(TAG, "couldn't create pipe", e)
                    finish(ChunkOutcome.Unsupported("couldn't open audio chunk: ${e.message}"))
                    return@suspendCancellableCoroutine
                }

                // The recognizer's buffer is sized for live mic input arriving in real time --
                // handing it the whole chunk as a plain, instantly-readable file overflows it
                // (SODA reports this back as a bare ERROR_CLIENT). Write to the pipe from a
                // background thread instead, paced to roughly the rate a live mic would produce
                // it, so the recognizer's read side never gets more than PACE_MS worth at once.
                writerThread = Thread({
                    try {
                        FileOutputStream(writeSideLocal.fileDescriptor).use { out ->
                            val samplesPerWrite = (PACE_MS * sampleRateHz / 1000).toInt().coerceAtLeast(1)
                            var pos = from
                            val buffer = ByteBuffer.allocate(samplesPerWrite * 2).order(ByteOrder.LITTLE_ENDIAN)
                            while (pos < to && !Thread.currentThread().isInterrupted) {
                                val end = (pos + samplesPerWrite).coerceAtMost(to)
                                buffer.clear()
                                for (i in pos until end) buffer.putShort(samples[i])
                                out.write(buffer.array(), 0, (end - pos) * 2)
                                pos = end
                                Thread.sleep(PACE_MS)
                            }
                        }
                        mainHandler.post {
                            audioFullyWritten = true
                            scheduleFinalizeIfDone()
                        }
                    } catch (_: Exception) {
                        // Recognizer surfaces a read failure as its own onError; nothing to do here.
                    }
                }, "word-density-pipe-writer").apply { isDaemon = true; start() }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readSide)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, sampleRateHz)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                }
                cont.invokeOnCancellation { finish(ChunkOutcome.Unsupported("cancelled")) }
                Log.i(TAG, "starting chunk: $chunkBytes bytes @ ${sampleRateHz}Hz, sdk=${Build.VERSION.SDK_INT}")
                recognizer.startListening(intent)
            }
        }

    private fun recognizerErrorReason(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "recognizer audio error -- couldn't read the audio-source extra"
        SpeechRecognizer.ERROR_CLIENT -> "recognizer client error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "missing RECORD_AUDIO permission"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "recognition language not supported on this device"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "recognition language pack not downloaded on this device"
        SpeechRecognizer.ERROR_SERVER -> "recognition server error"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "recognition service disconnected"
        else -> "recognizer error $error"
    }

    private fun countWords(text: String): Int =
        text.trim().split(Regex("\\s+")).count { it.isNotBlank() }

    /**
     * Window start offsets, in microseconds, spread across the song per [ANALYSIS_WINDOW_FRACTIONS]
     * -- e.g. skipping the first 10% dodges most intros, and stopping by 80% dodges long outros/
     * fades. Falls back to a single window at 0 when the file is too short to spread across
     * (nothing to skip around) or its duration is unknown.
     */
    private fun analysisWindowStartsUs(durationUs: Long): List<Long> {
        val windowUs = WINDOW_SECONDS * 1_000_000L
        val totalBudgetUs = windowUs * ANALYSIS_WINDOW_FRACTIONS.size
        if (durationUs <= 0 || durationUs <= totalBudgetUs) return listOf(0L)
        val usableSpanUs = durationUs - windowUs
        return ANALYSIS_WINDOW_FRACTIONS.map { fraction -> (fraction * usableSpanUs).toLong().coerceAtLeast(0L) }
    }

    /** Decodes up to [ANALYSIS_WINDOW_FRACTIONS].size windows of [file]'s audio to mono PCM16 at [TARGET_SAMPLE_RATE_HZ]. */
    private fun decodeMonoResampled(file: File): Pair<ShortArray, Int>? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)

            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = format
                    break
                }
            }
            val format = inputFormat ?: return null
            extractor.selectTrack(trackIndex)

            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else FALLBACK_SAMPLE_RATE_HZ
            val channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            val windowStartsUs = analysisWindowStartsUs(durationUs)
            val maxMonoSamplesPerWindow = sampleRate.toLong() * WINDOW_SECONDS
            val mono = ShortArray(
                (maxMonoSamplesPerWindow * windowStartsUs.size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            )
            var monoCount = 0

            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder.configure(format, null, null, 0)
            decoder.start()
            val bufferInfo = MediaCodec.BufferInfo()

            for (windowStartUs in windowStartsUs) {
                if (windowStartUs > 0) {
                    extractor.seekTo(windowStartUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    decoder.flush()
                }
                var extractorDone = false
                var decoderDone = false
                val windowLimit =
                    (monoCount.toLong() + maxMonoSamplesPerWindow).coerceAtMost(mono.size.toLong()).toInt()

                while (!decoderDone && monoCount < windowLimit) {
                    if (!extractorDone) {
                        val inIndex = decoder.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val buffer = decoder.getInputBuffer(inIndex)!!
                            val sampleSize = extractor.readSampleData(buffer, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                extractorDone = true
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIndex = decoder.dequeueOutputBuffer(bufferInfo, 10_000)
                    if (outIndex >= 0) {
                        val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        if (bufferInfo.size > 0) {
                            val outBuffer = decoder.getOutputBuffer(outIndex)!!
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            outBuffer.order(ByteOrder.LITTLE_ENDIAN)
                            val shortBuffer = outBuffer.asShortBuffer()
                            var i = 0
                            val remaining = shortBuffer.remaining()
                            while (i < remaining && monoCount < windowLimit) {
                                if (channelCount <= 1) {
                                    mono[monoCount++] = shortBuffer.get(i)
                                    i++
                                } else {
                                    if (i + channelCount > remaining) break
                                    var sum = 0
                                    for (c in 0 until channelCount) sum += shortBuffer.get(i + c)
                                    mono[monoCount++] = (sum / channelCount).toShort()
                                    i += channelCount
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (isEos) decoderDone = true
                    }
                }
            }

            decoder.stop()
            decoder.release()
            resampleLinear(mono.copyOf(monoCount), sampleRate, TARGET_SAMPLE_RATE_HZ) to TARGET_SAMPLE_RATE_HZ
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    private fun resampleLinear(input: ShortArray, fromHz: Int, toHz: Int): ShortArray {
        if (input.isEmpty() || fromHz == toHz) return input
        val ratio = toHz.toDouble() / fromHz
        val outLen = (input.size * ratio).toInt()
        val out = ShortArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i / ratio
            val i0 = srcPos.toInt().coerceIn(0, input.size - 1)
            val i1 = (i0 + 1).coerceAtMost(input.size - 1)
            val frac = srcPos - i0
            out[i] = (input[i0] * (1 - frac) + input[i1] * frac).roundToInt().toShort()
        }
        return out
    }
}
