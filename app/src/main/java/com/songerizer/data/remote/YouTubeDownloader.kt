package com.songerizer.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "YouTubeDownloader"
private const val USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"

// There is deliberately NO callTimeout here. A 30+ minute video's audio stream is a large
// file, and on a slow/tethered connection a legitimate download can take a long time --
// any fixed overall cap ("InterruptedIOException: timeout" / "Canceled") eventually cuts one
// of those off. Instead of bounding the whole call, we bound only a *stall*: readTimeout
// fires when no bytes have arrived for a while, which surfaces as an IOException that the
// resume loop in downloadYouTubeAudio() catches and retries from where it left off (HTTP
// Range request), re-resolving the stream URL periodically in case it expired. Net effect:
// the download never gives up on a working connection -- it just keeps resuming.
private val client = OkHttpClient.Builder()
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(90, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    // Some network intermediaries (proxies, tethering setups) handle HTTP/2 streams poorly --
    // connection succeeds but the response body never arrives. HTTP/1.1 is more universally
    // well-behaved, at the cost of not multiplexing (irrelevant for a single download).
    .protocols(listOf(Protocol.HTTP_1_1))
    .build()

// Retry only bails after this many consecutive attempts that make zero forward progress.
// As long as bytes keep arriving (even slowly, even in small chunks between stalls), it
// keeps going indefinitely.
private const val MAX_STALLED_ATTEMPTS = 25

/**
 * Downloads the best available audio stream for a YouTube video and writes it to
 * [destination] as-is (no re-encoding -- see AudioFiles.kt: Android has no built-in MP3
 * encoder, so this is YouTube's native AAC/Opus audio saved under a .mp3 filename; it
 * still plays fine via MediaPlayer, which sniffs the real format rather than trusting
 * the extension).
 *
 * The transfer is resumable: it writes to a `<name>.part` file and, whenever the connection
 * stalls or drops, reconnects with a `Range:` header and continues from the last byte
 * written. It only fails if it cannot make any progress at all for [MAX_STALLED_ATTEMPTS]
 * attempts in a row.
 */
suspend fun downloadYouTubeAudio(videoUrl: String, destination: File): Result<Unit> = withContext(Dispatchers.IO) {
    try {
        Log.d(TAG, "resolving audio stream")
        var streamUrl = resolveAudioStreamUrl(videoUrl).getOrElse { return@withContext Result.failure(it) }

        destination.parentFile?.mkdirs()
        val part = File(destination.parentFile, destination.name + ".part")
        part.delete() // start clean; we don't resume across separate calls

        var downloaded = 0L
        var total = -1L
        var stalledAttempts = 0

        while (true) {
            val roundStart = downloaded
            var cleanFinish = false
            try {
                val request = Request.Builder()
                    .url(streamUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://www.youtube.com/")
                    .header("Range", "bytes=$downloaded-")
                    .build()
                client.newCall(request).execute().use { response ->
                    val body = response.body

                    // 416 = the server has nothing past what we already hold -> we're done.
                    if (response.code == 416) {
                        if (total < 0) total = downloaded
                        cleanFinish = true
                        return@use
                    }
                    if (!response.isSuccessful || body == null) {
                        throw IOException("HTTP ${response.code}")
                    }

                    // Server ignored our Range and is sending the whole file -- restart.
                    if (downloaded > 0L && response.code == 200) {
                        Log.d(TAG, "server ignored Range, restarting from 0")
                        downloaded = 0L
                        part.delete()
                    }

                    // Work out the full size if we can (Content-Range wins; else Content-Length).
                    val contentRange = response.header("Content-Range")
                    if (contentRange != null) {
                        contentRange.substringAfter('/', "").toLongOrNull()?.let { total = it }
                    } else if (total < 0) {
                        val len = body.contentLength()
                        if (len >= 0) total = downloaded + len
                    }

                    FileOutputStream(part, /* append = */ downloaded > 0L).use { output ->
                        val buf = ByteArray(64 * 1024)
                        body.byteStream().use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                downloaded += n
                            }
                        }
                    }
                    // Reached the end of this response's body without an exception.
                    cleanFinish = true
                }
            } catch (e: IOException) {
                Log.w(TAG, "transfer interrupted at $downloaded" +
                    (if (total > 0) " / $total" else "") + " bytes: ${e.javaClass.simpleName}: ${e.message}")
            }

            val madeProgress = downloaded > roundStart

            // Completion: we've reached the known total, or the length is unknown and the
            // stream ended cleanly (our only possible "done" signal in that case).
            if (total in 1..downloaded) break
            if (total < 0 && cleanFinish && (madeProgress || downloaded > 0L)) break

            if (madeProgress) {
                // Still bytes to fetch, but we're advancing -- keep going, no penalty.
                stalledAttempts = 0
                Log.d(TAG, "resuming from $downloaded" + (if (total > 0) " / $total" else "") + " bytes")
            } else {
                stalledAttempts++
                if (stalledAttempts >= MAX_STALLED_ATTEMPTS) {
                    part.delete()
                    return@withContext Result.failure(
                        Exception("Download stalled at $downloaded bytes after $stalledAttempts attempts")
                    )
                }
                delay(minOf(2000L * stalledAttempts, 15_000L))
                // A stalled stream URL may simply have expired -- re-resolve every few tries.
                if (stalledAttempts % 3 == 0) {
                    resolveAudioStreamUrl(videoUrl).onSuccess {
                        Log.d(TAG, "re-resolved stream URL")
                        streamUrl = it
                    }
                }
            }
        }

        if (part.length() == 0L) {
            part.delete()
            return@withContext Result.failure(Exception("Downloaded 0 bytes"))
        }
        destination.delete()
        if (!part.renameTo(destination)) {
            part.copyTo(destination, overwrite = true)
            part.delete()
        }
        Log.d(TAG, "done: ${destination.length()} bytes")
        // A replaced mp3 makes a synced song's timings stale -- let on-device sync catch up.
        com.songerizer.lyricsync.LyricSyncJobs.nudge()
        Result.success(Unit)
    } catch (e: LinkageError) {
        Log.e(TAG, "LinkageError during download", e)
        Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
    } catch (e: Exception) {
        Log.e(TAG, "Exception during download", e)
        Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
    }
}

/**
 * Resolves a YouTube watch URL to a direct googlevideo.com audio-stream URL.
 *
 * Goes through the raw StreamExtractor (rather than the StreamInfo.getInfo() convenience
 * method) because StreamInfo swallows the real per-stream-type exception and just throws a
 * generic "could not get any stream" message.
 */
private fun resolveAudioStreamUrl(videoUrl: String): Result<String> = try {
    ensureInitialized()
    val extractor = ServiceList.YouTube.getStreamExtractor(videoUrl)
    extractor.fetchPage()
    val audioStream = extractor.audioStreams
        .filter { it.averageBitrate > 0 }
        .maxByOrNull { it.averageBitrate }
        ?: extractor.audioStreams.firstOrNull()
    if (audioStream == null) {
        Result.failure(Exception("No audio stream found for this video"))
    } else {
        // googlevideo.com's CDN silently hangs requests that don't look like a real
        // player/browser -- the caller adds User-Agent/Referer headers to every request.
        Result.success(audioStream.content)
    }
} catch (e: LinkageError) {
    Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
} catch (e: Exception) {
    Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
}
