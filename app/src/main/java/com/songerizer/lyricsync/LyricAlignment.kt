package com.songerizer.lyricsync

import java.security.MessageDigest

/**
 * The lyric-to-audio matching half of lyric sync, ported line for line from align_lyrics.py so
 * the tablet and the PC script produce the same word_timings JSON (see that script's docstring
 * for the format and the reasoning behind each step). Pure Kotlin -- no Android or org.json -- so
 * LyricAlignmentTest can check it against the Python version on the PC.
 *
 *  1. [tokenizeLyrics]: the written lyric words, with chords/tabs/section labels skipped, each
 *     keeping its character offsets into the song's content.
 *  2. (WhisperNative transcribes the audio into [HeardWord]s.)
 *  3. [align] + [dropOutliers] + [assignTimes]: trust the written lyrics for the words and
 *     Whisper only for the timing.
 *  4. [toJson]: the songs.word_timings JSON.
 */
object LyricAlignment {

    /** A written lyric word: text, [s, e) offsets into content, 0-based line, and its timing once assigned. */
    class LyricWord(val w: String, val s: Int, val e: Int, val line: Int) {
        var t: Double? = null
        var te: Double? = null
        var m: Int = 0
    }

    /** A word Whisper heard, with start/end in seconds. */
    data class HeardWord(val w: String, val t: Double, val te: Double)

