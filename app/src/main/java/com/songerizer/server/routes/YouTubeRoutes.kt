package com.songerizer.server.routes

import android.content.Context
import com.songerizer.data.local.audioFileFor
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.local.findGuitarAudioFile
import com.songerizer.data.remote.YouTubeSearchResult
import com.songerizer.data.remote.downloadYouTubeAudio
import com.songerizer.data.remote.searchYouTube
import com.songerizer.data.remote.audioFileDurationSeconds
import com.songerizer.data.remote.replaceSongAudio
import com.songerizer.lyricsync.LyricSyncJobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.data.repository.SongRepository
import com.songerizer.ml.MiniLmEmbedder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * `/api/youtube*` -- Rockyokie's search-and-save, plus Kasem's on-demand fallback download for
 * a queued song with no local audio yet, and the web editor's "Find a better mp3". Wraps the same NewPipe-based search/download the native
 * screens use (see YouTubeSearch.kt / YouTubeDownloader.kt) -- no re-implementation, so behavior
 * (retryable/resumable download, best-audio-stream selection) stays identical.
 */
class YouTubeRoutes(
    private val context: Context,
    private val songRepository: SongRepository,
    private val einsteinRepository: EinsteinRepository,
    private val miniLmEmbedder: () -> MiniLmEmbedder
) {
    fun search(query: Map<String, String>): JSONObject = runBlocking {
        val q = query["q"]?.trim().orEmpty()
        if (q.isEmpty()) return@runBlocking JSONObject().put("results", JSONArray())
        val results = searchYouTube(q).getOrElse {
            return@runBlocking JSONObject().put("results", JSONArray()).put("error", it.message ?: "search failed")
        }
        JSONObject().put("results", JSONArray(results.map { it.toJson() }))
    }

    /** Downloads [url]'s audio and creates/updates the song -- Rockyokie's save button. */
    fun save(body: JSONObject): JSONObject = runBlocking {
        val url = body.optString("url").trim()
        require(url.isNotEmpty()) { "url is required" }
        val title = body.optString("title").trim()
        require(title.isNotEmpty()) { "title is required" }
        val artist = body.optString("artist", "")
        val capo = body.optString("capo", "")
        val content = body.optString("content", "")

        val destination = audioFileFor(context, title, artist)
            ?: return@runBlocking JSONObject().put("ok", false).put("message", "can't resolve a file name for this title")
        downloadYouTubeAudio(url, destination).getOrElse {
            return@runBlocking JSONObject().put("ok", false).put("message", "Download failed: ${it.message}")
        }

        val songId = try {
            songRepository.upsertSong(songId = null, title = title, artist = artist, capo = capo, content = content)
        } catch (e: Exception) {
            return@runBlocking JSONObject().put("ok", false).put("message", "Saved audio, but DB save failed: ${e.message}")
        }
        // Embed what's stored: an existing song keeps its lyrics when none were sent
        val saved = songRepository.getById(songId)
        val embedding = miniLmEmbedder().embedSong(
            title, artist, songKey = null, capo = saved?.capo ?: capo, content = saved?.content ?: content
        )
        einsteinRepository.upsertEmbedding(songId, embedding)
        JSONObject().put("ok", true).put("id", songId)
    }

    /** Kasem's fallback: if [id] has no local audio yet, search+download the top hit for it. */
    fun fetchAudioForSong(id: Int): JSONObject = runBlocking {
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        if (findAudioFile(context, song.title, song.artist) != null || findGuitarAudioFile(context, song.title, song.artist) != null) {
            return@runBlocking JSONObject().put("ok", true).put("alreadyHadAudio", true)
        }
        val destination = audioFileFor(context, song.title, song.artist)
            ?: return@runBlocking JSONObject().put("ok", false).put("message", "can't resolve a file name for this title")
        val searchQuery = listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(" ")
        val topResult = searchYouTube(searchQuery).getOrNull()?.firstOrNull()
            ?: return@runBlocking JSONObject().put("ok", false).put("message", "no YouTube results found")
        val result = downloadYouTubeAudio(topResult.url, destination)
        if (result.isSuccess) {
            JSONObject().put("ok", true).put("alreadyHadAudio", false)
        } else {
            JSONObject().put("ok", false).put("message", result.exceptionOrNull()?.message ?: "download failed")
        }
    }

    /** Find a better mp3's header: whether song [id] has an mp3, and how long it is. */
    fun audioInfo(id: Int): JSONObject = runBlocking {
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        val file = findAudioFile(context, song.title, song.artist)
        JSONObject()
            .put("hasAudio", file != null)
            .put("durationSeconds", file?.let { withContext(Dispatchers.IO) { audioFileDurationSeconds(it) } } ?: JSONObject.NULL)
    }

    /**
     * The web editor's "Find a better mp3": makes [body]'s `url` song [id]'s mp3 (replaceSongAudio
     * -- same as the native editor's 📺, re-syncing the lyrics included).
     */
    fun replaceAudio(id: Int, body: JSONObject): JSONObject = runBlocking {
        val url = body.optString("url").trim()
        require(url.isNotEmpty()) { "url is required" }
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        replaceSongAudio(context, songRepository, song, url).fold(
            onSuccess = { JSONObject().put("ok", true).put("resyncing", LyricSyncJobs.isSupported) },
            onFailure = { JSONObject().put("ok", false).put("message", "Download failed: ${it.message}") }
        )
    }
}

private fun YouTubeSearchResult.toJson(): JSONObject = JSONObject()
    .put("title", title)
    .put("uploaderName", uploaderName)
    .put("url", url)
    .put("durationSeconds", durationSeconds)
    .put("viewCount", viewCount)
