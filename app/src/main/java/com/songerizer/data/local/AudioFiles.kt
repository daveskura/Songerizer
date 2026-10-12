package com.songerizer.data.local

import android.content.Context
import java.io.File

/**
 * Filenames in audio/ are the song title with everything except letters and
 * digits stripped, case preserved (e.g. "All The Faces" -> AllTheFaces.mp3).
 */
fun sanitizeTitleForFilename(title: String): String = title.filter { it.isLetterOrDigit() }

/**
 * The base filename (no extension/suffix) new files for a song are written under: the sanitized
 * title, plus "_<SanitizedArtist>" when the song has an artist -- e.g. "Hallelujah" by Jeff
 * Buckley -> Hallelujah_JeffBuckley -- so two songs with the same title by different artists get
 * separate files. Empty when the title sanitizes to nothing.
 */
fun songFileBase(title: String, artist: String): String {
    val sanitizedTitle = sanitizeTitleForFilename(title)
    if (sanitizedTitle.isEmpty()) return ""
    val sanitizedArtist = sanitizeTitleForFilename(artist)
    return if (sanitizedArtist.isEmpty()) sanitizedTitle else "${sanitizedTitle}_$sanitizedArtist"
}

/**
 * Base names to look a song's files up under, in order: the artist-qualified [songFileBase],
 * then the title-only name every file used before artists were added to filenames (and that
 * hand-copied files may still use). Lookups fall back to the title-only name, so a song whose
 * title is shared with another artist's song may pick up that song's title-only file until it
 * gets an artist-qualified one of its own.
 */
private fun lookupBases(title: String, artist: String): List<String> =
    listOf(songFileBase(title, artist), sanitizeTitleForFilename(title)).filter { it.isNotEmpty() }.distinct()

private fun audioDir(context: Context): File? =
    context.applicationContext.getExternalFilesDir(null)?.let { File(it, "audio") }

/**
 * Resolves a file in the audio/ directory by name, falling back to a
 * case-insensitive match against the directory listing. The main mp3s are named
 * to match songFileBase() exactly, but the hand-copied backing tracks (see
 * guitarAudioFileFor) are often capitalized to taste -- e.g. the song "All for
 * Knot" has AllForKnot_guitar.mp3 -- so an exact-case lookup would miss them.
 */
private fun resolveAudioFile(context: Context, filename: String): File? {
    val audioDir = audioDir(context) ?: return null
    val exact = File(audioDir, filename)
    if (exact.exists()) return exact
    return audioDir.listFiles()?.firstOrNull { it.name.equals(filename, ignoreCase = true) }
}

/** Where a newly downloaded/recorded main mp3 for this song should be written. */
fun audioFileFor(context: Context, title: String, artist: String): File? {
    val base = songFileBase(title, artist)
    if (base.isEmpty()) return null
    return audioDir(context)?.let { File(it, "$base.mp3") }
}

/**
 * Locates a song's audio file in app-specific external storage
 * (/sdcard/Android/data/com.songerizer/files/audio/<Base>.mp3, see lookupBases),
 * matching the same "adb push, no reinstall" pattern used for songs.db --
 * see LocalDatabase.
 */
fun findAudioFile(context: Context, title: String, artist: String): File? =
    lookupBases(title, artist).firstNotNullOfOrNull { resolveAudioFile(context, "$it.mp3") }

/**
 * David records these guitar backing tracks externally and copies them onto
 * the device by hand -- same directory and naming as the main mp3,
 * with a literal "_guitar" suffix (e.g. "All The Faces" -> AllTheFaces_guitar.mp3).
 */
fun guitarAudioFileFor(context: Context, title: String, artist: String): File? {
    val base = songFileBase(title, artist)
    if (base.isEmpty()) return null
    return audioDir(context)?.let { File(it, "${base}_guitar.mp3") }
}

