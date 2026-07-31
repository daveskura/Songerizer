package com.songerizer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.local.audioFileFor
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.model.Song
import com.songerizer.data.remote.YouTubeSearchResult
import com.songerizer.data.remote.downloadYouTubeAudio
import com.songerizer.data.remote.searchYouTube
import com.songerizer.data.repository.SongRepository
import com.songerizer.data.repository.StatsRepository
import com.songerizer.ui.theme.SongerizerTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val localDatabase = LocalDatabase(this)
        val songRepository = SongRepository(localDatabase)
        val statsRepository = StatsRepository(localDatabase)

        setContent {
            SongerizerTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    SongerizerApp(
                        songRepository = songRepository,
                        statsRepository = statsRepository,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

private enum class MenuOption(val label: String) {
    SIMON("Simon"),
    DYLAN("Dylan"),
    KASEM("Kasem"),
    ROCKYOKIE("Rockyokie"),
    RECORDING_STUDIO("Recording Studio"),
    EINSTEIN("Einstein"),
    ABOUT("About")
}

@Composable
fun SongerizerApp(
    songRepository: SongRepository,
    statsRepository: StatsRepository,
    modifier: Modifier = Modifier
) {
    var currentScreen by remember { mutableStateOf<MenuOption?>(null) }
    var songToEdit by remember { mutableStateOf<Song?>(null) }
    var simonSelectedSong by remember { mutableStateOf<Song?>(null) }
    var kasemSelectedResult by remember { mutableStateOf<YouTubeSearchResult?>(null) }

    when (currentScreen) {
        null -> MainMenuScreen(onSelect = { currentScreen = it }, modifier = modifier)
        MenuOption.SIMON -> SongListScreen(
            songRepository = songRepository,
            statsRepository = statsRepository,
            selectedSong = simonSelectedSong,
            onSelectedSongChange = { simonSelectedSong = it },
            onBack = { currentScreen = null },
            onEditSong = { song ->
                songToEdit = song
                currentScreen = MenuOption.DYLAN
            },
            modifier = modifier
        )
        MenuOption.DYLAN -> DylanScreen(
            songRepository = songRepository,
            songToEdit = songToEdit,
            onBack = { editedSong ->
                songToEdit = null
                if (editedSong != null) {
                    simonSelectedSong = editedSong
                    currentScreen = MenuOption.SIMON
                } else {
                    currentScreen = null
                }
            },
            modifier = modifier
        )
        MenuOption.ABOUT -> AboutScreen(onBack = { currentScreen = null }, modifier = modifier)
        MenuOption.KASEM -> KasemScreen(
            onBack = { currentScreen = null },
            onResultSelected = { result ->
                kasemSelectedResult = result
                currentScreen = MenuOption.ROCKYOKIE
            },
            modifier = modifier
        )
        MenuOption.ROCKYOKIE -> RockyokieScreen(
            songRepository = songRepository,
            youTubeResult = kasemSelectedResult,
            onBack = {
                kasemSelectedResult = null
                currentScreen = MenuOption.KASEM
            },
            modifier = modifier
        )
        else -> PlaceholderScreen(
            title = currentScreen!!.label,
            onBack = { currentScreen = null },
            modifier = modifier
        )
    }
}

@Composable
private fun MainMenuScreen(onSelect: (MenuOption) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxHeight().padding(16.dp)) {
        Text(
            text = "Songerizer",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 24.dp)
        )
        MenuOption.entries.forEach { option ->
            Button(
                onClick = { onSelect(option) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Text(option.label, fontSize = 18.sp)
            }
        }
    }
}

private data class AboutEntry(val name: String, val description: String)

private val ABOUT_ENTRIES = listOf(
    AboutEntry(
        "Simon",
        "Simon is the “serious about the catalog” one—every song lives here with " +
            "scrollable lyrics and chords, plus the option to play MP3s if you want the audio " +
            "version of “I swear I knew this already.”"
    ),
    AboutEntry(
        "Dylan",
        "Dylan is for the “what if I just wrote one line?” moments. It’s where new " +
            "song ideas go to be captured—lyrics and chords, no judgment, and definitely no " +
            "pressure to become a hit."
    ),
    AboutEntry(
        "Einstein",
        "Einstein is the “let’s pretend we’re organizing the universe” section. " +
            "It builds sets of songs that belong together for… any reason. Sometimes it’s " +
            "theme. Sometimes it’s vibes. Sometimes it’s because your brain said, “These " +
            "should meet.”"
    ),
    AboutEntry(
        "Rockyokie",
        "Rockyokie is where a Kasem search result turns into an actual song—play the " +
            "YouTube video right there, fill in the title, artist, capo, and lyrics, and " +
            "hit save to pull the audio down as an MP3 and file the details in your catalog."
    ),
    AboutEntry(
        "Recording Studio",
        "Recording Studio is the “I can do it myself” room. Record simple audio, save it " +
            "as an MP3, and carry your musical brainwaves around like you’re in a documentary."
    ),
    AboutEntry(
        "Kasem",
        "Kasem is the “content from the internet, but make it usable” wizard. Search on " +
            "YouTube by artist, title, partial lyrics, and more—then convert to MP3 so it can " +
            "live on your mobile device where it belongs."
    )
)

@Composable
private fun AboutScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxHeight()) {
        Button(onClick = onBack, modifier = Modifier.padding(bottom = 16.dp)) {
            Text("Back")
        }
        Text(
            text = "About",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp)
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            ABOUT_ENTRIES.forEach { entry ->
                Text(
                    text = entry.name,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Text(
                    text = entry.description,
                    fontSize = 16.sp,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
            }
        }
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

private fun formatViewCount(viewCount: Long): String {
    if (viewCount < 0) return "? views"
    val value = when {
        viewCount >= 1_000_000_000 -> "%.1fB".format(viewCount / 1_000_000_000.0)
        viewCount >= 1_000_000 -> "%.1fM".format(viewCount / 1_000_000.0)
        viewCount >= 1_000 -> "%.1fK".format(viewCount / 1_000.0)
        else -> viewCount.toString()
    }
    return "$value views"
}

@Composable
private fun KasemScreen(
    onBack: () -> Unit,
    onResultSelected: (YouTubeSearchResult) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<YouTubeSearchResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun runSearch() {
        isSearching = true
        statusMessage = null
        scope.launch {
            searchYouTube(query)
                .onSuccess { results = it }
                .onFailure { statusMessage = "Search failed: ${it.message}" }
            isSearching = false
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Button(onClick = onBack, modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Back to Menu")
        }
        Text(
            text = "Kasem — Find Songs on YouTube",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Artist, title, lyric snippet, or a YouTube link") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        Row(modifier = Modifier.padding(bottom = 8.dp)) {
            Button(
                enabled = !isSearching && query.isNotBlank(),
                onClick = { runSearch() },
                modifier = Modifier.padding(end = 8.dp)
            ) {
                Text(if (isSearching) "Searching…" else "Search")
            }
            if (query.startsWith("http://") || query.startsWith("https://")) {
                Button(
                    onClick = {
                        onResultSelected(
                            YouTubeSearchResult(
                                title = "",
                                uploaderName = "",
                                url = query,
                                durationSeconds = 0,
                                viewCount = -1
                            )
                        )
                    }
                ) {
                    Text("Open Link")
                }
            }
        }

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(results) { result ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onResultSelected(result) }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                ) {
                    Text(text = result.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "${result.uploaderName}  •  ${formatDuration(result.durationSeconds)}  •  " +
                            formatViewCount(result.viewCount),
                        fontSize = 14.sp
                    )
                }
                HorizontalDivider()
            }
            if (results.isEmpty() && !isSearching) {
                item { Text("----------------", fontSize = 21.sp) }
            }
        }
    }
}

