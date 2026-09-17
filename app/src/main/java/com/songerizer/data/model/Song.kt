package com.songerizer.data.model

data class Song(
    val id: Int,
    val title: String,
    val artist: String,
    val content: String = "",
    val songKey: String = "",
    val capo: String = "",
    val rank: String = "",
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val channels: Int? = null,
    val durationMs: Long? = null,
    val fileSizeBytes: Long? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val albumArtist: String? = null,
    val composer: String? = null,
    val discNumber: Int? = null,
    val metadataFetchedAt: String? = null,
    val tempoBpm: Double? = null,
    val wordCount: Int? = null,
    val wordDensityWpm: Double? = null
)
