package com.songerizer

import com.songerizer.lyricsync.LyricAlignment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

/**
 * Checks the app's on-device lyric alignment (LyricAlignment.kt) against align_lyrics.py, using
 * cases the Python script itself produced -- see make_lyric_alignment_fixtures.py next to the
 * fixture file. Tokenizing, matching and timing must agree word for word, so timings made on the
 * tablet and on the PC are interchangeable.
 */
class LyricAlignmentTest {

    private class Case(val content: String) {
        val heard = mutableListOf<LyricAlignment.HeardWord>()
        val expected = mutableListOf<List<String>>()
    }

    private fun b64(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

    private fun load(): Pair<List<Case>, List<List<String>>> {
        val text = javaClass.classLoader!!.getResource("lyric_alignment_fixtures.txt")!!.readText()
        val cases = mutableListOf<Case>()
        val sims = mutableListOf<List<String>>()
        for (line in text.lineSequence().filter { it.isNotEmpty() }) {
            val f = line.split('\t')
            when {
                line.startsWith("#SONG ") -> cases.add(Case(b64(line.removePrefix("#SONG "))))
                f[0] == "H" -> cases.last().heard.add(LyricAlignment.HeardWord(b64(f[1]), f[2].toDouble(), f[3].toDouble()))
                f[0] == "W" -> cases.last().expected.add(f)
                f[0] == "S" -> sims.add(f)
            }
        }
        return cases to sims
    }

    @Test
    fun similarityMatchesDifflib() {
        val (_, sims) = load()
        for ((_, a, b, ratio) in sims) {
            assertEquals("ratio($a, $b)", ratio.toDouble(), LyricAlignment.similarity(a, b), 1e-12)
        }
    }

    @Test
    fun alignmentMatchesPython() {
        val (cases, _) = load()
        var words = 0
        cases.forEachIndexed { index, case ->
            val lyrics = LyricAlignment.tokenizeLyrics(case.content)
            assertEquals("song $index word count", case.expected.size, lyrics.size)
            if (lyrics.isNotEmpty()) LyricAlignment.alignWords(lyrics, LyricAlignment.splitHeard(case.heard))
            lyrics.zip(case.expected).forEachIndexed { k, (got, exp) ->
                val where = "song $index word $k (${got.w})"
                assertEquals("$where text", b64(exp[1]), got.w)
                assertEquals("$where start", exp[2].toInt(), got.s)
                assertEquals("$where end", exp[3].toInt(), got.e)
                assertEquals("$where line", exp[4].toInt(), got.line)
                assertEquals("$where matched", exp[7].toInt(), got.m)
                // Times can differ by one rounding step: Python's round() vs Math.round on binary floats.
                if (exp[5].isEmpty()) assertNull("$where t", got.t) else {
                    assertNotNull("$where t", got.t)
                    assertEquals("$where t", exp[5].toDouble(), got.t!!, 0.0101)
                    assertEquals("$where te", exp[6].toDouble(), got.te!!, 0.0101)
                }
                words++
            }
        }
        println("checked $words words in ${cases.size} songs")
    }

    @Test
    fun whisperWordsStartWhereThePreviousWordEnded() {
        val raw = listOf(
            "0\t118\t-1\t-1\t ",                  // empty segment: no tokens
            "118\t1124\t974\t992\t Jolene,",       // after a gap: its own first token
            "1124\t1509\t1034\t1064\t Jolene,",    // 0.42 s after the last word: starts at 9.92
            "1509\t1544\t1078\t1112\t I'm",
            "1544\t1600\t1400\t1420\t begging",    // 2.88 s gap: a new phrase, own first token
            "3000\t3100\t-1\t-1\t [MUSIC]"         // no DTW: segment times
        ).joinToString("\n")
        val heard = LyricAlignment.heardFromWhisper(raw)
        assertEquals(listOf("Jolene", "Jolene", "I'm", "begging", "MUSIC"), heard.map { it.w.trim(',', '[', ']') })
        assertEquals(listOf(9.74, 9.92, 10.64, 14.0, 30.0), heard.map { it.t })
        assertEquals(listOf(9.92, 10.64, 11.12, 14.2, 31.0), heard.map { it.te })
    }

    @Test
    fun missedWindowsCoverUnheardRunsOfLyrics() {
        fun word(m: Int, t: Double? = null, te: Double? = null) =
            LyricAlignment.LyricWord("x", 0, 1, 0).also { it.m = m; it.t = t; it.te = te }
        val lyrics = listOf(
            word(0), word(0), word(0), word(0), word(0),  // opening chorus unheard: 0 -> 30.5
            word(1, 30.5, 31.0), word(1, 31.0, 31.5),
            word(0), word(0),                             // only 2 words: ignored
            word(1, 33.0, 33.4),
            word(0), word(0), word(0), word(0),           // 4 words but only 1.6 s: ignored
            word(1, 35.0, 35.5),
            word(0), word(0), word(0), word(0)            // the ending: 35.5 -> end of song
        )
        assertEquals(
            listOf(LyricAlignment.TimeWindow(0.0, 30.5, 5), LyricAlignment.TimeWindow(35.5, 120.0, 4)),
            LyricAlignment.missedWindows(lyrics, 120.0)
        )
        val heard = listOf(LyricAlignment.HeardWord("[MUSIC]", 1.2, 10.0), LyricAlignment.HeardWord("your", 30.5, 31.0))
        val reheard = listOf(LyricAlignment.HeardWord("Jolene", 9.7, 9.9))
        assertEquals(listOf("Jolene", "your"),
            LyricAlignment.replaceHeard(heard, listOf(LyricAlignment.TimeWindow(0.0, 30.5)), reheard).map { it.w })
    }
}
