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

        fun load(context: Context): MiniLmEmbedder {
            val env = OrtEnvironment.getEnvironment()
            val modelBytes = context.assets.open(MODEL_ASSET_PATH).use { it.readBytes() }
            val session = env.createSession(modelBytes, OrtSession.SessionOptions())
            val tokenizer = WordPieceTokenizer.fromAssets(context)
            return MiniLmEmbedder(env, session, tokenizer)
        }
    }
}