    private val CHORD_RE = Regex("""\[[^\]]*\]""")
    private val SECTION_RE = Regex(
        """^\s*[\[(]?\s*(chorus|verse|bridge|intro|outro|solo|pre-?chorus|instrumental|interlude|""" +
            """refrain|coda|tag|ending|repeat|riff)\b[^a-zA-Z]*([a-zA-Z]*\s*\d*)?[\])]?\s*:?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val SECTION_PREFIX_RE = Regex("""^\s*(chorus|verse\s*\d*|bridge|refrain|pre-?chorus)\s*:""", RegexOption.IGNORE_CASE)
    private val TAB_LINE_RE = Regex("""^\s*[EADGBe]\s*[{|]""")
    private val BARE_CHORD_RE = Regex("""[A-G][#b]?(m|maj|min|dim|aug|sus|add)?\d*(/[A-G][#b]?)?""")
    private val REPEAT_MARK_RE = Regex("""x\d+""", RegexOption.IGNORE_CASE)
    private val CHORD_EXTRA_RE = Regex("""[\d#/]""")
    private const val MIN_SIM = 0.7 // word similarity needed to count as a match

    private fun isWordChar(c: Char) =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '\'' || c == '’' || c == '-'

    private fun isTabLine(line: String) = "---" in line || "|" in line || TAB_LINE_RE.containsMatchIn(line)

    fun lyricsSha(content: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(content.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(12)
    }

    fun norm(word: String): String = buildString {
        for (c in word.lowercase()) if (c in 'a'..'z' || c in '0'..'9') append(c)
    }

    fun tokenizeLyrics(content: String): List<LyricWord> {
        val words = mutableListOf<LyricWord>()
        var offset = 0
        content.split("\n").forEachIndexed { lineNo, line ->
            val lineStart = offset
            offset += line.length + 1
            if (isTabLine(line) || SECTION_RE.containsMatchIn(CHORD_RE.replace(line, ""))) return@forEachIndexed
            var i = SECTION_PREFIX_RE.find(line)?.range?.last?.plus(1) ?: 0
            val lineWords = mutableListOf<LyricWord>()
            val cur = StringBuilder()
            var curStart = -1
            var curEnd = -1
            while (i <= line.length) {
                val ch = if (i < line.length) line[i] else ' '
                if (ch == '[') {
                    val close = line.indexOf(']', i)
                    if (close != -1) {
                        i = close + 1
                        continue
                    }
                }
                if (isWordChar(ch)) {
                    if (curStart == -1) curStart = i
                    cur.append(ch)
                    curEnd = i + 1
                } else if (cur.isNotEmpty()) {
                    val text = cur.toString().trim('\'', '’', '-')
                    if (text.any { it.isLetter() } && !REPEAT_MARK_RE.matches(text)) {
                        lineWords.add(LyricWord(text, lineStart + curStart, lineStart + curEnd, lineNo))
                    }
                    cur.clear()
                    curStart = -1
                    curEnd = -1
                }
                i++
            }
            // Drop chord-only lines written without brackets ("D7   Am7   G"), and chord tokens
            // with a digit, sharp or slash elsewhere ("D7", "G/B") -- those are never sung words.
            val chordish = lineWords.count { BARE_CHORD_RE.matches(it.w) }
            if (lineWords.isNotEmpty() && chordish * 2 >= lineWords.size) return@forEachIndexed
            lineWords.filterTo(words) { !(BARE_CHORD_RE.matches(it.w) && CHORD_EXTRA_RE.containsMatchIn(it.w)) }
        }
        return words
    }

    /**
     * Parses WhisperNative.transcribeWords output -- one word per line: segment t0, t1, the DTW
     * time of its first and last text token (-1 if none), text; centiseconds -- into heard words.
     *
     * A word's start is the DTW time of the previous word's last token, as faster-whisper does
     * (a token's DTW time marks where it ends; using a word's own first token runs ~0.4 s late).
     * That falls back to the word's own first token after a gap (> 1 s: a new phrase, or a new
     * 30 s window), and to the plain segment times when DTW gave nothing.
     */
    fun heardFromWhisper(raw: String): List<HeardWord> {
        val words = mutableListOf<HeardWord>()
        var prevEnd: Double? = null
        for (line in raw.lineSequence()) {
            val f = line.split('\t', limit = 5)
            if (f.size < 5) continue
            val t0 = f[0].toLongOrNull() ?: continue
            val t1 = f[1].toLongOrNull() ?: continue
            val firstDtw = f[2].toLongOrNull() ?: -1
            val lastDtw = f[3].toLongOrNull() ?: -1
            if (firstDtw < 0 || lastDtw < 0) {
                words.add(HeardWord(f[4], t0 / 100.0, t1 / 100.0))
                continue
            }
            val first = firstDtw / 100.0
            val last = lastDtw / 100.0
            val p = prevEnd
            val start = if (p != null && p <= first && first - p < 1.0) p else first
            words.add(HeardWord(f[4], start, maxOf(last, start)))
            prevEnd = last
        }
        return splitHeard(words)
    }

    /** Whisper output -> heard words, splitting glued words ("gonna-be") so each piece can match. */
    fun splitHeard(raw: List<HeardWord>): List<HeardWord> = raw.flatMap { h ->
        h.w.trim().split(Regex("""[\s-]+""")).filter { norm(it).isNotEmpty() }
            .map { HeardWord(it, round2(h.t), round2(h.te)) }
    }

    /** Python's difflib.SequenceMatcher(None, a, b).ratio() (no autojunk at word lengths). */
    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        var matches = 0
        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, a.length, 0, b.length))
        while (stack.isNotEmpty()) {
            val (alo, ahi, blo, bhi) = stack.removeLast()
            // find_longest_match: earliest in a, then earliest in b, among the longest.
            var besti = alo
            var bestj = blo
            var bestSize = 0
            var j2len = IntArray(b.length + 1)
            for (i in alo until ahi) {
                val newJ2len = IntArray(b.length + 1)
                for (j in blo until bhi) {
                    if (a[i] != b[j]) continue
                    val k = (if (j > 0) j2len[j - 1] else 0) + 1
                    newJ2len[j] = k
                    if (k > bestSize) {
                        besti = i - k + 1
                        bestj = j - k + 1
                        bestSize = k
                    }
                }
                j2len = newJ2len
            }
            if (bestSize > 0) {
                matches += bestSize
                if (alo < besti && blo < bestj) stack.addLast(intArrayOf(alo, besti, blo, bestj))
                if (besti + bestSize < ahi && bestj + bestSize < bhi) {
                    stack.addLast(intArrayOf(besti + bestSize, ahi, bestj + bestSize, bhi))
                }
            }
        }
        return 2.0 * matches / (a.length + b.length)
    }

    /**
     * Weighted LCS: the in-order pairing of lyric and heard words with the most total similarity,
     * counting only pairs >= MIN_SIM. Returns, per lyric word, the index of its heard word or null.
     */
    fun align(lyricNorm: List<String>, heardNorm: List<String>): Array<Int?> {
        val n = lyricNorm.size
        val m = heardNorm.size
        val simCache = HashMap<Pair<String, String>, Double>()
        fun sim(a: String, b: String): Double =
            if (a == b) 1.0 else simCache.getOrPut(a to b) { similarity(a, b) }

        val score = Array(n + 1) { DoubleArray(m + 1) }
        for (i in 1..n) {
            val a = lyricNorm[i - 1]
            val row = score[i]
            val prev = score[i - 1]
            for (j in 1..m) {
                var best = if (prev[j] >= row[j - 1]) prev[j] else row[j - 1]
                val s = sim(a, heardNorm[j - 1])
                if (s >= MIN_SIM && prev[j - 1] + s > best) best = prev[j - 1] + s
                row[j] = best
            }
        }
        val match = arrayOfNulls<Int>(n)
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            val s = sim(lyricNorm[i - 1], heardNorm[j - 1])
            if (s >= MIN_SIM && kotlin.math.abs(score[i][j] - (score[i - 1][j - 1] + s)) < 1e-9) {
                match[i - 1] = j - 1
                i--
                j--
            } else if (score[i][j] == score[i - 1][j]) {
                i--
            } else {
                j--
            }
        }
        return match
    }