@Composable
private fun RockyokieScreen(
    songRepository: SongRepository,
    youTubeResult: YouTubeSearchResult?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var title by remember(youTubeResult) { mutableStateOf(youTubeResult?.title ?: "") }
    var artist by remember(youTubeResult) { mutableStateOf(youTubeResult?.uploaderName ?: "") }
    var capo by remember(youTubeResult) { mutableStateOf("") }
    var content by remember(youTubeResult) { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(modifier = modifier.fillMaxHeight()) {
        Button(onClick = onBack, modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Back to Search")
        }
        Text(
            text = "Rockyokie — Save from YouTube",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        if (youTubeResult == null) {
            Text("No video selected.")
            return@Column
        }

        Button(
            onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(youTubeResult.url)))
                } catch (e: ActivityNotFoundException) {
                    statusMessage = "No browser or YouTube app installed to open this link"
                }
            },
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            Text("▶ Watch on YouTube")
        }

        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("Title") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = artist,
            onValueChange = { artist = it },
            label = { Text("Artist") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = capo,
            onValueChange = { capo = it },
            label = { Text("Capo") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            label = { Text("Lyrics / Chords") },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(bottom = 8.dp)
        )

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
        }

        Button(
            enabled = !isSaving && title.isNotBlank(),
            onClick = {
                isSaving = true
                statusMessage = null
                scope.launch {
                    val audioFile = audioFileFor(context, title)
                    if (audioFile == null) {
                        statusMessage = "Save failed: couldn't resolve a file name for this title"
                        isSaving = false
                        return@launch
                    }
                    downloadYouTubeAudio(youTubeResult.url, audioFile)
                        .onSuccess {
                            try {
                                songRepository.upsertSong(
                                    originalTitle = null,
                                    title = title,
                                    artist = artist,
                                    capo = capo,
                                    content = content
                                )
                                statusMessage = "Saved."
                            } catch (e: Exception) {
                                statusMessage = "Saved audio, but DB save failed: ${e.message}"
                            }
                        }
                        .onFailure { statusMessage = "Download failed: ${it.message}" }
                    isSaving = false
                }
            }
        ) {
            Text(if (isSaving) "Saving…" else "Save")
        }
    }
}

