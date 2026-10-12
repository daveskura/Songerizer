package com.songerizer

import com.songerizer.data.local.songFileBase
import org.junit.Assert.assertEquals
import org.junit.Test

class SongFileBaseTest {

    @Test
    fun titleOnlyWhenNoArtist() {
        assertEquals("AllTheFaces", songFileBase("All The Faces", ""))
        assertEquals("AllTheFaces", songFileBase("All The Faces", "  !! "))
    }

    @Test
    fun appendsSanitizedArtist() {
        assertEquals("Hallelujah_JeffBuckley", songFileBase("Hallelujah", "Jeff Buckley"))
        assertEquals("Hallelujah_LeonardCohen", songFileBase("Hallelujah", "Leonard Cohen"))
    }

    @Test
    fun emptyWhenTitleHasNoLettersOrDigits() {
        assertEquals("", songFileBase("?!", "Someone"))
    }
}
