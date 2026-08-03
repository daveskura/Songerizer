package com.songerizer.ml

import android.content.Context
import java.text.Normalizer

/**
 * BERT-style basic + WordPiece tokenizer, matching the uncased vocab shipped with
 * all-MiniLM-L6-v2 (see assets/minilm/vocab.txt) so token ids line up with the ONNX model.
 */
class WordPieceTokenizer private constructor(private val vocab: Map<String, Int>) {

    data class Encoding(val inputIds: LongArray, val attentionMask: LongArray, val tokenTypeIds: LongArray)

    private val clsId = vocab.getValue("[CLS]")
    private val sepId = vocab.getValue("[SEP]")
    private val unkId = vocab.getValue("[UNK]")

    fun encode(text: String, maxSeqLength: Int): Encoding {
        val wordPieces = mutableListOf<String>()
        for (token in basicTokenize(text)) {
            wordPieces.addAll(wordpieceSplit(token))
        }
        val maxTokens = (maxSeqLength - 2).coerceAtLeast(0)
        val truncated = if (wordPieces.size > maxTokens) wordPieces.subList(0, maxTokens) else wordPieces

        val ids = LongArray(truncated.size + 2)
        ids[0] = clsId.toLong()
        truncated.forEachIndexed { i, piece -> ids[i + 1] = (vocab[piece] ?: unkId).toLong() }
        ids[ids.size - 1] = sepId.toLong()

        return Encoding(
            inputIds = ids,
            attentionMask = LongArray(ids.size) { 1L },
            tokenTypeIds = LongArray(ids.size) { 0L }
        )
    }

    private fun basicTokenize(text: String): List<String> {
        val cleaned = cleanText(text)
        val tokens = mutableListOf<String>()
        for (rawToken in cleaned.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }) {
            val lower = stripAccents(rawToken.lowercase())
            tokens.addAll(splitOnPunctuation(lower))
        }
        return tokens
    }

    private fun cleanText(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            val code = c.code
            if (code == 0 || code == 0xFFFD || isControl(c)) continue
            sb.append(if (isWhitespace(c)) ' ' else c)
        }
        return sb.toString()
    }

    private fun stripAccents(text: String): String {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(normalized.length)
        for (c in normalized) {
            if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) sb.append(c)
        }
        return sb.toString()
    }

    private fun splitOnPunctuation(text: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        for (c in text) {
            if (isPunctuation(c)) {
                if (current.isNotEmpty()) {
                    result.add(current.toString())
                    current.clear()
                }
                result.add(c.toString())
            } else {
                current.append(c)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    private fun wordpieceSplit(token: String): List<String> {
        if (token.length > MAX_INPUT_CHARS_PER_WORD) return listOf("[UNK]")

        val subTokens = mutableListOf<String>()
        var start = 0
        while (start < token.length) {
            var end = token.length
            var matched: String? = null
            while (start < end) {
                var candidate = token.substring(start, end)
                if (start > 0) candidate = "##$candidate"
                if (vocab.containsKey(candidate)) {
                    matched = candidate
                    break
                }
                end--
            }
            if (matched == null) return listOf("[UNK]")
            subTokens.add(matched)
            start = end
        }
        return subTokens
    }

    private fun isWhitespace(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\r' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()

    private fun isControl(c: Char): Boolean {
        if (c == '\t' || c == '\n' || c == '\r') return false
        val type = Character.getType(c)
        return type == Character.CONTROL.toInt() || type == Character.FORMAT.toInt()
    }

    private fun isPunctuation(c: Char): Boolean {
        val code = c.code
        if (code in 33..47 || code in 58..64 || code in 91..96 || code in 123..126) return true
        return when (Character.getType(c)) {
            Character.CONNECTOR_PUNCTUATION.toInt(),
            Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(),
            Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
            Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt() -> true
            else -> false
        }
    }

    companion object {
        private const val MAX_INPUT_CHARS_PER_WORD = 200
        private val WHITESPACE_REGEX = Regex(" ")

        fun fromAssets(context: Context, assetPath: String = "minilm/vocab.txt"): WordPieceTokenizer {
            val vocab = HashMap<String, Int>()
            context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEachIndexed { index, line -> vocab[line.trim()] = index }
            }
            return WordPieceTokenizer(vocab)
        }
    }
}
