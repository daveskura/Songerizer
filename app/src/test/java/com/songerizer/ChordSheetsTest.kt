package com.songerizer

import com.songerizer.data.model.chordSiteHits
import com.songerizer.data.model.chordsOverLyricsToInline
import com.songerizer.data.model.isChordLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChordSheetsTest {

    // Made-up test lyrics throughout.

    @Test
    fun recognisesChordLines() {
        assertTrue(isChordLine("G   D/F#   Em7  Cadd9"))
        assertTrue(isChordLine("| Am | F | C | G |  x2"))
        assertTrue(isChordLine("  (Bb)   Ebmaj7  "))
        assertFalse(isChordLine("A day goes by"))
        assertFalse(isChordLine("Am I the one"))
        assertFalse(isChordLine(""))
    }

    @Test
    fun putsChordsBeforeTheCharacterUnderThem() {
        val sheet = """
            [Intro]
            G  D  Em  C

            [Verse 1]
            G           D
            Paper boats on a puddle sea
            Em             C
            Sailing off to somewhere free
        """.trimIndent()
        assertEquals(
            "Intro:\n[G] [D] [Em] [C]\n\nVerse 1:\n[G]Paper boats [D]on a puddle sea\n[Em]Sailing off to [C]somewhere free",
            chordsOverLyricsToInline(sheet)
        )
    }

    @Test
    fun chordsPastTheEndOfAShortLineFollowIt() {
        assertEquals("[C]Hey [G] [D]", chordsOverLyricsToInline("C         G    D\nHey"))
    }

    @Test
    fun keepsOrdinaryTextAndTabs() {
        val sheet = "Capo 2\ne|---0---2---|\nJust words here"
        assertEquals(sheet, chordsOverLyricsToInline(sheet))
    }

    @Test
    fun picksTheSongPageForEachSite() {
        val hits = listOf(
            "https://www.ultimate-guitar.com/artist/some_singer_123" to "Some Singer chords & tabs",
            "https://tabs.ultimate-guitar.com/tab/some-singer/paper-boats-chords-42" to "PAPER BOATS CHORDS by Some Singer",
            "https://www.cifraclub.com/some-singer/paper-boats/" to "Paper Boats - Some Singer - Cifra Club",
            "https://www.bananacifras.com/en/cifra/s/some-singer/other-song" to "Other Song",
            "https://example.com/paper-boats" to "Paper Boats"
        )
        val found = chordSiteHits(hits, "Paper Boats")
        assertEquals(listOf("Ultimate Guitar", "Cifra Club"), found.map { it.site.name })
        assertEquals("https://tabs.ultimate-guitar.com/tab/some-singer/paper-boats-chords-42", found[0].url)
    }
}
