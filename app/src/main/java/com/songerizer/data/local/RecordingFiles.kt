package com.songerizer.data.local

import android.content.Context
import java.io.File

private const val MAX_RECORDINGS_PER_SONG = 2

/**
 * Up to MAX_RECORDINGS_PER_SONG recordings per song, in app-specific external
 * storage (/sdcard/Android/data/com.songerizer/files/recordings/), one file per
 * slot: <SanitizedTitle>-<slot>.m4a. Same sanitization/storage convention as
 * audio/ in AudioFiles.kt.
 */
fun recordingSlotFile(context: Context, title: String, slot: Int): File? {
    val sanitized = sanitizeTitleForFilename(title)
    if (sanitized.isEmpty()) return null
    val externalDir = context.applicationContext.getExternalFilesDir(null) ?: return null
    return File(externalDir, "recordings/$sanitized-$slot.m4a")
}

/** All recording slots for a song, in order. A slot's file may or may not exist yet. */
fun recordingSlots(context: Context, title: String): List<File> =
    (1..MAX_RECORDINGS_PER_SONG).mapNotNull { recordingSlotFile(context, title, it) }
