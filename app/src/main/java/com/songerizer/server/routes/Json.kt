package com.songerizer.server.routes

import com.songerizer.data.model.Playlist
import com.songerizer.data.model.SavedFrequency
import com.songerizer.data.model.Song
import org.json.JSONObject

// Plain data-class -> JSONObject mappers shared by every route file. A null field is simply
// omitted from the JSON (org.json's put(key, null) removes the key) rather than serialized as
// an explicit null -- callers on the JS side should treat a missing field the same as null.

fun Song.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("title", title)
    .put("artist", artist)
    .put("content", content)
    .put("songKey", songKey)
    .put("capo", capo)
    .put("rank", rank)
    .put("bitrateKbps", bitrateKbps)
    .put("sampleRateHz", sampleRateHz)
    .put("channels", channels)
    .put("durationMs", durationMs)
    .put("fileSizeBytes", fileSizeBytes)
    .put("album", album)
    .put("trackNumber", trackNumber)
    .put("year", year)
    .put("genre", genre)
    .put("albumArtist", albumArtist)
    .put("composer", composer)
    .put("discNumber", discNumber)
    .put("metadataFetchedAt", metadataFetchedAt)
    .put("tempoBpm", tempoBpm)

fun Playlist.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("name", name)
    .put("songCount", songCount)
    .put("isDynamic", isDynamic)

fun SavedFrequency.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("frequencyHz", frequencyHz)
    .put("comment", comment)
