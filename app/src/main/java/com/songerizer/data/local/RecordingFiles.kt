package com.songerizer.data.local

import android.content.Context
import java.io.File

internal const val MAX_RECORDINGS_PER_SONG = 2

internal fun recordingsDir(context: Context): File? =
    context.applicationContext.getExternalFilesDir(null)?.let { File(it, "recordings") }

/**
 * Up to MAX_RECORDINGS_PER_SONG recordings per song, in app-specific external
 * storage (/sdcard/Android/data/com.songerizer/files/recordings/), one file per
 * slot: <Base>-<slot>.m4a. Same naming/storage convention as audio/ in
 * AudioFiles.kt (see songFileBase): an existing title-only file is used if the
 * slot has one, otherwise the artist-qualified name.
 */
fun recordingSlotFile(context: Context, title: String, artist: String, slot: Int): File? {
    val base = songFileBase(title, artist)
    if (base.isEmpty()) return null
    val dir = recordingsDir(context) ?: return null
    val qualified = File(dir, "$base-$slot.m4a")
    if (qualified.exists()) return qualified
    val titleOnly = File(dir, "${sanitizeTitleForFilename(title)}-$slot.m4a")
    return if (titleOnly.exists()) titleOnly else qualified
}

/** All recording slots for a song, in order. A slot's file may or may not exist yet. */
fun recordingSlots(context: Context, title: String, artist: String): List<File> =
    (1..MAX_RECORDINGS_PER_SONG).mapNotNull { recordingSlotFile(context, title, artist, it) }