@Composable
private fun PlaceholderScreen(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxHeight()) {
        Button(onClick = onBack, modifier = Modifier.padding(bottom = 16.dp)) {
            Text("Back")
        }
        Text(
            text = title,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text("Coming soon", fontSize = 18.sp)
    }
}

private data class ChordProgression(val progression: String, val example: String, val useWhen: String)

private val COMMON_CHORD_PROGRESSIONS = listOf(
    ChordProgression("I – V – vi – IV", "C – G – Am – F", "The most-used loop in pop/rock; a safe default for a whole song, verse, or chorus."),
    ChordProgression("vi – IV – I – V", "Am – F – C – G", "Same 4 chords starting on the minor; gives verses a wistful feel before resolving."),
    ChordProgression("I – IV – V", "C – F – G", "The 3-chord rock & roll / country backbone; simple and driving."),
    ChordProgression("I – vi – IV – V", "C – Am – F – G", "The 1950s doo-wop progression; warm, nostalgic, good for romantic ballads."),
    ChordProgression("ii – V – I", "Dm – G – C", "The jazz turnaround; smooth and resolved, good for jazzy sections or endings."),
    ChordProgression("I – IV – vi – V", "C – F – Am – G", "Pop variant with a lift on the vi chord; common in uplifting choruses."),
    ChordProgression("vi – V – IV – V", "Am – G – F – G", "Minor-leaning loop with unresolved tension; good for moody verses that build."),
    ChordProgression("i – VI – III – VII", "Am – F – C – G", "Anthemic minor-key progression; driving, epic-feeling choruses."),
    ChordProgression("I – V – vi – iii – IV – I – IV – V", "C – G – Am – Em – F – C – F – G", "The \"Canon\" progression; gentle, cinematic build across a verse and chorus."),
    ChordProgression("I – I – I – I – IV – IV – I – I – V – IV – I – V", "12-bar blues in C", "The blues/boogie backbone; use for blues, rockabilly, or a bluesy jam section.")
)

@Composable
private fun DylanScreen(
    songRepository: SongRepository,
    songToEdit: Song?,
    onBack: (Song?) -> Unit,
    modifier: Modifier = Modifier
) {
    val originalTitle = remember(songToEdit) { songToEdit?.title }
    var title by remember(songToEdit) { mutableStateOf(songToEdit?.title ?: "") }
    var capo by remember(songToEdit) { mutableStateOf(songToEdit?.capo ?: "") }
    var tempo by remember(songToEdit) { mutableStateOf("") }
    var content by remember(songToEdit) { mutableStateOf(songToEdit?.content ?: "") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showChordProgressions by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(modifier = modifier.fillMaxHeight()) {
        Button(
            onClick = {
                onBack(songToEdit?.copy(title = title, capo = capo, content = content))
            },
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            Text(if (originalTitle != null) "Back" else "Back to Menu")
        }
        Text(
            text = if (originalTitle != null) "Dylan — Edit Song" else "Dylan — New Song",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("Title") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            OutlinedTextField(
                value = capo,
                onValueChange = { capo = it },
                label = { Text("Capo") },
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            OutlinedTextField(
                value = tempo,
                onValueChange = { tempo = it },
                label = { Text("Tempo") },
                modifier = Modifier.weight(1f)
            )
        }

        OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            label = { Text("Lyrics / Chords") },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(bottom = 8.dp)
        )

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
        }

        Button(
            onClick = { showChordProgressions = !showChordProgressions },
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            Text(if (showChordProgressions) "Hide Chord Progressions" else "Suggest Chords")
        }

        if (showChordProgressions) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 8.dp)
            ) {
                COMMON_CHORD_PROGRESSIONS.forEach { entry ->
                    Text(
                        text = "${entry.progression}  (${entry.example})",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(text = entry.useWhen, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp))
                }
            }
        }

        Button(
            enabled = title.isNotBlank(),
            onClick = {
                scope.launch {
                    try {
                        songRepository.upsertSong(
                            originalTitle = originalTitle,
                            title = title,
                            capo = capo,
                            content = content
                        )
                        if (originalTitle == null) {
                            title = ""
                            capo = ""
                            tempo = ""
                            content = ""
                        }
                        statusMessage = "Saved."
                    } catch (e: Exception) {
                        statusMessage = "Save failed: ${e.message}"
                    }
                }
            }
        ) {
            Text(if (originalTitle != null) "Update Song" else "Save Song")
        }
    }
}

