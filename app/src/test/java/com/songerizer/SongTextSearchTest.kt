package com.songerizer

import com.songerizer.data.model.Song
import com.songerizer.data.repository.textSearch
import org.junit.Assert.assertEquals
import org.junit.Test

class SongTextSearchTest {

    // Made-up songs.
    private val songs = listOf(
        Song(1, "Morning Coffee", "The Kettles", content = "up at 4am again"),
        Song(2, "4 am", "Night Owls"),
        Song(3, "Don't Stop Now", "Paper Kites"),
        Song(4, "Kitchen Song", "4am Club")
    )

    @Test
    fun titleMatchesComeFirstAndIgnoreSpacesAndPunctuation() {
        assertEquals(listOf(2, 4, 1), textSearch(songs, "4am").map { it.id })
        assertEquals(listOf(3), textSearch(songs, "dont stop").map { it.id })
    }

    @Test
    fun blankQueryReturnsEverything() {
        assertEquals(songs, textSearch(songs, "  "))
    }
}