    private const val MAX_LINE_SPREAD = 10.0 // seconds a matched word may sit from its line's median
    private const val MAX_INTERP_STEP = 1.5  // seconds per word; wider gaps aren't spread evenly
    private const val PACE = 0.4             // assumed seconds per word next to an anchor

    /** Unmatch words far (in time) from the rest of their line's matches -- stray common words. */
    fun dropOutliers(lyrics: List<LyricWord>, match: Array<Int?>, heard: List<HeardWord>) {
        val byLine = LinkedHashMap<Int, MutableList<Int>>()
        match.forEachIndexed { k, j -> if (j != null) byLine.getOrPut(lyrics[k].line) { mutableListOf() }.add(k) }
        for (ks in byLine.values) {
            if (ks.size < 3) continue
            val times = ks.map { heard[match[it]!!].t }.sorted()
            val median = times[times.size / 2]
            for (k in ks) {
                if (kotlin.math.abs(heard[match[k]!!].t - median) > MAX_LINE_SPREAD) match[k] = null
            }
        }
    }

    /** Heard times where matched (m=1), otherwise estimated from the matched neighbours (m=0). */
    fun assignTimes(lyrics: List<LyricWord>, heard: List<HeardWord>, match: Array<Int?>) {
        lyrics.forEachIndexed { k, word ->
            val j = match[k]
            if (j != null) {
                word.t = heard[j].t; word.te = heard[j].te; word.m = 1
            } else {
                word.t = null; word.te = null; word.m = 0
            }
        }
        val anchors = lyrics.indices.filter { lyrics[it].m == 1 }
        if (anchors.isEmpty()) return
        fun set(k: Int, t: Double, te: Double) {
            lyrics[k].t = round2(t); lyrics[k].te = round2(te)
        }
        val first = anchors.first()
        val last = anchors.last()
        for ((n, k) in (first - 1 downTo 0).withIndex()) {
            val t = maxOf(0.0, lyrics[first].t!! - PACE * (n + 1))
            set(k, t, t + PACE)
        }
        for ((n, k) in (last + 1 until lyrics.size).withIndex()) {
            val t = lyrics[last].te!! + PACE * n
            set(k, t, t + PACE)
        }
        for (idx in 0 until anchors.size - 1) {
            val a = anchors[idx]
            val b = anchors[idx + 1]
            val gap = b - a - 1
            if (gap == 0) continue
            val start = lyrics[a].te!!
            var end = lyrics[b].t!!
            if (end < start) end = start
            val step = (end - start) / gap
            if (step <= MAX_INTERP_STEP) {
                for (k in 1..gap) {
                    val t = start + step * (k - 1)
                    set(a + k, t, t + step)
                }
                continue
            }
            // A long gap (instrumental break, or a stretch Whisper missed): words still on the
            // earlier anchor's line follow it at a normal pace; the rest lead into the later anchor.
            val after = (a + 1 until b).filter { lyrics[it].line == lyrics[a].line }
            val before = (a + 1 until b).filter { it !in after }
            after.forEachIndexed { n, k ->
                val t = start + PACE * n
                set(k, t, t + PACE)
            }
            before.reversed().forEachIndexed { n, k ->
                val t = end - PACE * (n + 1)
                set(k, t, t + PACE)
            }
        }
    }

