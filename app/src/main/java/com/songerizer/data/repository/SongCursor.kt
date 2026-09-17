package com.songerizer.data.repository

import android.database.Cursor
import com.songerizer.data.model.Song

// The full column list for a Song row, listed once here so every SELECT that builds Songs
// (SongRepository, PlaylistRepository, EinsteinRepository) stays in sync as columns are added.
const val SONG_COLUMNS = "id, title, artist, content, song_key, capo, `rank`, " +
    "bitrate_kbps, sample_rate_hz, channels, duration_ms, file_size_bytes, " +
    "album, track_number, year, genre, album_artist, composer, disc_number, metadata_fetched_at, " +
    "tempo_bpm, word_count, word_density_wpm"

private fun Cursor.stringOrNull(column: String): String? {
    val index = getColumnIndexOrThrow(column)
    return if (isNull(index)) null else getString(index)
}

private fun Cursor.intOrNull(column: String): Int? {
    val index = getColumnIndexOrThrow(column)
    return if (isNull(index)) null else getInt(index)
}

private fun Cursor.longOrNull(column: String): Long? {
    val index = getColumnIndexOrThrow(column)
    return if (isNull(index)) null else getLong(index)
}

private fun Cursor.doubleOrNull(column: String): Double? {
    val index = getColumnIndexOrThrow(column)
    return if (isNull(index)) null else getDouble(index)
}

/** Maps a row selected with [SONG_COLUMNS] into a [Song]. */
fun Cursor.toSong() = Song(
    id = getInt(getColumnIndexOrThrow("id")),
    title = getString(getColumnIndexOrThrow("title")) ?: "",
    artist = getString(getColumnIndexOrThrow("artist")) ?: "",
    content = getString(getColumnIndexOrThrow("content")) ?: "",
    songKey = getString(getColumnIndexOrThrow("song_key")) ?: "",
    capo = getString(getColumnIndexOrThrow("capo")) ?: "",
    rank = getString(getColumnIndexOrThrow("rank")) ?: "",
    bitrateKbps = intOrNull("bitrate_kbps"),
    sampleRateHz = intOrNull("sample_rate_hz"),
    channels = intOrNull("channels"),
    durationMs = longOrNull("duration_ms"),
    fileSizeBytes = longOrNull("file_size_bytes"),
    album = stringOrNull("album"),
    trackNumber = intOrNull("track_number"),
    year = intOrNull("year"),
    genre = stringOrNull("genre"),
    albumArtist = stringOrNull("album_artist"),
    composer = stringOrNull("composer"),
    discNumber = intOrNull("disc_number"),
    metadataFetchedAt = stringOrNull("metadata_fetched_at"),
    tempoBpm = doubleOrNull("tempo_bpm"),
    wordCount = intOrNull("word_count"),
    wordDensityWpm = doubleOrNull("word_density_wpm")
)
