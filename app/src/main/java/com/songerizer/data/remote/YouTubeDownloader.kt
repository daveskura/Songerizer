package com.songerizer.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import java.io.File
import java.util.concurrent.TimeUnit

private const val TAG = "YouTubeDownloader"
private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
// connectTimeout/readTimeout/writeTimeout only cover individual phases -- none of them fired
// even after several minutes stuck reading the response body, so something (this tethered
// network setup, most likely) is holding the socket open without sending data or a FIN/RST.
// callTimeout bounds the whole call regardless of phase, so this can't hang indefinitely
// again even if the HTTP/1.1 downgrade below doesn't turn out to be the actual root cause.
// It has to cover the entire download (connect through last byte), not just a stall, so it's
// sized for a large/long song over a slow connection rather than for detecting a hang quickly --
// 90s was cutting off legitimate large downloads ("InterruptedIOException: timeout").
private val client = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .callTimeout(10, TimeUnit.MINUTES)
    // Some network intermediaries (proxies, tethering setups) handle HTTP/2 streams poorly --
    // connection succeeds but the response body never arrives. HTTP/1.1 is more universally
    // well-behaved, at the cost of not multiplexing (irrelevant for a single download).
    .protocols(listOf(Protocol.HTTP_1_1))
    .build()

/**
 * Downloads the best available audio stream for a YouTube video and writes it to
 * [destination] as-is (no re-encoding -- see AudioFiles.kt: Android has no built-in MP3
 * encoder, so this is YouTube's native AAC/Opus audio saved under a .mp3 filename; it
 * still plays fine via MediaPlayer, which sniffs the real format rather than trusting
 * the extension).
 */
suspend fun downloadYouTubeAudio(videoUrl: String, destination: File): Result<Unit> = withContext(Dispatchers.IO) {
    try {
        Log.d(TAG, "1/6 ensureInitialized")
        ensureInitialized()
        // Goes through the raw StreamExtractor (rather than the StreamInfo.getInfo()
        // convenience method) because StreamInfo swallows the real per-stream-type
        // exception and just throws a generic "could not get any stream" message.
        Log.d(TAG, "2/6 getStreamExtractor")
        val extractor = ServiceList.YouTube.getStreamExtractor(videoUrl)
        Log.d(TAG, "3/6 fetchPage")
        extractor.fetchPage()
        Log.d(TAG, "4/6 audioStreams")
        val audioStream = extractor.audioStreams
            .filter { it.averageBitrate > 0 }
            .maxByOrNull { it.averageBitrate }
            ?: extractor.audioStreams.firstOrNull()
            ?: return@withContext Result.failure(Exception("No audio stream found for this video"))
        Log.d(TAG, "5/6 downloading from ${audioStream.content}")

        // googlevideo.com's CDN is known to silently hang requests that don't look like they
        // came from a real player/browser -- a bare request with no headers (what we had
        // before) reproduced exactly that: connects fine, then never responds, so even a
        // generous read timeout never fires.
        val request = Request.Builder()
            .url(audioStream.content)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://www.youtube.com/")
            .header("Range", "bytes=0-")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null) {
                return@withContext Result.failure(Exception("Download failed: HTTP ${response.code}"))
            }
            destination.parentFile?.mkdirs()
            body.byteStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        }
        Log.d(TAG, "6/6 done")
        Result.success(Unit)
    } catch (e: LinkageError) {
        Log.e(TAG, "LinkageError during download", e)
        Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
    } catch (e: Exception) {
        Log.e(TAG, "Exception during download", e)
        Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
    }
}
