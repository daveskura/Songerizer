package com.songerizer.lyricsync

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder

/**
 * Decodes a whole song file to what Whisper wants: 16 kHz mono float PCM in [-1, 1]. Same
 * MediaExtractor/MediaCodec loop as TempoDetector, but resampled as it goes (averaging the source
 * samples that fall in each output sample -- a cheap low-pass that keeps cymbals from aliasing
 * down into the vocal range), so a 5-minute song is ~19 MB of floats rather than ~50 MB of
 * 44.1 kHz stereo.
 */
object PcmDecoder {
    const val SAMPLE_RATE = 16_000

    class Decoded(val samples: FloatArray, val durationSeconds: Double)

    fun decode(file: File, shouldStop: () -> Boolean = { false }): Decoded {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("no audio track in ${file.name}")
            extractor.selectTrack(track)
            val inputFormat = extractor.getTrackFormat(track)

            var sourceRate = inputFormat.optInt(MediaFormat.KEY_SAMPLE_RATE, 44_100)
            var channels = inputFormat.optInt(MediaFormat.KEY_CHANNEL_COUNT, 2)
            var floatPcm = false

            val decoder = MediaCodec.createDecoderByType(inputFormat.getString(MediaFormat.KEY_MIME)!!)
            val out = FloatGrowable(SAMPLE_RATE * 240)
            // Resampler state: sum/count of source frames for the output sample being built.
            var sourcePos = 0L
            var acc = 0.0
            var accCount = 0
            try {
                decoder.configure(inputFormat, null, null, 0)
                decoder.start()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone) {
                    if (shouldStop()) throw InterruptedException("stopped")
                    if (!inputDone) {
                        val inIndex = decoder.dequeueInputBuffer(1_000)
                        if (inIndex >= 0) {
                            val size = extractor.readSampleData(decoder.getInputBuffer(inIndex)!!, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = decoder.dequeueOutputBuffer(info, 1_000)
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = decoder.outputFormat
                        sourceRate = f.optInt(MediaFormat.KEY_SAMPLE_RATE, sourceRate)
                        channels = f.optInt(MediaFormat.KEY_CHANNEL_COUNT, channels)
                        floatPcm = f.optInt(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) ==
                            AudioFormat.ENCODING_PCM_FLOAT
                        continue
                    }
                    if (outIndex < 0) continue
                    if (info.size > 0) {
                        val buf = decoder.getOutputBuffer(outIndex)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.order(ByteOrder.LITTLE_ENDIAN)
                        val frameValues = if (floatPcm) {
                            val fb = buf.asFloatBuffer(); FloatArray(fb.remaining()).also { fb.get(it) }
                        } else {
                            val sb = buf.asShortBuffer(); FloatArray(sb.remaining()) { sb.get(it) / 32768f }
                        }
                        var i = 0
                        while (i + channels <= frameValues.size) {
                            var sum = 0f
                            for (c in 0 until channels) sum += frameValues[i + c]
                            acc += sum / channels
                            accCount++
                            sourcePos++
                            // Emit every output sample whose source interval this frame completes.
                            while (sourcePos * SAMPLE_RATE >= (out.size + 1L) * sourceRate) {
                                out.add((acc / accCount).toFloat())
                                acc = 0.0
                                accCount = 0
                                if (sourcePos * SAMPLE_RATE < (out.size + 1L) * sourceRate) break
                                // Upsampling (source < 16 kHz): repeat the last value.
                                acc = out.last().toDouble(); accCount = 1
                            }
                            i += channels
                        }
                    }
                    decoder.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            } finally {
                runCatching { decoder.stop() }
                decoder.release()
            }
            val samples = out.toArray()
            return Decoded(samples, samples.size.toDouble() / SAMPLE_RATE)
        } finally {
            extractor.release()
        }
    }

    private fun MediaFormat.optInt(key: String, default: Int) = if (containsKey(key)) getInteger(key) else default

    private class FloatGrowable(initial: Int) {
        private var data = FloatArray(initial)
        var size = 0
            private set

        fun add(v: Float) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }

        fun last(): Float = data[size - 1]
        fun toArray(): FloatArray = data.copyOf(size)
    }
}