fun findGuitarAudioFile(context: Context, title: String, artist: String): File? =
    lookupBases(title, artist).firstNotNullOfOrNull { resolveAudioFile(context, "${it}_guitar.mp3") }

/**
 * Moves a song's audio, guitar-track and recording files to the names for its new title/artist,
 * after a rename in the songs table. Only files under the old artist-qualified name are moved
 * unless [includeTitleOnlyFiles] -- callers pass false when another song still has the old
 * title, since the title-only files may be that song's. Never overwrites an existing file;
 * returns a description of each file that couldn't be moved (empty when all went fine).
 */
fun renameSongFiles(
    context: Context,
    oldTitle: String,
    oldArtist: String,
    newTitle: String,
    newArtist: String,
    includeTitleOnlyFiles: Boolean
): List<String> {
    if (oldTitle == newTitle && oldArtist == newArtist) return emptyList()
    val newBase = songFileBase(newTitle, newArtist)
    if (newBase.isEmpty()) return emptyList()
    val oldTitleOnly = sanitizeTitleForFilename(oldTitle)
    val oldQualified = songFileBase(oldTitle, oldArtist)
    val oldBases = buildList {
        if (oldQualified != oldTitleOnly) add(oldQualified)
        if (includeTitleOnlyFiles) add(oldTitleOnly)
    }.filter { it.isNotEmpty() }
    val audio = audioDir(context)
    val recordings = recordingsDir(context)
    val failures = mutableListOf<String>()

    fun move(dir: File?, oldName: (String) -> String, newName: String) {
        dir ?: return
        val source = oldBases.firstNotNullOfOrNull { base ->
            File(dir, oldName(base)).takeIf { it.exists() }
                ?: dir.listFiles()?.firstOrNull { it.name.equals(oldName(base), ignoreCase = true) }
        } ?: return
        if (source.name == newName) return
        val target = File(dir, newName)
        // A case-only rename looks like a collision on case-insensitive storage, so go via a temp name.
        if (source.name.equals(newName, ignoreCase = true)) {
            val temp = File(dir, "$newName.renaming")
            if (source.renameTo(temp) && temp.renameTo(target)) return
            failures += "${source.name} -> $newName"
            return
        }
        if (target.exists()) {
            failures += "${source.name} -> $newName (a file with that name already exists)"
            return
        }
        if (!source.renameTo(target)) failures += "${source.name} -> $newName"
    }

    move(audio, { "$it.mp3" }, "$newBase.mp3")
    move(audio, { "${it}_guitar.mp3" }, "${newBase}_guitar.mp3")
    for (slot in 1..MAX_RECORDINGS_PER_SONG) {
        move(recordings, { "$it-$slot.m4a" }, "$newBase-$slot.m4a")
    }
    return failures
}

/**
 * One-time snapshot of the audio/ directory for checking many songs at once (e.g. building the
 * dynamic playlists). findAudioFile/findGuitarAudioFile fall back to a full directory listing on
 * every exact-name miss -- across the whole library that's hundreds of listings of a slow
 * external-storage directory -- whereas this lists it once and answers each lookup from memory,
 * with the same case-insensitive matching.
 */
class AudioDirSnapshot(context: Context) {
    private val files: List<File> = audioDir(context)?.listFiles()?.toList() ?: emptyList()
    private val filesByName = files.associateBy { it.name }
    private val filesByLowerName = files.associateBy { it.name.lowercase() }

    // Exact name first, then case-insensitive -- same precedence as resolveAudioFile.
    private fun resolve(filename: String): File? =
        filesByName[filename] ?: filesByLowerName[filename.lowercase()]

    fun findAudioFile(title: String, artist: String): File? =
        lookupBases(title, artist).firstNotNullOfOrNull { resolve("$it.mp3") }

    fun findGuitarAudioFile(title: String, artist: String): File? =
        lookupBases(title, artist).firstNotNullOfOrNull { resolve("${it}_guitar.mp3") }
}
