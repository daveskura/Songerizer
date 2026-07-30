package com.songerizer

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.model.Song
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
                    SongListScreen(
                        songRepository = songRepository,
                        statsRepository = statsRepository,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}

@Composable
fun SongListScreen(
    songRepository: SongRepository,
    statsRepository: StatsRepository,
    modifier: Modifier = Modifier
) {
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var songCount by remember { mutableStateOf<Int?>(null) }
    var selectedSong by remember { mutableStateOf<Song?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        songCount = statsRepository.getSongCount()
    }

    if (selectedSong != null) {
        SongDetailScreen(
            song = selectedSong!!,
            onBack = { selectedSong = null },
            modifier = modifier
        )
        return
    }

    Column(modifier = modifier.fillMaxHeight()) {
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
                                selectedSong = song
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

@Composable
fun SongDetailScreen(
    song: Song,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    var isAutoScrolling by remember { mutableStateOf(false) }
    // Plain mutable cell (not Compose state) shared by both effects below so a write from
    // one is immediately visible to the other, without triggering a recomposition itself.
    val isProgrammaticScroll = remember { booleanArrayOf(false) }
    val density = LocalDensity.current

    LaunchedEffect(isAutoScrolling) {
        if (!isAutoScrolling) return@LaunchedEffect
        val pixelsPerTick = with(density) { AUTO_SCROLL_DP_PER_SEC.dp.toPx() } * (AUTO_SCROLL_TICK_MS / 1000f)
        while (isAutoScrolling) {
            delay(AUTO_SCROLL_TICK_MS)
            if (scrollState.value >= scrollState.maxValue) {
                isAutoScrolling = false
                break
            }
            isProgrammaticScroll[0] = true
            scrollState.scrollBy(pixelsPerTick)
            isProgrammaticScroll[0] = false
        }
    }

    LaunchedEffect(scrollState.isScrollInProgress) {
        if (scrollState.isScrollInProgress && !isProgrammaticScroll[0]) {
            isAutoScrolling = false
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Button(onClick = onBack, modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Back")
        }
        Text(text = song.title, fontSize = 24.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp))
        Text(
            text = "${song.artist}  •  Key: ${song.songKey}  •  Capo: ${song.capo}",
            fontSize = 16.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        if (isAutoScrolling) {
            Text(
                text = "▶ Auto-scrolling",
                color = Color(0xFF64B5F6),
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { isAutoScrolling = !isAutoScrolling })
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
