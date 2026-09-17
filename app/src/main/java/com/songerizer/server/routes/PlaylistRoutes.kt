package com.songerizer.server.routes

import android.content.Context
import com.songerizer.data.repository.DynamicPlaylists
import com.songerizer.data.repository.PlaylistRepository
import com.songerizer.data.repository.SongRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * `/api/playlists*` -- merges [DynamicPlaylists] (computed live, negative ids) with saved
 * playlists from [PlaylistRepository], exactly like KasemScreen's playlist picker does natively.
 */
class PlaylistRoutes(
    private val context: Context,
    private val playlistRepository: PlaylistRepository,
    private val songRepository: SongRepository
) {
    fun list(): JSONObject = runBlocking {
        val allSongs = songRepository.getAllSongs("title COLLATE NOCASE")
        val dynamic = DynamicPlaylists.getAll(context, allSongs)
        val saved = playlistRepository.getAllPlaylists()
        JSONObject().put("playlists", JSONArray((dynamic + saved).map { it.toJson() }))
    }

    fun songsFor(id: Int): JSONObject = runBlocking {
        val songs = if (DynamicPlaylists.isDynamic(id)) {
            DynamicPlaylists.songsFor(id, context, songRepository.getAllSongs("title COLLATE NOCASE"))
        } else {
            playlistRepository.getSongsForPlaylist(id)
        }
        JSONObject().put("songs", JSONArray(songs.map { it.toJson() }))
    }

    fun create(body: JSONObject): JSONObject = runBlocking {
        val name = body.optString("name").trim()
        require(name.isNotEmpty()) { "name is required" }
        val songIds = body.optJSONArray("songIds")?.let { arr -> (0 until arr.length()).map { arr.getInt(it) } }.orEmpty()
        val id = playlistRepository.createPlaylist(name, songIds)
        JSONObject().put("ok", true).put("id", id)
    }

    fun update(id: Int, body: JSONObject): JSONObject = runBlocking {
        val name = body.optString("name", "")
        if (name.isNotBlank()) playlistRepository.renamePlaylist(id, name)
        body.optJSONArray("songIds")?.let { arr ->
            playlistRepository.setPlaylistSongs(id, (0 until arr.length()).map { arr.getInt(it) })
        }
        JSONObject().put("ok", true)
    }

    fun delete(id: Int): JSONObject = runBlocking {
        playlistRepository.deletePlaylist(id)
        JSONObject().put("ok", true)
    }
}
