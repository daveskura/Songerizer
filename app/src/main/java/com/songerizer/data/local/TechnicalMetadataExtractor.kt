package com.songerizer.data.local

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File

data class TechnicalAudioProperties(
    val bitrateKbps: Int?,
    val sampleRateHz: Int?,
    val channels: Int?,
    val durationMs: Long?,
    val fileSizeBytes: Long
)

/**
 * Reads bitrate/sample rate/channels/duration/file size straight off an mp3's own container +
 * headers -- no decoding, no network -- so the whole library can be processed in one local pass
 * (see AdminScreen's "Enrich song metadata" section) instead of needing the rate-limited Claude
 * batch that descriptive tags (genre/album/year/etc., see DescriptiveTagFetcher) require.
 */
object TechnicalMetadataExtractor {

    fun extract(file: File): TechnicalAudioProperties {
        val fileSize = file.length()
        val (bitrateKbps, durationMs) = readBitrateAndDuration(file)
        val (sampleRateHz, channels) = readSampleRateAndChannels(file)
        return TechnicalAudioProperties(bitrateKbps, sampleRateHz, channels, durationMs, fileSize)
    }

    // MediaMetadataRetriever only implements Closeable from API 29 (minSdk here is 25), so it's
    // released manually in a finally block rather than via .use {} -- same reasoning as the
    // manual MediaExtractor.release() calls in findPeakAmplitude/boostAudioGain.
    private fun readBitrateAndDuration(file: File): Pair<Int?, Long?> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            (bitrateBps?.let { it / 1000 }) to durationMs
        } catch (_: Exception) {
            null to null
        } finally {
            retriever.release()
        }
    }

    private fun readSampleRateAndChannels(file: File): Pair<Int?, Int?> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    audioFormat = format
                    break
                }
            }
            val format = audioFormat ?: return null to null
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else null
            val channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else null
            sampleRate to channelCount
        } catch (_: Exception) {
            null to null
        } finally {
            extractor.release()
        }
    }
}
