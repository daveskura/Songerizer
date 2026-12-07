package com.songerizer.lyricsync

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Whisper model file, downloaded once on first use instead of bundled (it would roughly
 * triple the APK, and the "distribution" build shouldn't carry it for people who never sync).
 *
 * small.en, 5-bit quantized: the same "small" size align_lyrics.py uses on the PC (base is
 * faster but noticeably worse at singing over a band), English-only, ~190 MB.
 */
object WhisperModel {
    const val NAME = "small.en-q5_1"
    private const val URL_STRING = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-$NAME.bin"
    const val APPROX_MB = 190

    fun file(context: Context): File = File(context.filesDir, "whisper/ggml-$NAME.bin")

    fun isDownloaded(context: Context): Boolean = file(context).let { it.isFile && it.length() > 0 }

    /**
     * Downloads the model to a .part file, renamed into place only once complete -- so an
     * interrupted download is never mistaken for a usable model. [onProgress] gets 0-100.
     */
    fun download(context: Context, onProgress: (Int) -> Unit, shouldStop: () -> Boolean) {
        val target = file(context)
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        val connection = (URL(URL_STRING).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
        }
        try {
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("model download failed (HTTP ${connection.responseCode})")
            }
            val total = connection.contentLengthLong
            var done = 0L
            var lastPercent = -1
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (shouldStop()) throw InterruptedException("stopped")
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != lastPercent) onProgress(percent).also { lastPercent = percent }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IllegalStateException("model download was cut short")
            if (!part.renameTo(target)) throw IllegalStateException("couldn't save the model file")
        } finally {
            connection.disconnect()
            part.delete()
        }
    }
}