@Composable
fun SongListScreen(
    songRepository: SongRepository,
    statsRepository: StatsRepository,
    selectedSong: Song?,
    onSelectedSongChange: (Song?) -> Unit,
    onBack: () -> Unit,
    onEditSong: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var songCount by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        songCount = statsRepository.getSongCount()
    }

    if (selectedSong != null) {
        SongDetailScreen(
            song = selectedSong,
            onBack = { onSelectedSongChange(null) },
            onEdit = onEditSong,
            modifier = modifier
        )
        return
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Button(onClick = onBack, modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Back to Menu")
        }
        Text(
            text = if (songCount != null) "Total Songs: $songCount" else "Loading stats...",
            modifier = Modifier.padding(bottom = 16.dp)
        )
        Button(onClick = { scope.launch { songs = songRepository.getAllSongs("last_viewed") } }) {
            Text("Fetch All Songs sorted by Never viewed")
        }
        Button(onClick = { scope.launch { songs = songRepository.getRankedSongs("1", "title") } }) {
            Text("Fetch Songs Where Rank=1")
        }
        Button(onClick = { scope.launch { songs = songRepository.getRankedSongs("", "`rank`") } }) {
            Text("Fetch Songs Where Rank is blank")
        }
        Button(onClick = { scope.launch { songs = songRepository.getRankedSongs("10", "title") } }) {
            Text("Fetch Songs Where Rank =10")
        }
        Button(onClick = { scope.launch { songs = songRepository.getRankedSongs("%", "`rank`") } }) {
            Text("Fetch All Songs sorted by Rank")
        }
        Button(onClick = { scope.launch { songs = songRepository.getAllSongs("last_viewed desc") } }) {
            Text("Fetch All Songs sorted by Last view")
        }
        Button(onClick = { scope.launch { songs = songRepository.getAllSongs("last_viewed Desc limit 25") } }) {
            Text("Last 25 Viewed Songs")
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(songs) { song ->
                Text(
                    text = song.title,
                    fontSize = 21.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            scope.launch {
                                songRepository.updateLastViewed(song.title)
                                onSelectedSongChange(song)
                            }
                        }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                )
                HorizontalDivider()
            }
            if (songs.isEmpty()) {
                item { Text("----------------", fontSize = 21.sp) }
            }
        }
    }
}

private data class ChordWord(val chord: String, val text: String)

private fun normalizeWhitespace(line: String): String = line.replace(Regex("[ \t]+"), " ")

// Splits on single spaces (already collapsed by normalizeWhitespace), keeping each
// word's trailing space attached so words can be individually wrapped by FlowRow
// while still reading as continuous text.
private fun splitIntoWords(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val parts = text.split(" ")
    val words = mutableListOf<String>()
    parts.forEachIndexed { i, part ->
        val token = if (i == parts.size - 1) part else "$part "
        if (token.isNotEmpty()) words.add(token)
    }
    return words
}

