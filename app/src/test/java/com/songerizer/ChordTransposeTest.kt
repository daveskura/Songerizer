package com.songerizer

import com.songerizer.data.model.transposeChord
import com.songerizer.data.model.transposeContent
import org.junit.Assert.assertEquals
import org.junit.Test

class ChordTransposeTest {

    @Test
    fun shiftsChordsBySemitones() {
        assertEquals("C#", transposeChord("C", 1))
        assertEquals("B", transposeChord("C", -1))
        assertEquals("A#m", transposeChord("Am", 1))
        assertEquals("D#/G", transposeChord("D/F#", 1))
        assertEquals("Fm7", transposeChord("F#m7", -1))
        assertEquals("E7sus4", transposeChord("Eb7sus4", 1))
        assertEquals("BaddC#", transposeChord("CaddD", -1))
        assertEquals("a#m", transposeChord("am", 1))
    }

    @Test
    fun keepsFlatSpellingForFlatRoots() {
        assertEquals("B", transposeChord("Bb", 1))
        assertEquals("A", transposeChord("Bb", -1))
        assertEquals("Db", transposeChord("Eb", -2))
    }

    @Test
    fun wrapsAroundTheOctave() {
        assertEquals("C", transposeChord("C", 12))
        assertEquals("A#", transposeChord("B", -13))
    }

    @Test
    fun leavesSectionLabelsAlone() {
        assertEquals("Chorus", transposeChord("Chorus", 1))
        assertEquals("Bridge", transposeChord("Bridge", 2))
        assertEquals("Riff 2 x2", transposeChord("Riff 2 x2", 1))
    }

    @Test
    fun transposesWholeContent() {
        assertEquals(
            "[Intro] [A]Well it's a [E/G#]long way [Chorus]",
            transposeContent("[Intro] [G]Well it's a [D/F#]long way [Chorus]", 2)
        )
    }
}
