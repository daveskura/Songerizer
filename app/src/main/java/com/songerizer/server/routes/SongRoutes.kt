package com.songerizer.server.routes

import com.songerizer.lyricsync.LyricSyncJobs
import android.content.Context
import com.songerizer.admin.EnrichmentJobs
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.local.findGuitarAudioFile
import com.songerizer.data.local.renameSongFiles
import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.data.repository.RANK_ASC_ORDER
import com.songerizer.data.repository.SongFilter
import com.songerizer.data.repository.SongRepository
import com.songerizer.data.repository.textSearch
import com.songerizer.ml.MiniLmEmbedder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * `/api/songs*` -- browse/search, create/edit (mirrors Dylan's re-embed-on-save behavior), and
 * resolving a song's audio file for [com.songerizer.server.SongerizerServer] to stream. Every
 * repository call here is a suspend function, so each handler wraps its body in [runBlocking] --
 * safe because each HTTP request already runs on its own dedicated worker thread, never the
 * Android main thread.
 */
class SongRoutes(
    private val context: Context,
    private val songRepository: SongRepository,
    private val einsteinRepository: EinsteinRepository,
    private val miniLmEmbedder: () -> MiniLmEmbedder
) {
    fun list(query: Map<String, String>): JSONObject = runBlocking {
        val filter = SongFilter(
            genres = splitSet(query["genre"]),
            keys = splitSet(query["key"]),
            yearMin = query["yearMin"]?.toIntOrNull(),
            yearMax = query["yearMax"]?.toIntOrNull(),
            durationMinMs = query["durationMinMs"]?.toLongOrNull(),
            durationMaxMs = query["durationMaxMs"]?.toLongOrNull(),
            rankMin = query["rankMin"]?.toIntOrNull(),
            rankMax = query["rankMax"]?.toIntOrNull(),
            artistContains = query["artist"]
        )
        val sort = if (query["sort"] == "rank") {
            "CAST(NULLIF(`rank`, '') AS INTEGER) DESC, title COLLATE NOCASE"
        } else {
            "title COLLATE NOCASE"
        }
        // view = one of Songbook's list buttons on the tablet (NEW, ★ 1, ★ ?, ★ 10, ★↑, A→Z, RCT,
        // 25), using the same queries so both list songs in the same order.
        var songs = when (query["view"]) {
            "new" -> songRepository.getAllSongs("last_viewed")
            "rank1" -> songRepository.getRankedSongs("1", "title")
            "unranked" -> songRepository.getRankedSongs("", "`rank`")
            "rank10" -> songRepository.getRankedSongs("10", "title")
            "rankAsc" -> songRepository.getAllSongs(RANK_ASC_ORDER)
            "recent" -> songRepository.getAllSongs("last_viewed desc")
            "last25" -> songRepository.getAllSongs("last_viewed Desc limit 25")
            else -> if (filter.isEmpty) songRepository.getAllSongs(sort) else songRepository.getFilteredSongs(filter, sort)
        }

        // Free-text filter, done in-memory rather than via songs_fts -- the library is small
        // (hundreds to low thousands of songs, see EinsteinRepository's own reasoning for the
        // same tradeoff) so this stays fast without a second SQL path to maintain.
        query["q"]?.let { songs = textSearch(songs, it) }
        JSONObject().put("songs", JSONArray(songs.map { it.toJson() }))
    }

    fun get(id: Int): JSONObject = runBlocking {
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        val audio = findAudioFile(context, song.title, song.artist)
        song.toJson().put("lyricSync", songRepository.getLyricSyncStatus(id, audio?.length()).shortLabel)
    }

    /**
     * Create or update a song, then re-embed it immediately -- same behavior as Dylan's save
     * button (see MainActivity's DylanScreen), so it's findable by Einstein search right away.
     */
    fun upsert(body: JSONObject): JSONObject = runBlocking {
        val title = body.optString("title").trim()
        require(title.isNotEmpty()) { "title is required" }
        val id = if (body.has("id") && !body.isNull("id")) body.getInt("id") else null
        val artist = if (body.has("artist") && !body.isNull("artist")) body.optString("artist") else null
        val capo = body.optString("capo", "")
        val content = body.optString("content", "")
        val rank = body.optString("rank", "")

        val original = id?.let { songRepository.getById(it) ?: throw IllegalArgumentException("no such song: $it") }
        val songId = songRepository.upsertSong(
            songId = id,
            title = title,
            artist = artist,
            capo = capo,
            content = content,
            rank = rank
        )
        val fileRenameFailures = if (original != null) {
            renameSongFiles(
                context,
                oldTitle = original.title,
                oldArtist = original.artist,
                newTitle = title,
                newArtist = artist ?: original.artist,
                includeTitleOnlyFiles = !songRepository.otherSongSharesFileTitle(songId, original.title)
            )
        } else {
            emptyList()
        }
        songRepository.getById(songId)?.let { saved ->
            val embedding = miniLmEmbedder().embedSong(
                title = saved.title,
                artist = saved.artist,
                songKey = saved.songKey,
                capo = saved.capo,
                content = saved.content,
                genre = saved.genre,
                album = saved.album,
                year = saved.year,
                composer = saved.composer,
                albumArtist = saved.albumArtist,
                durationMs = saved.durationMs
            )
            einsteinRepository.upsertEmbedding(songId, embedding)
        }
        JSONObject().put("ok", true).put("id", songId)
            .put("fileRenameFailures", JSONArray(fileRenameFailures))
    }

    /** The web song view's transpose Save: stores the chords and key shifted by body.semitones, then re-embeds. */
    fun saveTransposed(id: Int, body: JSONObject): JSONObject = runBlocking {
        val semitones = body.optInt("semitones", 0)
        require(songRepository.saveTransposed(id, semitones)) { "no such song: $id" }
        songRepository.getById(id)?.let { saved ->
            val embedding = miniLmEmbedder().embedSong(
                title = saved.title,
                artist = saved.artist,
                songKey = saved.songKey,
                capo = saved.capo,
                content = saved.content,
                genre = saved.genre,
                album = saved.album,
                year = saved.year,
                composer = saved.composer,
                albumArtist = saved.albumArtist,
                durationMs = saved.durationMs
            )
            einsteinRepository.upsertEmbedding(id, embedding)
        }
        get(id).put("ok", true)
    }

    fun delete(id: Int): JSONObject = runBlocking {
        songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        songRepository.deleteSong(id)
        einsteinRepository.deleteEmbedding(id)
        JSONObject().put("ok", true)
    }

    /** The song's lyric word timings from align_lyrics.py, or {} if it has none (or they're stale). */
    fun wordTimings(id: Int): JSONObject = runBlocking {
        songRepository.getWordTimings(id)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
    }

    /** Lyric-to-audio sync status for the web song editor: {syncing, description}. */
    fun lyricSync(id: Int): JSONObject = runBlocking {
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        val job = LyricSyncJobs.status.value
        JSONObject()
            .put("syncing", job.running && job.songId == id)
            .put("description", LyricSyncJobs.describe(id, song.title, song.artist))
    }

    /** The web editor's "Sync lyrics to audio" button -- same as the native ⏱ (see LyricSyncJobs). */
    fun requestLyricResync(id: Int): JSONObject = runBlocking {
        songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        songRepository.requestLyricResync(id)
        if (LyricSyncJobs.isSupported) LyricSyncJobs.request(id)
        lyricSync(id).put("ok", true)
    }

    fun markLastViewed(id: Int): JSONObject = runBlocking {
        songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        songRepository.updateLastViewed(id)
        JSONObject().put("ok", true)
    }

    /** Resolves a song's local audio file for streaming, or null if it has none on this device. */
    fun resolveAudioFile(id: Int, guitar: Boolean): File? = runBlocking {
        val song = songRepository.getById(id) ?: return@runBlocking null
        if (guitar) findGuitarAudioFile(context, song.title, song.artist) else findAudioFile(context, song.title, song.artist)
    }

    private fun splitSet(raw: String?): Set<String> =
        raw?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    /**
     * Re-embeds every song into song_vectors -- the web equivalent of PlaylistManagerScreen's
     * "Rebuild search index" button. Runs as an [EnrichmentJobs] job (same infra as the Admin
     * screen's metadata passes) since a full library can take a while and shouldn't hold open a
     * single blocking HTTP request.
     */
    fun reembedAllStart(): JSONObject {
        EnrichmentJobs.start(REEMBED_JOB_KEY) { onProgress, shouldStop ->
            val songs = songRepository.getAllSongs("title COLLATE NOCASE")
            var processed = 0
            for (song in songs) {
                if (shouldStop()) break
                val embedding = miniLmEmbedder().embedSong(
                    title = song.title,
                    artist = song.artist,
                    songKey = song.songKey,
                    capo = song.capo,
                    content = song.content,
                    genre = song.genre,
                    album = song.album,
                    year = song.year,
                    composer = song.composer,
                    albumArtist = song.albumArtist,
                    durationMs = song.durationMs
                )
                einsteinRepository.upsertEmbedding(song.id, embedding)
                processed++
                onProgress(processed, songs.size)
            }
            "Rebuilt search index for $processed song(s)."
        }
        return JSONObject().put("ok", true)
    }

    fun reembedAllStatus(): JSONObject {
        val status = EnrichmentJobs.status(REEMBED_JOB_KEY)
        return JSONObject()
            .put("running", status.running)
            .put("done", status.done)
            .put("total", status.total)
            .put("message", status.message)
    }

    fun reembedAllCancel(): JSONObject {
        EnrichmentJobs.cancel(REEMBED_JOB_KEY)
        return JSONObject().put("ok", true)
    }

    companion object {
        private const val REEMBED_JOB_KEY = "reembed-songs"
    }
}
