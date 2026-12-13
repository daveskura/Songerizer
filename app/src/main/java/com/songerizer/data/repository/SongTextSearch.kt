package com.songerizer.data.repository

import com.songerizer.data.model.Song

private fun squash(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

/**
 * Plain text search, shared by the app's Songbook and the website's: songs whose title, artist
 * or lyrics contain [query], best first -- title matches, then artist, then lyrics. Spaces and
 * punctuation are ignored for titles and artists, so "4am" finds "4 am" and "dont stop" finds
 * "Don't Stop".
 */
fun textSearch(songs: List<Song>, query: String): List<Song> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return songs
    val sq = squash(q)
    fun matches(field: String) = field.lowercase().contains(q) || (sq.isNotEmpty() && squash(field).contains(sq))
    val byTitle = songs.filter { matches(it.title) }
    val byArtist = songs.filter { it !in byTitle && matches(it.artist) }
    val byLyrics = songs.filter { it !in byTitle && it !in byArtist && it.content.lowercase().contains(q) }
    return byTitle + byArtist + byLyrics
}
