package com.songerizer.data.repository

import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.local.sanitizeTitleForFilename
import com.songerizer.data.model.Song
import com.songerizer.lyricsync.LyricAlignment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ORDER BY for Songbook's "★↑" list: rank 1, 2, ... 10 (as numbers, not text, so 10 comes after
 * 9), ties broken by title A→Z; unranked songs ("" or NULL) go last, also by title.
 */
const val RANK_ASC_ORDER =
    "CAST(NULLIF(`rank`, '') AS INTEGER) IS NULL, CAST(NULLIF(`rank`, '') AS INTEGER), title COLLATE NOCASE"

class SongRepository(private val localDatabase: LocalDatabase) {

    /** Single song by id, or null -- used by the HTTP server's per-song routes (get/audio/delete/etc). */
    suspend fun getById(id: Int): Song? = withContext(Dispatchers.IO) {
        localDatabase.database.rawQuery(
            "SELECT $SONG_COLUMNS FROM songs WHERE id = ? LIMIT 1",
            arrayOf(id)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.toSong() else null }
    }

    suspend fun getAllSongs(szOrderBy: String): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        localDatabase.database.rawQuery(
            "SELECT $SONG_COLUMNS FROM songs ORDER BY $szOrderBy",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(cursor.toSong())
            }
        }
        songs
    }

    suspend fun getRankedSongs(szRank: String, szSortOrder: String): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        localDatabase.database.rawQuery(
            "SELECT $SONG_COLUMNS FROM songs WHERE `rank` like ? ORDER BY $szSortOrder",
            arrayOf(szRank)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(cursor.toSong())
            }
        }
        songs
    }

    /** Rows matching [filter], ordered by [orderBy] -- the no-prompt browse path for Einstein's Explore screen. */
    suspend fun getFilteredSongs(filter: SongFilter, orderBy: String = "title COLLATE NOCASE"): List<Song> =
        withContext(Dispatchers.IO) {
            val (where, args) = filter.toSqlWhere()
            val songs = mutableListOf<Song>()
            localDatabase.database.rawQuery(
                "SELECT $SONG_COLUMNS FROM songs WHERE $where ORDER BY $orderBy",
                args.toTypedArray()
            ).use { cursor ->
                while (cursor.moveToNext()) songs.add(cursor.toSong())
            }
            songs
        }

    /** Distinct non-blank genres across the library, for Einstein's Explore filter chips. */
    suspend fun getDistinctGenres(): List<String> = distinctColumn("genre")

    /** Distinct non-blank song keys across the library, for Einstein's Explore filter chips. */
    suspend fun getDistinctKeys(): List<String> = distinctColumn("song_key")

    private suspend fun distinctColumn(column: String): List<String> = withContext(Dispatchers.IO) {
        val values = mutableListOf<String>()
        localDatabase.database.rawQuery(
            "SELECT DISTINCT $column FROM songs WHERE $column IS NOT NULL AND $column != '' " +
                "ORDER BY $column COLLATE NOCASE",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) values.add(cursor.getString(0))
        }
        values
    }

    /**
     * Next batch of songs that haven't had a descriptive-tag lookup attempted yet (see
     * DescriptiveTagFetcher) -- metadata_fetched_at is set by updateDescriptiveTags on success
     * or markMetadataFetchAttempted on a permanent per-song failure, so repeated calls with the
     * same limit walk the whole library in batches instead of repeating the same songs.
     */
    suspend fun getSongsNeedingDescriptiveTags(limit: Int): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        localDatabase.database.rawQuery(
            "SELECT $SONG_COLUMNS FROM songs WHERE metadata_fetched_at IS NULL " +
                "ORDER BY title COLLATE NOCASE LIMIT ?",
            arrayOf(limit)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(cursor.toSong())
            }
        }
        songs
    }

    /**
     * Songs with no tempo_bpm yet -- lets AdminScreen's "Detect tempo" pass skip songs it's
     * already analyzed instead of re-decoding the whole library (which, unlike header-only
     * reads, is genuinely slow) every time it's re-run to pick up newly added songs.
     */
    suspend fun getSongsNeedingTempo(): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        localDatabase.database.rawQuery(
            "SELECT $SONG_COLUMNS FROM songs WHERE tempo_bpm IS NULL ORDER BY title COLLATE NOCASE",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(cursor.toSong())
            }
        }
        songs
    }

    /**
     * Songs with no word_density_wpm yet -- lets AdminScreen's "Detect word density" pass skip
     * songs it's already analyzed instead of re-running speech recognition on the whole library
     * (each song is several SpeechRecognizer round-trips, slower even than tempo detection)
     * every time it's re-run to pick up newly added songs. [limit], when given, caps how many
     * songs come back -- a full library can be many hours of speech recognition, so the Admin UI
     * lets this be run a handful of songs at a time instead of only all-or-nothing.
     */
    suspend fun getSongsNeedingWordDensity(limit: Int? = null): List<Song> = withContext(Dispatchers.IO) {
        val songs = mutableListOf<Song>()
        val sql = "SELECT $SONG_COLUMNS FROM songs WHERE word_density_wpm IS NULL ORDER BY title COLLATE NOCASE" +
            if (limit != null) " LIMIT ?" else ""
        val args = if (limit != null) arrayOf<Any>(limit) else null
        localDatabase.database.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) {
                songs.add(cursor.toSong())
            }
        }
        songs
    }

    /** Cheap count for [getSongsNeedingWordDensity] -- lets a limited run report how many songs are left. */
    suspend fun countSongsNeedingWordDensity(): Int = withContext(Dispatchers.IO) {
        localDatabase.database.rawQuery(
            "SELECT COUNT(*) FROM songs WHERE word_density_wpm IS NULL",
            null
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
    }

    // Note: this UPDATE (like updateDescriptiveTags/markMetadataFetchAttempted below) fires
    // songs_fts's songs_au trigger even though title/artist/content aren't touched -- harmless,
    // just a redundant FTS re-sync (see batch_processing/setup_fts_search.py).
    suspend fun updateTechnicalProperties(
        songId: Int,
        bitrateKbps: Int?,
        sampleRateHz: Int?,
        channels: Int?,
        durationMs: Long?,
        fileSizeBytes: Long?
    ) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE songs SET bitrate_kbps = ?, sample_rate_hz = ?, channels = ?, " +
                "duration_ms = ?, file_size_bytes = ? WHERE id = ?",
            arrayOf(bitrateKbps, sampleRateHz, channels, durationMs, fileSizeBytes, songId)
        )
    }

    /** Written by TempoDetector's on-device BPM estimate (see AdminScreen's "Detect tempo" pass). */
    suspend fun updateTempo(songId: Int, tempoBpm: Double?) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE songs SET tempo_bpm = ? WHERE id = ?",
            arrayOf(tempoBpm, songId)
        )
    }

    /** Written by WordDensityDetector's on-device word-count estimate (see AdminScreen's "Detect word density" pass). */
    suspend fun updateWordDensity(songId: Int, wordCount: Int?, wordsPerMinute: Double?) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE songs SET word_count = ?, word_density_wpm = ? WHERE id = ?",
            arrayOf(wordCount, wordsPerMinute, songId)
        )
    }

    suspend fun updateDescriptiveTags(
        songId: Int,
        album: String?,
        trackNumber: Int?,
        year: Int?,
        genre: String?,
        albumArtist: String?,
        composer: String?,
        discNumber: Int?
    ) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE songs SET album = ?, track_number = ?, year = ?, genre = ?, " +
                "album_artist = ?, composer = ?, disc_number = ?, metadata_fetched_at = CURRENT_TIMESTAMP " +
                "WHERE id = ?",
            arrayOf(album, trackNumber, year, genre, albumArtist, composer, discNumber, songId)
        )
    }

    // Used when Claude responded but its answer couldn't be parsed for this song -- marks the
    // lookup as attempted so getSongsNeedingDescriptiveTags won't retry it forever, without
    // writing any (unreliable) tag data.
    suspend fun markMetadataFetchAttempted(songId: Int) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE songs SET metadata_fetched_at = CURRENT_TIMESTAMP WHERE id = ?",
            arrayOf(songId)
        )
    }

    /**
     * align_lyrics.py's per-word timing JSON for [songId] (see that script for the format), or null
     * when the song hasn't been aligned -- or its lyrics were edited since, which the JSON's
     * lyrics_sha (first 12 hex chars of SHA-1 of the content it was made from) detects.
     */
    suspend fun getWordTimings(songId: Int): String? = withContext(Dispatchers.IO) {
        val (content, timings) = localDatabase.database.rawQuery(
            "SELECT content, word_timings FROM songs WHERE id = ?",
            arrayOf(songId.toString())
        ).use { c ->
            if (!c.moveToFirst() || c.isNull(1)) return@withContext null
            (c.getString(0) ?: "") to c.getString(1)
        }
        val storedSha = runCatching { org.json.JSONObject(timings).optString("lyrics_sha") }.getOrNull()
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest(content.toByteArray(Charsets.UTF_8))
        val currentSha = digest.joinToString("") { "%02x".format(it) }.take(12)
        if (storedSha == currentSha) timings else null
    }

    /**
     * Where song [songId]'s lyric-to-audio sync stands. [audioBytes] is the size of the song's
     * mp3 now (null if it has none) -- timings made from a different-sized file count as stale,
     * since the audio was replaced. Use LyricSyncJobs.describe for the sentence the editors show.
     */
    suspend fun getLyricSyncStatus(songId: Int, audioBytes: Long?): LyricSync = withContext(Dispatchers.IO) {
        val (content, timings) = localDatabase.database.rawQuery(
            "SELECT content, word_timings FROM songs WHERE id = ?",
            arrayOf(songId.toString())
        ).use { c ->
            if (!c.moveToFirst()) return@withContext LyricSync(LyricSync.State.NONE, null)
            (c.getString(0) ?: "") to (if (c.isNull(1)) null else c.getString(1))
        }
        lyricSyncOf(content, timings, audioBytes)
    }

    /** Every song's id, title, artist, content and word_timings -- for LyricSyncJobs' "what's out of date" scans. */
    suspend fun getLyricSyncRows(): List<LyricSyncRow> = withContext(Dispatchers.IO) {
        val rows = mutableListOf<LyricSyncRow>()
        localDatabase.database.rawQuery("SELECT id, title, artist, content, word_timings FROM songs", null).use { c ->
            while (c.moveToNext()) {
                rows.add(LyricSyncRow(c.getInt(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "",
                    if (c.isNull(4)) null else c.getString(4)))
            }
        }
        rows
    }

    /** Song [songId]'s word_timings JSON as stored, even if its lyrics changed since (callers compare words). */
    suspend fun getStoredWordTimings(songId: Int): String? = withContext(Dispatchers.IO) {
        localDatabase.database.rawQuery(
            "SELECT word_timings FROM songs WHERE id = ?", arrayOf(songId.toString())
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
    }

    /** Drops a ⏱ re-sync request without touching the timings themselves. */
    suspend fun clearLyricResyncFlag(songId: Int) = withContext(Dispatchers.IO) {
        val existing = localDatabase.database.rawQuery(
            "SELECT word_timings FROM songs WHERE id = ?", arrayOf(songId.toString())
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null } ?: return@withContext
        val json = runCatching { org.json.JSONObject(existing) }.getOrNull() ?: return@withContext
        if (json.remove("resync") != null) {
            localDatabase.database.execSQL("UPDATE songs SET word_timings = ? WHERE id = ?", arrayOf<Any>(json.toString(), songId))
        }
    }

    /** Stores freshly made word timings (which also clears any re-sync request). */
    suspend fun saveWordTimings(songId: Int, json: String) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL("UPDATE songs SET word_timings = ? WHERE id = ?", arrayOf<Any>(json, songId))
    }

    /**
     * Marks song [songId] for re-alignment by adding `"resync": true` to its word_timings JSON --
     * align_lyrics.py looks for exactly that text. The existing timings stay in place (and keep
     * working) until the new ones are written.
     */
    suspend fun requestLyricResync(songId: Int) = withContext(Dispatchers.IO) {
        val existing = localDatabase.database.rawQuery(
            "SELECT word_timings FROM songs WHERE id = ?",
            arrayOf(songId.toString())
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null }
        val json = existing?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject()
        json.put("resync", true)
        localDatabase.database.execSQL(
            "UPDATE songs SET word_timings = ? WHERE id = ?",
            arrayOf<Any>(json.toString(), songId)
        )
    }

    suspend fun updateLastViewed(songId: Int) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "UPDATE songs SET last_viewed=CURRENT_TIMESTAMP WHERE id = ?",
            arrayOf(songId)
        )
    }

    /**
     * Updates song [songId] in place (title/capo/content/rank, plus artist when non-null), or
     * when [songId] is null inserts a new song -- unless one with the same title and artist
     * already exists, which is updated instead (so re-saving the same YouTube download doesn't
     * duplicate it). Songs are matched by id rather than title, since the same title can belong
     * to several artists. Returns the affected row's id, so callers can re-embed it for
     * Einstein search right away (see EinsteinRepository.upsertEmbedding).
     */
    suspend fun upsertSong(
        songId: Int?,
        title: String,
        artist: String? = null,
        capo: String,
        content: String,
        rank: String = ""
    ): Int =
        withContext(Dispatchers.IO) {
            // Edited lyrics make a synced song's timings stale -- let on-device sync catch up.
            com.songerizer.lyricsync.LyricSyncJobs.nudge()
            val db = localDatabase.database
            val matchId = songId ?: db.rawQuery(
                "SELECT id FROM songs WHERE title = ? AND IFNULL(artist, '') = ? LIMIT 1",
                arrayOf(title, artist ?: "")
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }

            if (matchId != null && songId == null) {
                // Found by title, so this is a new copy of a song that's already here. Fields the
                // caller left blank keep what the song has, or its lyrics would be wiped.
                if (content.isNotBlank()) keepTimingsIfOnlyChordsChanged(matchId, content)
                db.execSQL(
                    "UPDATE songs SET capo = COALESCE(NULLIF(?, ''), capo), " +
                        "content = COALESCE(NULLIF(?, ''), content), " +
                        "`rank` = COALESCE(NULLIF(?, ''), `rank`), " +
                        "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                    arrayOf<Any>(capo, content, rank, matchId)
                )
                matchId
            } else if (matchId != null) {
                keepTimingsIfOnlyChordsChanged(matchId, content)
                if (artist != null) {
                    db.execSQL(
                        "UPDATE songs SET title = ?, artist = ?, capo = ?, content = ?, `rank` = ?, " +
                            "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                        arrayOf(title, artist, capo, content, rank, matchId)
                    )
                } else {
                    db.execSQL(
                        "UPDATE songs SET title = ?, capo = ?, content = ?, `rank` = ?, " +
                            "updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                        arrayOf(title, capo, content, rank, matchId)
                    )
                }
                matchId
            } else {
                db.execSQL(
                    "INSERT INTO songs (title, artist, song_key, capo, content, `rank`, created_at, updated_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                    arrayOf(title, artist ?: "", "", capo, content, rank)
                )
                db.rawQuery("SELECT last_insert_rowid()", null).use { cursor ->
                    cursor.moveToFirst()
                    cursor.getInt(0)
                }
            }
        }

    /**
     * Rewrites song [songId]'s chords and key shifted by [semitones] -- the song view's transpose
     * Save, so the song opens in the new key from then on. Lyric sync is kept (only chords change).
     * Returns false when there's no such song.
     */
    suspend fun saveTransposed(songId: Int, semitones: Int): Boolean = withContext(Dispatchers.IO) {
        val db = localDatabase.database
        val (content, songKey) = db.rawQuery(
            "SELECT content, song_key FROM songs WHERE id = ?", arrayOf(songId.toString())
        ).use { c -> if (c.moveToFirst()) (c.getString(0) ?: "") to (c.getString(1) ?: "") else return@withContext false }
        val newContent = com.songerizer.data.model.transposeContent(content, semitones)
        keepTimingsIfOnlyChordsChanged(songId, newContent)
        db.execSQL(
            "UPDATE songs SET content = ?, song_key = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
            arrayOf<Any>(newContent, com.songerizer.data.model.transposeChord(songKey, semitones), songId)
        )
        true
    }

    /**
     * When song [songId]'s current timings still match its lyrics, and [newContent] has the same
     * sung words (only chords, section labels or spacing differ), moves each word's offsets to
     * where it now sits and re-stamps lyrics_sha -- so editing chords doesn't throw away a sync
     * that took minutes of Whisper to make.
     */
    private fun keepTimingsIfOnlyChordsChanged(songId: Int, newContent: String) {
        val db = localDatabase.database
        val (oldContent, timings) = db.rawQuery(
            "SELECT content, word_timings FROM songs WHERE id = ?", arrayOf(songId.toString())
        ).use { c -> if (c.moveToFirst() && !c.isNull(1)) (c.getString(0) ?: "") to c.getString(1) else return }
        if (oldContent == newContent) return
        val json = runCatching { org.json.JSONObject(timings) }.getOrNull() ?: return
        if (json.optString("lyrics_sha") != LyricAlignment.lyricsSha(oldContent)) return
        val words = json.optJSONArray("words") ?: return
        val tokens = LyricAlignment.tokenizeLyrics(newContent)
        if (tokens.size != words.length()) return
        for (i in tokens.indices) if (tokens[i].w != words.getJSONObject(i).optString("w")) return
        for (i in tokens.indices) {
            words.getJSONObject(i).put("s", tokens[i].s).put("e", tokens[i].e).put("line", tokens[i].line)
        }
        json.put("lyrics_sha", LyricAlignment.lyricsSha(newContent))
        db.execSQL("UPDATE songs SET word_timings = ? WHERE id = ?", arrayOf<Any>(json.toString(), songId))
    }

    /**
     * True when a song other than [songId] has a title that maps to the same filename as [title]
     * (see sanitizeTitleForFilename) -- i.e. title-only audio/recording files may belong to it.
     */
    suspend fun otherSongSharesFileTitle(songId: Int, title: String): Boolean {
        val sanitized = sanitizeTitleForFilename(title)
        return getAllSongs("id").any { it.id != songId && sanitizeTitleForFilename(it.title).equals(sanitized, ignoreCase = true) }
    }

    suspend fun deleteSong(songId: Int) = withContext(Dispatchers.IO) {
        val db = localDatabase.database
        // SQLite can give a deleted song's id to a new song, which would then show up in
        // the old one's playlists.
        db.execSQL("DELETE FROM playlist_songs WHERE song_id = ?", arrayOf(songId))
        db.execSQL("DELETE FROM songs WHERE id = ?", arrayOf(songId))
    }
}

