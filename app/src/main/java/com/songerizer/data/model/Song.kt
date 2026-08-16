package com.songerizer.data.model

data class Song(
    val id: Int,
    val title: String,
    val artist: String,
    val content: String = "",
    val songKey: String = "",
    val capo: String = "",
    val rank: String = ""
)
