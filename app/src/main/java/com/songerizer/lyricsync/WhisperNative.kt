package com.songerizer.lyricsync

/**
 * JNI bridge to whisper.cpp (app/src/main/cpp/songwhisper.cpp, built from the third_party/whisper.cpp
 * submodule). Only built for 64-bit ABIs, and only when that submodule is checked out -- so
 * [isAvailable] is false on 32-bit devices or a build made without it, and callers say so rather
 * than crash.
 *
 * One transcription at a time: the progress and abort flags are process-wide, which is fine since
 * LyricSyncJobs runs songs strictly one after another.
 */
object WhisperNative {

    val isAvailable: Boolean by lazy {
        try {
            System.loadLibrary("songwhisper")
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Loads a ggml model file; returns a context handle, or 0 if it couldn't be loaded. [dtw] turns
     * on cross-attention word timing (accurate times; without it transcribeWords reports -1 for the
     * DTW fields and the plain token timestamps are used).
     */
    external fun initContext(modelPath: String, dtw: Boolean): Long

    external fun freeContext(context: Long)

    /**
     * Transcribes 16 kHz mono float PCM ([-1, 1]) as English, one line per word:
     * "t0\tt1\tfirstTokenDtw\tlastTokenDtw\ttext", all in centiseconds (see
     * LyricAlignment.heardFromWhisper). Times are from the start of [samples]. [offsetMs] and
     * [durationMs] limit it to part of the audio (0 = from the start / to the end) -- always pass
     * the whole song rather than a cut-out piece, which whisper hears worse. Null if whisper
     * failed or was aborted.
     */
    external fun transcribeWords(
        context: Long, samples: FloatArray, threads: Int, beamSize: Int, offsetMs: Int, durationMs: Int
    ): String?

    /** 0-100 for the transcription in progress. */
    external fun progress(): Int

    /** Asks the running transcription to stop at its next check (it then returns null). */
    external fun setAbort(abort: Boolean)
}