/** A song's lyric-to-audio sync status (see [SongRepository.getLyricSyncStatus]). */
data class LyricSync(val state: State, val coverage: Double?) {
    /** NONE: never synced. STALE: synced, but the lyrics or audio changed since. REQUESTED: ⏱ tapped. */
    enum class State { NONE, STALE, REQUESTED, CURRENT }

    /** Short form for the Songbook song view's info line: "Sync 87%", "Sync 87% (stale)", "Not synced". */
    val shortLabel: String
        get() = when {
            coverage == null || state == State.NONE -> "Not synced"
            state == State.STALE -> "Sync ${(coverage * 100).toInt()}% (stale)"
            else -> "Sync ${(coverage * 100).toInt()}%"
        }
}

data class LyricSyncRow(val id: Int, val title: String, val artist: String, val content: String, val wordTimings: String?)

/** Works out a [LyricSync] from a song's content, its word_timings JSON, and its mp3's current size. */
fun lyricSyncOf(content: String, timings: String?, audioBytes: Long?): LyricSync {
    val json = timings?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
    val coverage = json?.optDouble("coverage")?.takeIf { !it.isNaN() }
    val digest = java.security.MessageDigest.getInstance("SHA-1").digest(content.toByteArray(Charsets.UTF_8))
    val currentSha = digest.joinToString("") { "%02x".format(it) }.take(12)
    val storedAudio = json?.optLong("audio_bytes", -1L)?.takeIf { it >= 0 }
    val state = when {
        json == null -> LyricSync.State.NONE
        !json.has("lyrics_sha") -> if (json.optBoolean("resync")) LyricSync.State.REQUESTED else LyricSync.State.NONE
        // Changed lyrics/audio outrank a ⏱ request: those timings belong to something that's gone.
        json.optString("lyrics_sha") != currentSha -> LyricSync.State.STALE
        storedAudio != null && audioBytes != null && storedAudio != audioBytes -> LyricSync.State.STALE
        json.optBoolean("resync") -> LyricSync.State.REQUESTED
        else -> LyricSync.State.CURRENT
    }
    return LyricSync(state, coverage)
}