    /** Runs steps 3 on already-tokenized lyrics and heard words; returns the matched share. */
    fun alignWords(lyrics: List<LyricWord>, heard: List<HeardWord>): Double {
        val match = align(lyrics.map { norm(it.w) }, heard.map { norm(it.w) })
        dropOutliers(lyrics, match, heard)
        assignTimes(lyrics, heard, match)
        return if (lyrics.isEmpty()) 0.0 else lyrics.count { it.m == 1 }.toDouble() / lyrics.size
    }

    /** A stretch of the song, in seconds, and how many lyric words should be sung in it. */
    data class TimeWindow(val start: Double, val end: Double, val words: Int = 0)

    /**
     * Where to listen again after a first pass: the time between the matched words around each
     * run of [minWords]+ unmatched lyrics words, if it's at least [minSeconds] long. whisper.cpp
     * can write off a whole 30 s window as "[MUSIC]" when it starts with an instrumental intro,
     * skipping the singing that follows; transcribing just that stretch usually hears it.
     */
    fun missedWindows(
        lyrics: List<LyricWord>,
        durationSeconds: Double,
        minWords: Int = 4,
        minSeconds: Double = 3.0
    ): List<TimeWindow> {
        val windows = mutableListOf<TimeWindow>()
        var i = 0
        while (i < lyrics.size) {
            if (lyrics[i].m == 1) { i++; continue }
            var j = i
            while (j < lyrics.size && lyrics[j].m != 1) j++
            if (j - i >= minWords) {
                val start = (if (i > 0) lyrics[i - 1].te ?: 0.0 else 0.0).coerceAtLeast(0.0)
                val end = (if (j < lyrics.size) lyrics[j].t ?: durationSeconds else durationSeconds).coerceAtMost(durationSeconds)
                if (end - start >= minSeconds) {
                    val last = windows.lastOrNull()
                    if (last != null && start <= last.end) windows[windows.size - 1] = TimeWindow(last.start, maxOf(last.end, end), last.words + (j - i))
                    else windows.add(TimeWindow(start, end, j - i))
                }
            }
            i = j
        }
        return windows
    }

    /** [heard] with what was heard inside [windows] replaced by [reheard], in time order. */
    fun replaceHeard(heard: List<HeardWord>, windows: List<TimeWindow>, reheard: List<HeardWord>): List<HeardWord> =
        (heard.filter { h -> windows.none { h.t >= it.start && h.t < it.end } } + reheard).sortedBy { it.t }

    /** The songs.word_timings JSON -- same fields as align_lyrics.py writes. */
    fun toJson(
        lyrics: List<LyricWord>,
        lyricsSha: String,
        audioBytes: Long,
        model: String,
        durationSeconds: Double,
        coverage: Double
    ): String = buildString {
        append("{\"version\":1,\"lyrics_sha\":").append(jsonString(lyricsSha))
        append(",\"audio_bytes\":").append(audioBytes)
        append(",\"model\":").append(jsonString(model))
        append(",\"duration\":").append(num(round2(durationSeconds)))
        append(",\"coverage\":").append(num(Math.round(coverage * 1000) / 1000.0))
        append(",\"words\":[")
        lyrics.forEachIndexed { i, w ->
            if (i > 0) append(',')
            append("{\"w\":").append(jsonString(w.w))
            append(",\"s\":").append(w.s).append(",\"e\":").append(w.e).append(",\"line\":").append(w.line)
            append(",\"t\":").append(w.t?.let { num(it) } ?: "null")
            append(",\"te\":").append(w.te?.let { num(it) } ?: "null")
            append(",\"m\":").append(w.m).append('}')
        }
        append("]}")
    }

    fun round2(x: Double): Double = Math.round(x * 100) / 100.0

    private fun num(x: Double): String = if (x == Math.floor(x) && !x.isInfinite()) "${x.toLong()}.0" else x.toString()

    private fun jsonString(s: String): String = buildString {
        append('"')
        for (c in s) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append("\\u%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}
