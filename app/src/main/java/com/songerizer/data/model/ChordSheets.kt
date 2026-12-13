package com.songerizer.data.model

/** A chord-sheet site the chord finder searches. [domains] are what the web search is limited to. */
data class ChordSite(val name: String, val domains: List<String>)

/** A site that has the song, and the page for it. */
data class ChordSiteHit(val site: ChordSite, val url: String, val title: String)

/** Free chord-sheet sites (sheet-music shops are left out: they sell licensed copies). */
val CHORD_SITES = listOf(
    ChordSite("Ultimate Guitar", listOf("ultimate-guitar.com")),
    ChordSite("Cifra Club", listOf("cifraclub.com", "cifraclub.com.br")),
    ChordSite("Banana Cifras", listOf("bananacifras.com")),
    ChordSite("Chordie", listOf("chordie.com")),
    ChordSite("Ukutabs", listOf("ukutabs.com")),
    ChordSite("BigChords", listOf("bigchords.com")),
    ChordSite("AZChords", listOf("azchords.com")),
    ChordSite("GuitarSongs.club", listOf("guitarsongs.club")),
    ChordSite("Guitartabs.cc", listOf("guitartabs.cc")),
    ChordSite("Tabs.vn", listOf("tabs.vn"))
)

private fun slugWords(s: String): List<String> =
    s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 || it.any(Char::isDigit) }

/**
 * Picks, for each site, the first search result that looks like this song's page: on the site's
 * domain, and with every word of the title in its URL or page title (so artist pages, other
 * songs and search pages drop out). Sites without such a result are left out.
 */
fun chordSiteHits(
    hits: List<Pair<String, String>>, // url, page title
    songTitle: String,
    sites: List<ChordSite> = CHORD_SITES
): List<ChordSiteHit> {
    val titleWords = slugWords(songTitle)
    return sites.mapNotNull { site ->
        hits.firstOrNull { (url, pageTitle) ->
            val host = Regex("^https?://([^/]+)").find(url)?.groupValues?.get(1)?.lowercase() ?: return@firstOrNull false
            val onSite = site.domains.any { host == it || host.endsWith(".$it") }
            val haystack = (slugWords(url) + slugWords(pageTitle)).toSet()
            onSite && titleWords.all { it in haystack }
        }?.let { (url, pageTitle) -> ChordSiteHit(site, url, pageTitle) }
    }
}

private val CHORD_TOKEN = Regex(
    """\(?[A-G][#b]?(m|maj|min|dim|aug|sus|add|M)?\d*(sus\d*|add\d*|maj\d*|b\d+|#\d+)*(/[A-G][#b]?)?\)?"""
)
private val NON_CHORD_OK = Regex("""\|+|x\d+|\d+x|-+|/|N\.?C\.?|%|\.+""", RegexOption.IGNORE_CASE)
private val BRACKET_SECTION = Regex("""^\s*\[([A-Za-z][A-Za-z0-9 \-']*)]\s*$""")
private val TAB_LINE = Regex("""^\s*[EADGBe]\s*[|:]""")

/** True when [line] is only chords (plus bar lines, repeat marks and the like). */
fun isChordLine(line: String): Boolean {
    val tokens = line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return false
    var chords = 0
    for (t in tokens) {
        when {
            CHORD_TOKEN.matches(t) -> chords++
            NON_CHORD_OK.matches(t) -> {}
            else -> return false
        }
    }
    return chords > 0
}

/**
 * Converts a chord sheet written the usual web way -- each chord line sitting above the lyric line
 * it belongs to -- into the app's inline format, "[G]words [D]more words". A chord goes before
 * the character under it (or at the end of a shorter lyric line). Chord lines with no lyric line
 * under them (intros, solos) become a row of [chords]. Section labels in brackets ("[Chorus]")
 * become "Chorus:", since brackets mean a chord here. Tab lines and everything else stay as is.
 */
fun chordsOverLyricsToInline(sheet: String): String {
    val lines = sheet.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ")
        .replace(' ', ' ').lines()
    val out = mutableListOf<String>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i].trimEnd()
        val section = BRACKET_SECTION.find(line)
        when {
            section != null && !CHORD_TOKEN.matches(section.groupValues[1].trim()) ->
                out += section.groupValues[1].trim() + ":"
            isChordLine(line) && !TAB_LINE.containsMatchIn(line) -> {
                val next = lines.getOrNull(i + 1)?.trimEnd()
                val nextIsLyric = next != null && next.isNotBlank() && !isChordLine(next) &&
                    BRACKET_SECTION.find(next) == null && !TAB_LINE.containsMatchIn(next)
                if (nextIsLyric) {
                    out += mergeChordsIntoLyric(line, next!!)
                    i++
                } else {
                    out += chordPositions(line).joinToString(" ") { "[${it.second}]" }
                }
            }
            else -> out += line
        }
        i++
    }
    return out.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
}

/** (column, chord) for each chord on a chord line; parentheses around a chord are dropped. */
private fun chordPositions(chordLine: String): List<Pair<Int, String>> =
    Regex("\\S+").findAll(chordLine)
        .filter { CHORD_TOKEN.matches(it.value) }
        .map { it.range.first to it.value.trim('(', ')') }
        .toList()

private fun mergeChordsIntoLyric(chordLine: String, lyric: String): String {
    val sb = StringBuilder(lyric)
    val positions = chordPositions(chordLine)
    // Chords past the end of the lyric line follow it, one space apart, in order.
    val (inside, after) = positions.partition { it.first < lyric.length }
    for ((col, chord) in inside.asReversed()) sb.insert(col, "[$chord]")
    for ((_, chord) in after) sb.append(" [").append(chord).append(']')
    return sb.toString().trimEnd()
}
