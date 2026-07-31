package com.songerizer.data.local

import android.content.Context
import java.io.File

/**
 * Filenames in audio/ are the song title with everything except letters and
 * digits stripped, case preserved (e.g. "All The Faces" -> AllTheFaces.mp3).
 */
fun sanitizeTitleForFilename(title: String): String = title.filter { it.isLetterOrDigit() }

fun audioFileFor(context: Context, title: String): File? {
    val sanitized = sanitizeTitleForFilename(title)
    if (sanitized.isEmpty()) return null
    val externalDir = context.applicationContext.getExternalFilesDir(null) ?: return null
    return File(externalDir, "audio/$sanitized.mp3")
}

/**
 * Locates a song's audio file in app-specific external storage
 * (/sdcard/Android/data/com.songerizer/files/audio/<SanitizedTitle>.mp3),
 * matching the same "adb push, no reinstall" pattern used for songs.db --
 * see LocalDatabase.
 */
fun findAudioFile(context: Context, title: String): File? {
    val file = audioFileFor(context, title) ?: return null
    return if (file.exists()) file else null
}
