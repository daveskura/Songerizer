package com.songerizer.data.local

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Rough on-device BPM estimate, stored as its own standalone song metric (tempo_bpm) -- not
 * currently used by any of Kasem/Einstein's dynamic playlists (see DynamicPlaylists, whose
 * "Wordy"/"Less Wordy" playlists are driven by word density instead). Decodes up to
 * [MAX_ANALYSIS_SECONDS] of the mp3 with the same MediaExtractor/MediaCodec loop as
 * findPeakAmplitude/boostAudioGain (MainActivity.kt), downmixes to mono, reduces that to a
 * coarse energy-onset envelope, and autocorrelates the envelope to find its dominant beat period.
 *
 * This is deliberately simple -- no octave-error correction, no spectral onset detection, no
 * genre-specific tuning -- good enough to sort "fast" from "slow", not a claim of precise BPM.
 */
object TempoDetector {

    private const val MAX_ANALYSIS_SECONDS = 60
    private const val FALLBACK_SAMPLE_RATE_HZ = 44100
    private const val FALLBACK_CHANNEL_COUNT = 1

    // Onset-envelope frame size: coarse enough that the autocorrelation below only has to
    // search a few dozen lags, fine enough to resolve beat periods well above the BPM range.
    private const val FRAME_SIZE = 1024
    private const val MIN_BPM = 60.0
    private const val MAX_BPM = 200.0

    // Raw energy-onset autocorrelation is systematically biased toward short lags: a real
    // quarter-note beat's subdivisions (eighth notes, hi-hat hits, etc.) repeat twice as often,
    // so their lag accumulates a comparable or larger correlation sum just from having more
    // terms -- the plain argmax over lags tends to lock onto double (or triple) the actual
    // tempo. A shorter lag has to beat the best longer-lag (slower) candidate found so far by
    // this margin to be preferred, which biases the search toward the true beat period instead
    // of its subdivisions.
    private const val OCTAVE_PREFERENCE_MARGIN = 1.15

    /** Returns null if the file can't be decoded, or no beat period is found in [MIN_BPM, MAX_BPM]. */
    fun detect(file: File): Double? {
        val (samples, sampleRateHz) = decodeMono(file) ?: return null
        if (samples.size < FRAME_SIZE * 4 || sampleRateHz <= 0) return null

        val envelope = onsetEnvelope(samples)
        if (envelope.size < 4) return null

        val frameRateHz = sampleRateHz.toDouble() / FRAME_SIZE
        val minLag = (60.0 / MAX_BPM * frameRateHz).roundToInt().coerceAtLeast(1)
        val maxLag = (60.0 / MIN_BPM * frameRateHz).roundToInt().coerceAtMost(envelope.size - 1)
        if (minLag >= maxLag) return null

        // Walk from the slowest lag (longest period) to the fastest so ties -- and near-ties --
        // resolve toward the slower reading; see OCTAVE_PREFERENCE_MARGIN.
        var bestLag = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in maxLag downTo minLag) {
            var score = 0.0
            for (i in lag until envelope.size) score += envelope[i] * envelope[i - lag]
            if (score > bestScore * OCTAVE_PREFERENCE_MARGIN) {
                bestScore = score
                bestLag = lag
            }
        }
        if (bestLag <= 0) return null
        return 60.0 * frameRateHz / bestLag
    }

    // Half-wave-rectified frame-to-frame energy increase -- a standard, simple "onset strength"
    // signal: beats show up as jumps in energy, not just loud frames in general.
    private fun onsetEnvelope(samples: ShortArray): DoubleArray {
        val frameCount = samples.size / FRAME_SIZE
        val energies = DoubleArray(frameCount)
        for (f in 0 until frameCount) {
            var sumOfSquares = 0.0
            val base = f * FRAME_SIZE
            for (i in 0 until FRAME_SIZE) {
                val s = samples[base + i].toDouble()
                sumOfSquares += s * s
            }
            energies[f] = sqrt(sumOfSquares / FRAME_SIZE)
        }
        val novelty = DoubleArray(frameCount)
        for (f in 1 until frameCount) {
            novelty[f] = (energies[f] - energies[f - 1]).coerceAtLeast(0.0)
        }
        return novelty
    }

    /** Decodes the first [MAX_ANALYSIS_SECONDS] of [file]'s audio track to mono 16-bit PCM. */
    private fun decodeMono(file: File): Pair<ShortArray, Int>? {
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
            } else FALLBACK_CHANNEL_COUNT
            val maxMonoSamples = sampleRate.toLong() * MAX_ANALYSIS_SECONDS

            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            decoder.configure(format, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var extractorDone = false
            var decoderDone = false
            val mono = ShortArray(maxMonoSamples.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            var monoCount = 0

            while (!decoderDone && monoCount < mono.size) {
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
                        while (i < remaining && monoCount < mono.size) {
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

            decoder.stop()
            decoder.release()
            mono.copyOf(monoCount) to sampleRate
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }
}
