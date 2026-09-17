package com.songerizer.data.local

import android.content.Context
import java.io.File

/**
 * Filenames in audio/ are the song title with everything except letters and
 * digits stripped, case preserved (e.g. "All The Faces" -> AllTheFaces.mp3).
 */
fun sanitizeTitleForFilename(title: String): String = title.filter { it.isLetterOrDigit() }

/**
 * Resolves a file in the audio/ directory by name, falling back to a
 * case-insensitive match against the directory listing. The main mp3s are named
 * to match sanitizeTitleForFilename() exactly, but the hand-copied backing
 * tracks (see guitarAudioFileFor) are often capitalized to taste -- e.g. the
 * song "All for Knot" has AllForKnot_guitar.mp3 -- so an exact-case lookup would
 * miss them.
 */
private fun resolveAudioFile(context: Context, filename: String): File? {
    val externalDir = context.applicationContext.getExternalFilesDir(null) ?: return null
    val audioDir = File(externalDir, "audio")
    val exact = File(audioDir, filename)
    if (exact.exists()) return exact
    return audioDir.listFiles()?.firstOrNull { it.name.equals(filename, ignoreCase = true) }
}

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
    val sanitized = sanitizeTitleForFilename(title)
    if (sanitized.isEmpty()) return null
    return resolveAudioFile(context, "$sanitized.mp3")
}

/**
 * David records these guitar backing tracks externally and copies them onto
 * the device by hand -- same directory and sanitization as the main mp3,
 * with a literal "_guitar" suffix (e.g. "All The Faces" -> AllTheFaces_guitar.mp3).
 */
fun guitarAudioFileFor(context: Context, title: String): File? {
    val sanitized = sanitizeTitleForFilename(title)
    if (sanitized.isEmpty()) return null
    val externalDir = context.applicationContext.getExternalFilesDir(null) ?: return null
    return File(externalDir, "audio/${sanitized}_guitar.mp3")
}

fun findGuitarAudioFile(context: Context, title: String): File? {
    val sanitized = sanitizeTitleForFilename(title)
    if (sanitized.isEmpty()) return null
    return resolveAudioFile(context, "${sanitized}_guitar.mp3")
}
