package com.songerizer.data.model

data class Playlist(
    val id: Int,
    val name: String,
    val songCount: Int = 0,
    /** True for a DynamicPlaylists entry -- computed live, not stored in the playlists table. */
    val isDynamic: Boolean = false
)