private fun parseChordLine(line: String): List<ChordWord> {
    val words = mutableListOf<ChordWord>()
    val firstBracket = line.indexOf('[')
    val leading = if (firstBracket > 0) line.substring(0, firstBracket) else ""
    splitIntoWords(leading).forEach { words.add(ChordWord("", it)) }
    Regex("""\[([^\]]+)]([^\[]*)""").findAll(line).forEach { match ->
        val chord = match.groupValues[1]
        val tokens = splitIntoWords(match.groupValues[2])
        if (tokens.isEmpty()) {
            words.add(ChordWord(chord, ""))
        } else {
            tokens.forEachIndexed { i, token -> words.add(ChordWord(if (i == 0) chord else "", token)) }
        }
    }
    return words
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChordLine(line: String) {
    FlowRow {
        parseChordLine(normalizeWhitespace(line)).forEach { (chord, text) ->
            Column {
                Text(
                    text = chord.ifEmpty { " " },
                    color = if (chord.isNotEmpty()) Color(0xFF64B5F6) else Color.Transparent,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                if (text.isNotEmpty()) {
                    Text(text = text, fontSize = 18.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

private const val AUTO_SCROLL_DP_PER_SEC = 12f
private const val AUTO_SCROLL_TICK_MS = 50L
private const val AUTO_SCROLL_COUNTDOWN_SECONDS = 20

private enum class ScrollMode { IDLE, COUNTDOWN, SCROLLING }

@Composable
fun SongDetailScreen(
    song: Song,
    onBack: () -> Unit,
    onEdit: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var scrollMode by remember { mutableStateOf(ScrollMode.IDLE) }
    var countdownSeconds by remember { mutableStateOf(0) }
    // Plain mutable cell (not Compose state) shared by both effects below so a write from
    // one is immediately visible to the other, without triggering a recomposition itself.
    val isProgrammaticScroll = remember { booleanArrayOf(false) }
    val density = LocalDensity.current

    val audioFile = remember(song.id) { findAudioFile(context, song.title) }
    var mediaPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    var isPlayingAudio by remember(song.id) { mutableStateOf(false) }

    DisposableEffect(song.id) {
        onDispose {
            mediaPlayer?.release()
            mediaPlayer = null
        }
    }

    LaunchedEffect(scrollMode) {
        when (scrollMode) {
            ScrollMode.IDLE -> {}
            ScrollMode.COUNTDOWN -> {
                for (secondsLeft in AUTO_SCROLL_COUNTDOWN_SECONDS downTo 1) {
                    countdownSeconds = secondsLeft
                    delay(1000)
                }
                scrollMode = ScrollMode.SCROLLING
            }
            ScrollMode.SCROLLING -> {
                val pixelsPerTick = with(density) { AUTO_SCROLL_DP_PER_SEC.dp.toPx() } * (AUTO_SCROLL_TICK_MS / 1000f)
                while (scrollMode == ScrollMode.SCROLLING) {
                    delay(AUTO_SCROLL_TICK_MS)
                    if (scrollState.value >= scrollState.maxValue) {
                        scrollMode = ScrollMode.IDLE
                        break
                    }
                    isProgrammaticScroll[0] = true
                    scrollState.scrollBy(pixelsPerTick)
                    isProgrammaticScroll[0] = false
                }
            }
        }
    }

    LaunchedEffect(scrollState.isScrollInProgress) {
        if (scrollState.isScrollInProgress && !isProgrammaticScroll[0]) {
            scrollMode = ScrollMode.IDLE
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Row(modifier = Modifier.padding(bottom = 8.dp)) {
            Button(onClick = onBack) {
                Text("Back")
            }
            Button(onClick = { onEdit(song) }, modifier = Modifier.padding(start = 8.dp)) {
                Text("Edit")
            }
            if (audioFile != null) {
                Button(
                    onClick = {
                        val player = mediaPlayer
                        when {
                            player == null -> {
                                mediaPlayer = MediaPlayer().apply {
                                    setDataSource(audioFile.absolutePath)
                                    setOnCompletionListener { isPlayingAudio = false }
                                    prepare()
                                    start()
                                }
                                isPlayingAudio = true
                            }
                            isPlayingAudio -> {
                                player.pause()
                                isPlayingAudio = false
                            }
                            else -> {
                                player.start()
                                isPlayingAudio = true
                            }
                        }
                    },
                    modifier = Modifier.padding(start = 8.dp)
                ) {
                    Text(if (isPlayingAudio) "⏸ Pause" else "▶ Play")
                }
            }
        }
        Text(text = song.title, fontSize = 24.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp))
        Text(
            text = "${song.artist}  •  Key: ${song.songKey}  •  Capo: ${song.capo}",
            fontSize = 16.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        when (scrollMode) {
            ScrollMode.COUNTDOWN -> Text(
                text = "Auto-scroll starting in $countdownSeconds…",
                color = Color(0xFF64B5F6),
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            ScrollMode.SCROLLING -> Text(
                text = "▶ Auto-scrolling",
                color = Color(0xFF64B5F6),
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            ScrollMode.IDLE -> {}
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = {
                        scrollMode = if (scrollMode == ScrollMode.IDLE) ScrollMode.COUNTDOWN else ScrollMode.IDLE
                    })
                }
                .padding(top = 4.dp)
        ) {
            song.content.lines().forEach { rawLine ->
                if (rawLine.contains(Regex("""\[[^]]+]"""))) {
                    ChordLine(rawLine)
                } else {
                    val line = normalizeWhitespace(rawLine).trim()
                    Text(text = line.ifEmpty { " " }, fontSize = 18.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun GreetingPreview() {
    SongerizerTheme {
        Surface {
            Text("Songerizer Preview")
        }
    }
}
