package com.songerizer.data.model

/**
 * Transposes the bracketed chords in song content (e.g. "[G]Well it's a [D/F#]long way") by
 * whole semitones, for the song views' half-step up/down buttons. A shift is view-only until the
 * Songbook's Save writes it back (SongRepository.saveTransposed). Mirrored in web/app.js (transposeChord) so the browser views shift identically.
 *
 * Brackets also hold section labels ("[Chorus]", "[Bridge]", "[Riff 2 x2]"), so a bracket is only
 * transposed when its whole text parses as a chord -- anything else is left exactly as written.
 */

private const val CHORD_SUFFIX =
    """(?:maj|min|mi|m|M|dim|aug|sus|[Aa]dd(?:[A-G][#b]?)?|no|[0-9]|\+|\(|\)|[#b](?=[0-9]))*"""

private val CHORD_REGEX = Regex("""^[A-Ga-g][#b]?$CHORD_SUFFIX(?:/[A-G][#b]?$CHORD_SUFFIX)?$""")

// Note letters that get shifted: the root, a slash bass note, and an "add" note (e.g. CaddD).
private val CHORD_NOTE_REGEX = Regex("""(^|/|[Aa]dd)([A-Ga-g])([#b]?)""")

private val SHARP_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val FLAT_NAMES = listOf("C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B")
private val NATURAL_PITCH = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)

/** True when [text] (ignoring surrounding whitespace) is a single chord such as "G", "F#m7" or "D/F#". */
fun isChord(text: String): Boolean = CHORD_REGEX.matches(text.trim())

/**
 * [chord] shifted by [semitones], or unchanged if it isn't a recognizable chord. Spelled with
 * flats when the original root was a flat (Bb -> B -> C...), otherwise sharps; a lowercase root
 * stays lowercase.
 */
fun transposeChord(chord: String, semitones: Int): String {
    val trimmed = chord.trim()
    if (semitones % 12 == 0 || !CHORD_REGEX.matches(trimmed)) return chord
    val names = if (trimmed.getOrNull(1) == 'b') FLAT_NAMES else SHARP_NAMES
    return CHORD_NOTE_REGEX.replace(trimmed) { match ->
        val (prefix, letter, accidental) = match.destructured
        val pitch = NATURAL_PITCH.getValue(letter[0].uppercaseChar()) +
            when (accidental) { "#" -> 1; "b" -> -1; else -> 0 } + semitones
        val name = names[Math.floorMod(pitch, 12)]
        prefix + if (letter[0].isLowerCase()) name.lowercase() else name
    }
}

/** Every bracketed chord in [content] shifted by [semitones]; non-chord brackets untouched. */
fun transposeContent(content: String, semitones: Int): String =
    if (semitones % 12 == 0) content
    else Regex("""\[([^\]]+)]""").replace(content) { "[" + transposeChord(it.groupValues[1], semitones) + "]" }

/** "+2", "-1", or "" for no shift -- the label shown next to the transpose buttons. */
fun transposeLabel(semitones: Int): String = when {
    semitones > 0 -> "+$semitones"
    semitones < 0 -> "$semitones"
    else -> ""
}
