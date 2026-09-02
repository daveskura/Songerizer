package com.songerizer.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.LongBuffer
import kotlin.math.sqrt

/**
 * Runs all-MiniLM-L6-v2 (see assets/minilm/) fully on-device to turn free text into the same
 * 384-dim, L2-normalized sentence embedding that batch_processing/pop_embeddings_all-MiniLM-L6-v2.py
 * used to populate song_vectors, so results are directly comparable via cosine/L2 distance.
 */
class MiniLmEmbedder private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val tokenizer: WordPieceTokenizer
) : AutoCloseable {

    /**
     * Builds the same "Title/Artist/Key/Capo + chunked lyrics" text that
     * batch_processing/pop_embeddings_all-MiniLM-L6-v2.py embeds for each song, then mean-pools
     * the per-chunk embeddings into one normalized vector -- so a song saved on-device lands in
     * the same vector space as songs embedded by the offline script, and Einstein search can
     * find it immediately instead of only after the next batch run.
     */
    fun embedSong(
        title: String,
        artist: String?,
        songKey: String?,
        capo: String?,
        content: String?,
        genre: String? = null,
        album: String? = null,
        year: Int? = null,
        composer: String? = null,
        albumArtist: String? = null,
        durationMs: Long? = null
    ): FloatArray {
        val header = buildSongHeader(title, artist, songKey, capo, genre, album, year, composer, albumArtist, durationMs)
        val lyricsClean = stripChords(content ?: "")
        val chunks = if (lyricsClean.isEmpty()) {
            listOf(header)
        } else {
            chunkWords(lyricsClean).map { "$header\nLyrics excerpt:\n$it" }
        }
        return meanPoolAndNormalizeVectors(chunks.map(::embed))
    }

    fun embed(text: String): FloatArray {
        val encoding = tokenizer.encode(text, MAX_SEQ_LENGTH)
        val shape = longArrayOf(1, encoding.inputIds.size.toLong())

        OnnxTensor.createTensor(env, LongBuffer.wrap(encoding.inputIds), shape).use { inputIds ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(encoding.attentionMask), shape).use { attentionMask ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(encoding.tokenTypeIds), shape).use { tokenTypeIds ->
                    val inputs = mapOf(
                        "input_ids" to inputIds,
                        "attention_mask" to attentionMask,
                        "token_type_ids" to tokenTypeIds
                    )
                    session.run(inputs).use { results ->
                        @Suppress("UNCHECKED_CAST")
                        val lastHiddenState = results[0].value as Array<Array<FloatArray>>
                        return meanPoolAndNormalize(lastHiddenState[0], encoding.attentionMask)
                    }
                }
            }
        }
    }

    private fun meanPoolAndNormalize(tokenEmbeddings: Array<FloatArray>, attentionMask: LongArray): FloatArray {
        val pooled = FloatArray(EMBED_DIM)
        var maskSum = 0f
        for (i in tokenEmbeddings.indices) {
            val weight = attentionMask[i].toFloat()
            if (weight == 0f) continue
            maskSum += weight
            val tokenEmbedding = tokenEmbeddings[i]
            for (d in 0 until EMBED_DIM) pooled[d] += tokenEmbedding[d] * weight
        }
        val denom = if (maskSum > 0f) maskSum else 1f
        for (d in 0 until EMBED_DIM) pooled[d] /= denom

        var normSq = 0f
        for (d in 0 until EMBED_DIM) normSq += pooled[d] * pooled[d]
        val norm = sqrt(normSq)
        if (norm > 0f) for (d in 0 until EMBED_DIM) pooled[d] /= norm
        return pooled
    }

    private fun meanPoolAndNormalizeVectors(vectors: List<FloatArray>): FloatArray {
        val mean = FloatArray(EMBED_DIM)
        for (v in vectors) for (d in 0 until EMBED_DIM) mean[d] += v[d]
        for (d in 0 until EMBED_DIM) mean[d] /= vectors.size

        var normSq = 0f
        for (d in 0 until EMBED_DIM) normSq += mean[d] * mean[d]
        val norm = sqrt(normSq)
        if (norm > 0f) for (d in 0 until EMBED_DIM) mean[d] /= norm
        return mean
    }

    // Genre/album/year/composer/album-artist come from Claude-fetched descriptive tags (see
    // DescriptiveTagFetcher/SongRepository.updateDescriptiveTags), and Length from the mp3's
    // own header (see TechnicalMetadataExtractor) -- all included here because they carry real
    // semantic signal for search. The other technical audio properties (bitrate, sample rate,
    // channels, file size) and catalog-position fields (track/disc number) are deliberately
    // NOT embedded -- they're not descriptive of a song's content, just noise for a semantic
    // vector.
    //
    // This header format must stay in lockstep with build_header() in
    // batch_processing/pop_embeddings_all-MiniLM-L6-v2.py -- same fields, same order -- so
    // on-device and offline-batch embeddings land in the same vector space.
    private fun buildSongHeader(
        title: String,
        artist: String?,
        songKey: String?,
        capo: String?,
        genre: String?,
        album: String?,
        year: Int?,
        composer: String?,
        albumArtist: String?,
        durationMs: Long?
    ): String {
        val lines = mutableListOf("Title: $title")
        if (!artist.isNullOrEmpty()) lines.add("Artist: $artist")
        if (!songKey.isNullOrEmpty()) lines.add("Key: $songKey")
        if (!capo.isNullOrEmpty()) lines.add("Capo: $capo")
        if (!genre.isNullOrEmpty()) lines.add("Genre: $genre")
        if (!album.isNullOrEmpty()) lines.add("Album: $album")
        if (year != null && year > 0) lines.add("Year: $year")
        if (!composer.isNullOrEmpty()) lines.add("Composer: $composer")
        if (!albumArtist.isNullOrEmpty() && !albumArtist.equals(artist, ignoreCase = true)) {
            lines.add("Album artist: $albumArtist")
        }
        if (durationMs != null && durationMs > 0) lines.add("Length: ${formatDuration(durationMs)}")
        return lines.joinToString("\n")
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = durationMs / 1000
        return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
    }

    // Matches [C], [G7], [Am7], etc. -- MiniLM wasn't trained on chord markup, so stripping it
    // keeps embeddings comparable to the offline script's (see pop_embeddings' strip_chords).
    private fun stripChords(text: String): String {
        var cleaned = Regex("\\[[^]]*]").replace(text, "")
        cleaned = cleaned.replace(Regex("[ \\t]{2,}"), " ")
        cleaned = cleaned.replace(Regex("\\n{3,}"), "\n\n")
        return cleaned.trim()
    }

    // Overlapping ~150-word windows, matching pop_embeddings' chunk_words, so long lyrics
    // aren't silently truncated at MiniLM's 256-token limit.
    private fun chunkWords(text: String, chunkSize: Int = CHUNK_SIZE_WORDS, overlap: Int = CHUNK_OVERLAP_WORDS): List<String> {
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size <= chunkSize) return if (text.isNotEmpty()) listOf(text) else emptyList()

        val chunks = mutableListOf<String>()
        var start = 0
        while (start < words.size) {
            val end = minOf(start + chunkSize, words.size)
            chunks.add(words.subList(start, end).joinToString(" "))
            if (end >= words.size) break
            start = end - overlap
        }
        return chunks
    }

    override fun close() {
        session.close()
    }

    companion object {
        private const val MODEL_ASSET_PATH = "minilm/model_quantized.onnx"

        // sentence-transformers/all-MiniLM-L6-v2's own config caps sequences at 256 tokens
        // (longer than BERT's 512 max is never used for this model) -- matched here so a
        // long free-form prompt truncates the same way the batch embedding script would.
        private const val MAX_SEQ_LENGTH = 256
        private const val EMBED_DIM = 384
        private const val CHUNK_SIZE_WORDS = 150
        private const val CHUNK_OVERLAP_WORDS = 30

        fun load(context: Context): MiniLmEmbedder {
            val env = OrtEnvironment.getEnvironment()
            val modelBytes = context.assets.open(MODEL_ASSET_PATH).use { it.readBytes() }
            val session = env.createSession(modelBytes, OrtSession.SessionOptions())
            val tokenizer = WordPieceTokenizer.fromAssets(context)
            return MiniLmEmbedder(env, session, tokenizer)
        }
    }
}
