package com.songerizer

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.songerizer.admin.AdminServer
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.local.audioFileFor
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.local.findGuitarAudioFile
import com.songerizer.data.local.guitarAudioFileFor
import com.songerizer.data.local.recordingSlots
import com.songerizer.data.model.Playlist
import com.songerizer.data.model.Song
import com.songerizer.data.remote.GeminiClient
import com.songerizer.data.remote.YouTubeSearchResult
import com.songerizer.data.remote.downloadYouTubeAudio
import com.songerizer.data.remote.searchYouTube
import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.data.repository.PlaylistRepository
import com.songerizer.data.repository.SongMatch
import com.songerizer.data.repository.SongRepository
import com.songerizer.data.repository.StatsRepository
import com.songerizer.ml.MiniLmEmbedder
import com.songerizer.ui.theme.SongerizerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val localDatabase = LocalDatabase(this)
        val songRepository = SongRepository(localDatabase)
        val statsRepository = StatsRepository(localDatabase)
        val einsteinRepository = EinsteinRepository(localDatabase)
        val playlistRepository = PlaylistRepository(localDatabase)
        // Loads the ~23MB ONNX model + builds an inference session on first use, so this
        // stays lazy rather than adding startup cost to every app launch.
        val miniLmEmbedder by lazy { MiniLmEmbedder.load(applicationContext) }

        setContent {
            SongerizerTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    SongerizerApp(
                        songRepository = songRepository,
                        statsRepository = statsRepository,
                        einsteinRepository = einsteinRepository,
                        playlistRepository = playlistRepository,
                        localDatabase = localDatabase,
                        miniLmEmbedder = { miniLmEmbedder },
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Don't leave the Admin server thread running past the app; a config change
        // (isFinishing == false) keeps it so the connection survives rotation.
        if (isFinishing) AdminServerHolder.stop()
    }
}

/** Process-lifetime holder so the Admin HTTP server survives screen rotation. */
private object AdminServerHolder {
    var server: AdminServer? = null
        private set

    fun start(context: android.content.Context, localDatabase: LocalDatabase) {
        if (server != null) return
        server = AdminServer(context.applicationContext, localDatabase).also { it.start() }
    }

    fun stop() {
        server?.stop()
        server = null
    }

    val isRunning: Boolean get() = server?.isAlive == true
}

private enum class MenuOption(
    val label: String,
    @DrawableRes val iconRes: Int? = null,
    val visible: Boolean = true
) {
    SIMON("Simon", R.drawable.menu_simon),
    DYLAN("Dylan", R.drawable.menu_dylan),
    KASEM("Kasem", R.drawable.menu_kasem),
    ROCKYOKIE("Rockyokie", R.drawable.menu_rockyokie),
    RECORDING_STUDIO("Recording Studio", R.drawable.menu_recording_studio),
    EINSTEIN("Einstein", R.drawable.menu_einstein),
    ABOUT("About", R.drawable.menu_about),
    ADMIN("Admin")
}

@Composable
fun SongerizerApp(
    songRepository: SongRepository,
    statsRepository: StatsRepository,
    einsteinRepository: EinsteinRepository,
    playlistRepository: PlaylistRepository,
    localDatabase: LocalDatabase,
    miniLmEmbedder: () -> MiniLmEmbedder,
    modifier: Modifier = Modifier
) {
    var currentScreen by remember { mutableStateOf<MenuOption?>(null) }
    var songToEdit by remember { mutableStateOf<Song?>(null) }
    var simonSelectedSong by remember { mutableStateOf<Song?>(null) }

    when (currentScreen) {
        null -> MainMenuScreen(onSelect = { currentScreen = it }, modifier = modifier)
        MenuOption.SIMON -> SongListScreen(
            songRepository = songRepository,
            statsRepository = statsRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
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
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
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
        MenuOption.ADMIN -> AdminScreen(
            localDatabase = localDatabase,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.KASEM -> KasemScreen(
            playlistRepository = playlistRepository,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.ROCKYOKIE -> RockyokieScreen(
            songRepository = songRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.RECORDING_STUDIO -> RecordingStudioScreen(
            songRepository = songRepository,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.EINSTEIN -> PlaylistManagerScreen(
            songRepository = songRepository,
            playlistRepository = playlistRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        else -> PlaceholderScreen(
            title = currentScreen!!.label,
            onBack = { currentScreen = null },
            modifier = modifier
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainMenuScreen(onSelect: (MenuOption) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxHeight().padding(16.dp)) {
        Text(
            text = "Songerizer",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp)
        )
        FlowRow(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MenuOption.entries.filter { it.visible }.forEach { option ->
                MenuTile(
                    option = option,
                    onClick = { onSelect(option) },
                    modifier = Modifier.fillMaxWidth(0.47f)
                )
            }
        }
    }
}

@Composable
private fun MenuTile(option: MenuOption, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.aspectRatio(1f),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (option.iconRes != null) {
                Image(
                    painter = painterResource(option.iconRes),
                    contentDescription = option.label,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))
                            )
                        )
                        .padding(top = 24.dp, bottom = 8.dp, start = 8.dp, end = 8.dp)
                ) {
                    Text(
                        text = option.label,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = option.label,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(8.dp)
                    )
                }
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
        Text(
            text = "About",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(
            text = "Version ${BuildConfig.VERSION_NAME} (built ${BuildConfig.BUILD_DATE})",
            fontSize = 14.sp,
            color = Color.Gray,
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
        Button(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) {
            Text("Back")
        }
    }
}

@Composable
private fun AdminScreen(
    localDatabase: LocalDatabase,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var running by remember { mutableStateOf(AdminServerHolder.isRunning) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Admin",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text(
            text = "Back up / restore songs.db and the MP3s, and run SQL, from a browser on a " +
                "USB-connected computer.",
            fontSize = 15.sp,
            modifier = Modifier.padding(bottom = 16.dp)
        )

        Surface(
            shape = RoundedCornerShape(8.dp),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = if (running) "● Server running" else "○ Server stopped",
                    color = if (running) Color(0xFF43A047) else Color.Gray,
                    fontWeight = FontWeight.Bold
                )
                if (running) {
                    Text(
                        text = "http://localhost:8080",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 16.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        Text("On the computer, once per session:", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        SelectionContainer {
            Text(
                text = "adb forward tcp:8080 tcp:8080",
                fontFamily = FontFamily.Monospace,
                fontSize = 14.sp,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        Text(
            text = "then open http://localhost:8080 in a browser.",
            fontSize = 13.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        error?.let {
            Text(text = "Error: $it", color = Color(0xFFE53935), modifier = Modifier.padding(bottom = 8.dp))
        }

        Spacer(modifier = Modifier.weight(1f))

        BottomActionBar(
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
            actions = listOf(
                if (running) {
                    IconAction(glyph = "■", description = "Stop server", containerColor = Color(0xFFE53935)) {
                        AdminServerHolder.stop()
                        running = false
                        error = null
                    }
                } else {
                    IconAction(glyph = "▶", description = "Start server") {
                        try {
                            AdminServerHolder.start(context, localDatabase)
                            running = true
                            error = null
                        } catch (e: Exception) {
                            error = e.message ?: "couldn't start server"
                        }
                    }
                }
            )
        )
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

/**
 * Kasem used to be YouTube search (that job now lives in Rockyokie, which needs a found
 * video to seed its save form anyway). Kasem is now a DJ: pick playlists, and it builds a
 * queue from their combined songs and plays it straight through, downloading audio on the
 * fly (same YouTube-search-and-download path Rockyokie/SongDetailScreen use) for any song
 * that doesn't already have a local MP3.
 */
@Composable
private fun KasemScreen(
    playlistRepository: PlaylistRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var selectedPlaylistIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var shuffle by remember { mutableStateOf(true) }

    var queue by remember { mutableStateOf<List<Song>>(emptyList()) }
    var queueIndex by remember { mutableStateOf(0) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var isLoadingTrack by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    // Gates whether the effect below is allowed to actually load/play queue[queueIndex].
    // Building the queue (startDj) leaves this false so landing on the DJ screen doesn't
    // start audio on its own -- only Play, or a track finishing/failing on its own, does.
    var armed by remember { mutableStateOf(false) }
    // Bumped on every explicit Play press so pressing Play again while already armed (e.g. to
    // restart the current track from the beginning) still retriggers the effect below --
    // otherwise an unchanged `armed` value wouldn't count as a key change.
    var playToken by remember { mutableStateOf(0) }
    var consecutiveFailures by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { playlists = playlistRepository.getAllPlaylists() }

    DisposableEffect(Unit) {
        onDispose { mediaPlayer?.release() }
    }

    fun releasePlayer() {
        mediaPlayer?.release()
        mediaPlayer = null
        isPlaying = false
    }

    // Prev/Next: change which song is selected and stop whatever's currently playing, but
    // don't start the newly-selected one -- browsing the queue shouldn't play every song you
    // pass over. Only Play (or a track finishing on its own) arms playback.
    fun selectTrack(step: Int) {
        if (queue.isEmpty()) return
        releasePlayer()
        queueIndex = ((queueIndex + step) % queue.size + queue.size) % queue.size
        armed = false
        isLoadingTrack = false
        statusMessage = null
    }

    // Used when playback should continue on its own: a track finishing, or skipping past one
    // with no resolvable audio. Unlike selectTrack, this keeps the DJ armed for the new index.
    fun continuePlayback(step: Int) {
        if (queue.isEmpty()) return
        releasePlayer()
        queueIndex = ((queueIndex + step) % queue.size + queue.size) % queue.size
        armed = true
    }

    // Single-step per run: resolves/plays exactly queue[queueIndex], never mutates queueIndex
    // itself (that would retroactively change one of this effect's own keys and cause Compose
    // to relaunch it mid-flight, leaking a second, un-released MediaPlayer -- the cause of an
    // earlier "next track overlaps the current one" bug). On failure it hands off to
    // continuePlayback(1), which starts a fresh, independent run for the next index instead.
    LaunchedEffect(queue, queueIndex, armed, playToken) {
        if (queue.isEmpty() || !armed) return@LaunchedEffect
        isLoadingTrack = true
        statusMessage = null
        val song = queue[queueIndex]
        var audioFile = findAudioFile(context, song.title)
        if (audioFile == null) {
            val destination = audioFileFor(context, song.title)
            if (destination != null) {
                val query = listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(" ")
                val topResult = searchYouTube(query).getOrNull()?.firstOrNull()
                if (topResult != null) {
                    downloadYouTubeAudio(topResult.url, destination).onSuccess { audioFile = destination }
                }
            }
        }
        val resolved = audioFile
        isLoadingTrack = false
        if (resolved == null) {
            consecutiveFailures++
            if (consecutiveFailures >= queue.size) {
                statusMessage = "Couldn't find playable audio for any song in this queue."
                armed = false
            } else {
                statusMessage = "Couldn't find audio for \"${song.title}\" — skipping."
                continuePlayback(1)
            }
            return@LaunchedEffect
        }
        consecutiveFailures = 0
        val player = MediaPlayer()
        mediaPlayer = player
        player.setDataSource(resolved.absolutePath)
        player.setOnPreparedListener {
            // Guards against a stale callback from a player that's since been superseded.
            if (mediaPlayer === player) {
                player.start()
                isPlaying = true
            }
        }
        player.setOnCompletionListener {
            if (mediaPlayer === player) continuePlayback(1)
        }
        player.prepareAsync()
    }

    fun playCurrent() {
        if (queue.isEmpty()) return
        releasePlayer()
        armed = true
        consecutiveFailures = 0
        playToken++
    }

    fun stopPlayback() {
        releasePlayer()
        armed = false
    }

    fun startDj() {
        scope.launch {
            val songs = selectedPlaylistIds.flatMap { playlistRepository.getSongsForPlaylist(it) }
                .distinctBy { it.id }
            if (songs.isEmpty()) {
                statusMessage = "Selected playlists have no songs."
                return@launch
            }
            releasePlayer()
            armed = false
            consecutiveFailures = 0
            queueIndex = 0
            queue = if (shuffle) songs.shuffled() else songs
        }
    }

    fun backToPlaylists() {
        releasePlayer()
        armed = false
        queue = emptyList()
        queueIndex = 0
        statusMessage = null
    }

    if (queue.isEmpty()) {
        Column(modifier = modifier.fillMaxHeight()) {
            Text(
                text = "Kasem — DJ",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text("Pick one or more playlists to play.", fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(playlists, key = { it.id }) { playlist ->
                    val checked = selectedPlaylistIds.contains(playlist.id)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedPlaylistIds = if (checked) {
                                    selectedPlaylistIds - playlist.id
                                } else {
                                    selectedPlaylistIds + playlist.id
                                }
                            }
                            .padding(vertical = 4.dp, horizontal = 4.dp)
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Column(modifier = Modifier.padding(start = 4.dp)) {
                            Text(text = playlist.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = if (playlist.songCount == 1) "1 song" else "${playlist.songCount} songs",
                                fontSize = 14.sp
                            )
                        }
                    }
                }
                if (playlists.isEmpty()) {
                    item {
                        Text(
                            "No playlists yet — build one in Einstein first.",
                            fontSize = 16.sp,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable { shuffle = !shuffle }
                    .padding(bottom = 8.dp)
            ) {
                Checkbox(checked = shuffle, onCheckedChange = null)
                Text("Shuffle", fontSize = 16.sp)
            }

            statusMessage?.let {
                Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
            }

            BottomActionBar(
                onBack = onBack,
                actions = listOf(
                    IconAction(
                        glyph = "▶",
                        description = "Start DJ",
                        enabled = selectedPlaylistIds.isNotEmpty()
                    ) { startDj() }
                )
            )
        }
        return
    }

    val currentSong = queue.getOrNull(queueIndex)
    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Kasem — DJ",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text("Now Playing", fontSize = 14.sp, color = Color.Gray)
        Text(
            text = when {
                isLoadingTrack -> "Loading…"
                currentSong != null -> currentSong.title
                else -> "—"
            },
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = currentSong?.artist.orEmpty(),
            fontSize = 16.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconActionButton(IconAction("⏮", "Previous track") { selectTrack(-1) })
            IconActionButton(IconAction("▶", "Play") { playCurrent() })
            IconActionButton(IconAction("■", "Stop") { stopPlayback() })
            IconActionButton(IconAction("⏭", "Next track") { selectTrack(1) })
        }

        Text(
            text = "Queue (${queueIndex + 1}/${queue.size})",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            itemsIndexed(queue) { index, song ->
                Text(
                    text = song.title,
                    fontSize = 16.sp,
                    fontWeight = if (index == queueIndex) FontWeight.Bold else FontWeight.Normal,
                    color = if (index == queueIndex) Color(0xFF64B5F6) else Color.Unspecified,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )
            }
        }

        BottomActionBar(onBack = { backToPlaylists() }, modifier = Modifier.padding(top = 8.dp))
    }
}

/**
 * Einstein used to be a one-shot semantic search that opened a song's detail view. It's now
 * the playlist manager: this top level lists existing playlists (name + song count, tap to
 * edit, ✕ to delete) and hands off to [PlaylistBuilderScreen] -- the same screen, whether
 * creating a playlist from scratch or editing an existing one's name/membership -- for
 * anything that changes membership.
 */
@Composable
private fun PlaylistManagerScreen(
    songRepository: SongRepository,
    playlistRepository: PlaylistRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var hasLoaded by remember { mutableStateOf(false) }
    var isCreatingNew by remember { mutableStateOf(false) }
    var editingPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var isRebuildingIndex by remember { mutableStateOf(false) }
    var rebuildProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var rebuildStatusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        playlists = playlistRepository.getAllPlaylists()
        hasLoaded = true
    }

    LaunchedEffect(Unit) { refresh() }

    // Re-embeds every song into song_vectors, one at a time -- mainly for songs saved before
    // Dylan/Rockyokie started writing embeddings on save (see SongRepository.upsertSong callers),
    // but also doubles as a way to pick up embedding-logic changes without the offline Python script.
    fun rebuildSearchIndex() {
        isRebuildingIndex = true
        rebuildStatusMessage = null
        scope.launch {
            try {
                val songs = songRepository.getAllSongs("title COLLATE NOCASE")
                songs.forEachIndexed { index, song ->
                    rebuildProgress = (index + 1) to songs.size
                    val embedding = withContext(Dispatchers.Default) {
                        miniLmEmbedder().embedSong(song.title, song.artist, song.songKey, song.capo, song.content)
                    }
                    einsteinRepository.upsertEmbedding(song.id, embedding)
                }
                rebuildStatusMessage = "Rebuilt search index for ${songs.size} song(s)."
            } catch (e: Exception) {
                rebuildStatusMessage = "Rebuild failed: ${e.message}"
            } finally {
                isRebuildingIndex = false
                rebuildProgress = null
            }
        }
    }

    if (isCreatingNew || editingPlaylist != null) {
        PlaylistBuilderScreen(
            songRepository = songRepository,
            playlistRepository = playlistRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
            existingPlaylist = editingPlaylist,
            onDone = {
                isCreatingNew = false
                editingPlaylist = null
                scope.launch { refresh() }
            },
            modifier = modifier
        )
        return
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Einstein — Playlists",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(playlists, key = { it.id }) { playlist ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { editingPlaylist = playlist }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = playlist.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (playlist.songCount == 1) "1 song" else "${playlist.songCount} songs",
                            fontSize = 14.sp
                        )
                    }
                    Surface(
                        onClick = { deleteTarget = playlist },
                        shape = RoundedCornerShape(8.dp),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .size(width = 52.dp, height = 44.dp)
                            .semantics { contentDescription = "Delete ${playlist.name}" }
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(text = "✕", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                HorizontalDivider()
            }
            if (hasLoaded && playlists.isEmpty()) {
                item {
                    Text(
                        text = "No playlists yet — create one below.",
                        fontSize = 16.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }

        (rebuildStatusMessage ?: rebuildProgress?.let { (done, total) -> "Rebuilding… $done/$total" })?.let {
            Text(text = it, fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp))
        }

        BottomActionBar(
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
            actions = listOf(
                IconAction(glyph = "＋", description = "New playlist") { isCreatingNew = true },
                IconAction(
                    glyph = "⟳",
                    description = "Rebuild search index",
                    enabled = !isRebuildingIndex,
                    isLoading = isRebuildingIndex
                ) { rebuildSearchIndex() }
            )
        )
    }

    deleteTarget?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete playlist?") },
            text = { Text("This deletes \"${playlist.name}\". The songs in it aren't affected.") },
            confirmButton = {
                Button(onClick = {
                    deleteTarget = null
                    scope.launch {
                        playlistRepository.deletePlaylist(playlist.id)
                        refresh()
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                Button(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Search-and-select playlist editor, shared by "new playlist" (existingPlaylist == null) and
 * "edit playlist" flows. [selected] accumulates across searches -- e.g. search "vacation", pick
 * two, then search "beach" and pick one more -- so Save always writes the full accumulated set,
 * not just whatever the last search returned.
 */
@Composable
private fun PlaylistBuilderScreen(
    songRepository: SongRepository,
    playlistRepository: PlaylistRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    existingPlaylist: Playlist?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    var name by remember(existingPlaylist) { mutableStateOf(existingPlaylist?.name ?: "") }
    var selected by remember(existingPlaylist) { mutableStateOf<Map<Int, Song>>(emptyMap()) }
    var isLoadingExisting by remember(existingPlaylist) { mutableStateOf(existingPlaylist != null) }

    var prompt by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SongMatch>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(existingPlaylist) {
        if (existingPlaylist != null) {
            selected = playlistRepository.getSongsForPlaylist(existingPlaylist.id).associateBy { it.id }
            isLoadingExisting = false
        }
    }

    fun toggle(song: Song) {
        selected = if (selected.containsKey(song.id)) selected - song.id else selected + (song.id to song)
    }

    fun selectAllResults() {
        selected = selected + results.associate { it.song.id to it.song }
    }

    fun runSearch() {
        isSearching = true
        statusMessage = null
        scope.launch {
            try {
                val embedding = withContext(Dispatchers.Default) { miniLmEmbedder().embed(prompt) }
                // Einstein's search is a semantic nearest-neighbor match (see EinsteinRepository) --
                // that ranking picks *which* 20 songs come back, but once picked, sort them by
                // title so they're easy to scan/pick from rather than ordered by relevance.
                results = einsteinRepository.search(embedding).sortedBy { it.song.title.lowercase() }
                if (results.isEmpty()) statusMessage = "No matches found."
            } catch (e: Exception) {
                statusMessage = "Search failed: ${e.message}"
            } finally {
                isSearching = false
            }
        }
    }

    fun browseAll() {
        isSearching = true
        statusMessage = null
        scope.launch {
            try {
                prompt = ""
                results = songRepository.getAllSongs("title COLLATE NOCASE").map { SongMatch(it, 0f) }
                if (results.isEmpty()) statusMessage = "No songs found."
            } catch (e: Exception) {
                statusMessage = "Couldn't load songs: ${e.message}"
            } finally {
                isSearching = false
            }
        }
    }

    fun save() {
        if (name.isBlank() || selected.isEmpty() || isSaving) return
        isSaving = true
        scope.launch {
            try {
                if (existingPlaylist != null) {
                    playlistRepository.renamePlaylist(existingPlaylist.id, name.trim())
                    playlistRepository.setPlaylistSongs(existingPlaylist.id, selected.keys.toList())
                } else {
                    playlistRepository.createPlaylist(name.trim(), selected.keys.toList())
                }
                onDone()
            } catch (e: Exception) {
                statusMessage = "Save failed: ${e.message}"
                isSaving = false
            }
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = if (existingPlaylist != null) "Edit Playlist" else "New Playlist",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Playlist name") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text("Search songs to add (theme, mood, lyric fragment, anything)") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { if (!isSearching && prompt.isNotBlank()) runSearch() }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        Text(
            text = "Browse all songs (A-Z)",
            fontSize = 14.sp,
            color = Color(0xFF64B5F6),
            modifier = Modifier
                .clickable(enabled = !isSearching) { browseAll() }
                .padding(bottom = 8.dp)
        )

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
        ) {
            Text(
                text = "Selected (${selected.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (results.any { !selected.containsKey(it.song.id) }) {
                Text(
                    text = "Select all",
                    fontSize = 14.sp,
                    color = Color(0xFF64B5F6),
                    modifier = Modifier.clickable { selectAllResults() }
                )
            }
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            if (selected.isNotEmpty()) {
                val sortedSelected = selected.values.sortedBy { it.title.lowercase() }
                items(sortedSelected, key = { "selected-${it.id}" }) { song ->
                    PlaylistPickRow(song = song, checked = true, onToggle = { toggle(song) })
                }
                item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
            }
            items(results.filter { !selected.containsKey(it.song.id) }, key = { "result-${it.song.id}" }) { match ->
                PlaylistPickRow(song = match.song, checked = false, onToggle = { toggle(match.song) })
            }
            if (results.isEmpty() && selected.isEmpty() && !isSearching && !isLoadingExisting) {
                item { Text("----------------", fontSize = 21.sp) }
            }
        }

        BottomActionBar(
            onBack = onDone,
            backLabel = "Cancel",
            modifier = Modifier.padding(top = 8.dp),
            actions = listOf(
                IconAction(
                    glyph = "🔍",
                    description = "Search",
                    enabled = !isSearching && prompt.isNotBlank(),
                    isLoading = isSearching
                ) { runSearch() },
                IconAction(
                    glyph = "💾",
                    description = "Save",
                    enabled = !isSaving && name.isNotBlank() && selected.isNotEmpty(),
                    isLoading = isSaving
                ) { save() }
            )
        )
    }
}

@Composable
private fun PlaylistPickRow(song: Song, checked: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 4.dp, horizontal = 4.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(text = song.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(text = song.artist, fontSize = 14.sp)
        }
    }
}

/**
 * YouTube search now lives here rather than in Kasem (which became the DJ) -- this screen
 * is the only place that needs a found video: it searches, then lets you fill in/edit the
 * title, artist, capo and lyrics before saving the video's audio + those details as a song.
 */
@Composable
private fun RockyokieScreen(
    songRepository: SongRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<YouTubeSearchResult>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var searchStatusMessage by remember { mutableStateOf<String?>(null) }
    var selectedResult by remember { mutableStateOf<YouTubeSearchResult?>(null) }
    val scope = rememberCoroutineScope()

    fun runSearch() {
        isSearching = true
        searchStatusMessage = null
        scope.launch {
            searchYouTube(query)
                .onSuccess { results = it }
                .onFailure { searchStatusMessage = "Search failed: ${it.message}" }
            isSearching = false
        }
    }

    val youTubeResult = selectedResult
    if (youTubeResult == null) {
        Column(modifier = modifier.fillMaxHeight()) {
            Text(
                text = "Rockyokie — Save from YouTube",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Artist, title, lyric snippet, or a YouTube link") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = { if (!isSearching && query.isNotBlank()) runSearch() }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )

            searchStatusMessage?.let {
                Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
            }

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(results) { result ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedResult = result }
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

            BottomActionBar(
                onBack = onBack,
                modifier = Modifier.padding(top = 8.dp),
                actions = buildList {
                    add(
                        IconAction(
                            glyph = "🔍",
                            description = "Search",
                            enabled = !isSearching && query.isNotBlank(),
                            isLoading = isSearching
                        ) { runSearch() }
                    )
                    if (query.startsWith("http://") || query.startsWith("https://")) {
                        add(
                            IconAction(glyph = "🔗", description = "Open link") {
                                selectedResult = YouTubeSearchResult(
                                    title = "",
                                    uploaderName = "",
                                    url = query,
                                    durationSeconds = 0,
                                    viewCount = -1
                                )
                            }
                        )
                    }
                }
            )
        }
        return
    }

    val context = LocalContext.current
    var title by remember(youTubeResult) { mutableStateOf(youTubeResult.title) }
    var artist by remember(youTubeResult) { mutableStateOf(youTubeResult.uploaderName) }
    var capo by remember(youTubeResult) { mutableStateOf("") }
    var content by remember(youTubeResult) { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }
    var isAskingGemini by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun fetchLyricsFromGemini() {
        if (title.isBlank()) {
            statusMessage = "Enter a title first."
            return
        }
        isAskingGemini = true
        statusMessage = null
        scope.launch {
            fetchLyricsAndChordsFromGemini(title, artist)
                .onSuccess { content = it }
                .onFailure { statusMessage = "Gemini request failed: ${it.message}" }
            isAskingGemini = false
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Rockyokie — Save from YouTube",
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

        val actions = buildList {
            add(
                IconAction(
                    glyph = "✨",
                    description = "Ask Gemini for lyrics & chords",
                    enabled = !isAskingGemini,
                    isLoading = isAskingGemini
                ) { fetchLyricsFromGemini() }
            )
            add(
                IconAction(
                    glyph = "💾",
                    description = "Save",
                    enabled = !isSaving && title.isNotBlank(),
                    isLoading = isSaving
                ) {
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
                                    val songId = songRepository.upsertSong(
                                        originalTitle = null,
                                        title = title,
                                        artist = artist,
                                        capo = capo,
                                        content = content
                                    )
                                    val embedding = withContext(Dispatchers.Default) {
                                        miniLmEmbedder().embedSong(title, artist, songKey = null, capo = capo, content = content)
                                    }
                                    einsteinRepository.upsertEmbedding(songId, embedding)
                                    statusMessage = "Saved."
                                } catch (e: Exception) {
                                    statusMessage = "Saved audio, but DB save failed: ${e.message}"
                                }
                            }
                            .onFailure { statusMessage = "Download failed: ${it.message}" }
                        isSaving = false
                    }
                }
            )
            add(
                IconAction(glyph = "▶", description = "Watch on YouTube", containerColor = Color(0xFFFF0000)) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, youTubeResult.url.toUri()))
                    } catch (e: ActivityNotFoundException) {
                        statusMessage = "No browser or YouTube app installed to open this link"
                    }
                }
            )
        }

        BottomActionBar(
            onBack = { selectedResult = null },
            modifier = Modifier.padding(top = 8.dp),
            actions = actions
        )
    }
}

@Composable
private fun PlaceholderScreen(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = title,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text("Coming soon", fontSize = 18.sp, modifier = Modifier.weight(1f))
        Button(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) {
            Text("Back")
        }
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
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    songToEdit: Song?,
    onBack: (Song?) -> Unit,
    modifier: Modifier = Modifier
) {
    val originalTitle = remember(songToEdit) { songToEdit?.title }
    var title by remember(songToEdit) { mutableStateOf(songToEdit?.title ?: "") }
    var capo by remember(songToEdit) { mutableStateOf(songToEdit?.capo ?: "") }
    var artist by remember(songToEdit) { mutableStateOf(songToEdit?.artist ?: "") }
    var rank by remember(songToEdit) { mutableStateOf(songToEdit?.rank ?: "") }
    var content by remember(songToEdit) { mutableStateOf(songToEdit?.content ?: "") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showChordProgressions by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var isAskingGemini by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun fetchLyricsFromGemini() {
        if (title.isBlank()) {
            statusMessage = "Enter a title first."
            return
        }
        isAskingGemini = true
        statusMessage = null
        scope.launch {
            fetchLyricsAndChordsFromGemini(title, artist)
                .onSuccess { content = it }
                .onFailure { statusMessage = "Gemini request failed: ${it.message}" }
            isAskingGemini = false
        }
    }

    if (showDeleteDialog && originalTitle != null && songToEdit != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete song?") },
            text = { Text("This permanently deletes \"$originalTitle\". This can't be undone.") },
            confirmButton = {
                Button(
                    enabled = !isDeleting,
                    onClick = {
                        isDeleting = true
                        scope.launch {
                            songRepository.deleteSong(originalTitle)
                            einsteinRepository.deleteEmbedding(songToEdit.id)
                            isDeleting = false
                            showDeleteDialog = false
                            onBack(null)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935))
                ) {
                    if (isDeleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                    } else {
                        Text("Delete")
                    }
                }
            },
            dismissButton = {
                Button(enabled = !isDeleting, onClick = { showDeleteDialog = false }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = modifier.fillMaxHeight()) {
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
                value = artist,
                onValueChange = { artist = it },
                label = { Text("Artist") },
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            OutlinedTextField(
                value = capo,
                onValueChange = { capo = it },
                label = { Text("Capo") },
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            OutlinedTextField(
                value = rank,
                onValueChange = { rank = it },
                label = { Text("Rank") },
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

        val actions = buildList {
            if (originalTitle != null) {
                add(
                    IconAction(glyph = "🗑", description = "Delete", containerColor = Color(0xFFE53935)) {
                        showDeleteDialog = true
                    }
                )
            }
            add(
                IconAction(
                    glyph = "✨",
                    description = "Ask Gemini for lyrics & chords",
                    enabled = !isAskingGemini,
                    isLoading = isAskingGemini
                ) { fetchLyricsFromGemini() }
            )
            add(
                IconAction(
                    glyph = "🎼",
                    description = if (showChordProgressions) "Hide chord progressions" else "Suggest chord progressions",
                    containerColor = if (showChordProgressions) Color(0xFF1E88E5) else null
                ) { showChordProgressions = !showChordProgressions }
            )
            add(
                IconAction(
                    glyph = "💾",
                    description = if (originalTitle != null) "Update" else "Save",
                    enabled = title.isNotBlank() && !isSaving,
                    isLoading = isSaving
                ) {
                    isSaving = true
                    scope.launch {
                        try {
                            val songId = songRepository.upsertSong(
                                originalTitle = originalTitle,
                                title = title,
                                artist = artist,
                                capo = capo,
                                content = content,
                                rank = rank
                            )
                            val embedding = withContext(Dispatchers.Default) {
                                miniLmEmbedder().embedSong(
                                    title = title,
                                    artist = artist,
                                    songKey = songToEdit?.songKey,
                                    capo = capo,
                                    content = content
                                )
                            }
                            einsteinRepository.upsertEmbedding(songId, embedding)
                            if (originalTitle == null) {
                                title = ""
                                capo = ""
                                artist = ""
                                rank = ""
                                content = ""
                            }
                            statusMessage = "Saved."
                        } catch (e: Exception) {
                            statusMessage = "Save failed: ${e.message}"
                        } finally {
                            isSaving = false
                        }
                    }
                }
            )
        }

        BottomActionBar(
            onBack = {
                onBack(songToEdit?.copy(title = title, artist = artist, capo = capo, content = content, rank = rank))
            },
            modifier = Modifier.padding(bottom = 8.dp),
            actions = actions
        )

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
    }
}

private suspend fun fetchLyricsAndChordsFromGemini(title: String, artist: String): Result<String> {
    val prompt = buildString {
        append("Give me the full lyrics and guitar chords for the song \"")
        append(title)
        append("\"")
        if (artist.isNotBlank()) append(" by $artist")
        append(". Put each chord in square brackets immediately before the lyric syllable it's ")
        append("played on, e.g. \"[G]Well it's a [D]long way from...\". Reply with only the ")
        append("lyrics and chords -- no commentary, headers, or explanation.")
    }
    return GeminiClient.generateContent(prompt).map { it.trim() }
}

private data class IconAction(
    val glyph: String,
    val description: String,
    val enabled: Boolean = true,
    val isLoading: Boolean = false,
    val containerColor: Color? = null,
    val onClick: () -> Unit
)

@Composable
private fun IconActionButton(action: IconAction) {
    val contentColor = if (action.containerColor != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        onClick = action.onClick,
        enabled = action.enabled && !action.isLoading,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 2.dp,
        color = action.containerColor ?: MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .size(width = 52.dp, height = 44.dp)
            .alpha(if (action.enabled) 1f else 0.4f)
            .semantics { contentDescription = if (action.isLoading) "${action.description} (working)" else action.description }
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (action.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = contentColor
                )
            } else {
                Text(
                    text = action.glyph,
                    fontSize = 18.sp,
                    color = contentColor,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/**
 * The standard bottom action row, shared by every screen: a single real "Back" button on the
 * bottom-left, followed by any screen-specific actions as compact icon buttons. Routing every
 * screen through this is what keeps those rows looking and behaving the same everywhere -- the
 * only text button is Back; everything else is an icon.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BottomActionBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backLabel: String = "Back",
    actions: List<IconAction> = emptyList()
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(onClick = onBack) { Text(backLabel) }
        actions.forEach { action -> IconActionButton(action) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SongListScreen(
    songRepository: SongRepository,
    statsRepository: StatsRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    selectedSong: Song?,
    onSelectedSongChange: (Song?) -> Unit,
    onBack: () -> Unit,
    onEditSong: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var songCount by remember { mutableStateOf<Int?>(null) }
    var searchPrompt by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchStatusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        songCount = statsRepository.getSongCount()
    }

    fun runSemanticSearch() {
        isSearching = true
        searchStatusMessage = null
        scope.launch {
            try {
                val embedding = withContext(Dispatchers.Default) { miniLmEmbedder().embed(searchPrompt) }
                songs = einsteinRepository.search(embedding).map { it.song }
                if (songs.isEmpty()) searchStatusMessage = "No matches found."
            } catch (e: Exception) {
                searchStatusMessage = "Search failed: ${e.message}"
            } finally {
                isSearching = false
            }
        }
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
        Text(
            text = if (songCount != null) "Total Songs: $songCount" else "Loading stats...",
            modifier = Modifier.padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = searchPrompt,
            onValueChange = { searchPrompt = it },
            label = { Text("Search songs (theme, mood, lyric fragment, anything)") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { if (!isSearching && searchPrompt.isNotBlank()) runSemanticSearch() }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        )
        searchStatusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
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

        val actions = listOf(
            SongListAction(if (isSearching) "…" else "🔍", "Search") {
                if (!isSearching && searchPrompt.isNotBlank()) runSemanticSearch()
            },
            SongListAction("NEW", "Sort by never viewed") {
                scope.launch { songs = songRepository.getAllSongs("last_viewed") }
            },
            SongListAction("★ 1", "Rank 1 songs") {
                scope.launch { songs = songRepository.getRankedSongs("1", "title") }
            },
            SongListAction("★ ?", "Unranked songs") {
                scope.launch { songs = songRepository.getRankedSongs("", "`rank`") }
            },
            SongListAction("★ 10", "Rank 10 songs") {
                scope.launch { songs = songRepository.getRankedSongs("10", "title") }
            },
            SongListAction("A→Z", "Sort by title") {
                scope.launch { songs = songRepository.getRankedSongs("%", "title") }
            },
            SongListAction("RCT", "Sort by most recently viewed") {
                scope.launch { songs = songRepository.getAllSongs("last_viewed desc") }
            },
            SongListAction("25", "Last 25 viewed songs") {
                scope.launch { songs = songRepository.getAllSongs("last_viewed Desc limit 25") }
            }
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Back comes first (bottom-left), same as every other screen, sharing this row
            // with the sort icons instead of a dedicated line below to save vertical space.
            Button(onClick = onBack) {
                Text("Back")
            }
            actions.forEach { action -> SongListIconButton(action) }
        }
    }
}

private data class SongListAction(val glyph: String, val description: String, val onClick: () -> Unit)

@Composable
private fun SongListIconButton(action: SongListAction) {
    Surface(
        onClick = action.onClick,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 2.dp,
        modifier = Modifier
            .size(width = 52.dp, height = 44.dp)
            .semantics { contentDescription = action.description }
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = action.glyph,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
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
private const val AUTO_SCROLL_COUNTDOWN_SECONDS = 10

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
    // Incremented on every touch of the lyrics area; restarting the LaunchedEffect below
    // so any touch (tap or drag-to-reposition) restarts the countdown from scratch.
    var touchCount by remember { mutableStateOf(0) }
    val density = LocalDensity.current

    var audioFile by remember(song.id) { mutableStateOf(findAudioFile(context, song.title)) }
    val guitarAudioFile = remember(song.id) { findGuitarAudioFile(context, song.title) }
    var useGuitarVersion by remember(song.id) { mutableStateOf(audioFile == null && guitarAudioFile != null) }
    var mediaPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    var isPlayingAudio by remember(song.id) { mutableStateOf(false) }
    var isDownloading by remember(song.id) { mutableStateOf(false) }
    var downloadStatusMessage by remember(song.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun downloadFromInternet() {
        isDownloading = true
        downloadStatusMessage = null
        scope.launch {
            val query = listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(" ")
            val searchResult = searchYouTube(query)
            val topResult = searchResult.getOrNull()?.firstOrNull()
            when {
                searchResult.isFailure ->
                    downloadStatusMessage = "Search failed: ${searchResult.exceptionOrNull()?.message}"
                topResult == null -> downloadStatusMessage = "No results found on YouTube."
                else -> {
                    val destination = audioFileFor(context, song.title)
                    if (destination == null) {
                        downloadStatusMessage = "Couldn't resolve a file name for this title"
                    } else {
                        downloadYouTubeAudio(topResult.url, destination)
                            .onSuccess {
                                audioFile = destination
                                downloadStatusMessage = "Downloaded."
                            }
                            .onFailure { downloadStatusMessage = "Download failed: ${it.message}" }
                    }
                }
            }
            isDownloading = false
        }
    }

    DisposableEffect(song.id) {
        onDispose {
            mediaPlayer?.release()
            mediaPlayer = null
        }
    }

    LaunchedEffect(touchCount) {
        if (touchCount == 0) return@LaunchedEffect

        scrollMode = ScrollMode.COUNTDOWN
        for (secondsLeft in AUTO_SCROLL_COUNTDOWN_SECONDS downTo 1) {
            countdownSeconds = secondsLeft
            delay(1000)
        }

        scrollMode = ScrollMode.SCROLLING
        val pixelsPerTick = with(density) { AUTO_SCROLL_DP_PER_SEC.dp.toPx() } * (AUTO_SCROLL_TICK_MS / 1000f)
        while (true) {
            delay(AUTO_SCROLL_TICK_MS)
            if (scrollState.value >= scrollState.maxValue) break
            scrollState.scrollBy(pixelsPerTick)
        }
        scrollMode = ScrollMode.IDLE
    }

    Column(modifier = modifier.fillMaxHeight()) {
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
                    awaitEachGesture {
                        // Observe the down event at the Initial pass so we detect every touch
                        // (including the start of a manual drag-to-reposition) without
                        // consuming it or interfering with the scrollable's own gesture handling.
                        awaitFirstDown(pass = PointerEventPass.Initial)
                        touchCount++
                    }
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

        fun selectVersion(useGuitar: Boolean) {
            if (useGuitarVersion == useGuitar) return
            mediaPlayer?.release()
            mediaPlayer = null
            isPlayingAudio = false
            useGuitarVersion = useGuitar
        }
        val currentAudioFile = if (useGuitarVersion) guitarAudioFile else audioFile

        BottomActionBar(
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
            actions = buildList {
                add(IconAction(glyph = "✏", description = "Edit song") { onEdit(song) })
                if (guitarAudioFile != null) {
                    add(
                        IconAction(
                            glyph = "🎙",
                            description = "Studio version",
                            enabled = audioFile != null && useGuitarVersion,
                            containerColor = if (!useGuitarVersion) Color(0xFF1E88E5) else null
                        ) { selectVersion(false) }
                    )
                    add(
                        IconAction(
                            glyph = "🎸",
                            description = "Guitar version",
                            enabled = !useGuitarVersion,
                            containerColor = if (useGuitarVersion) Color(0xFF1E88E5) else null
                        ) { selectVersion(true) }
                    )
                }
                if (currentAudioFile != null) {
                    add(
                        IconAction(
                            glyph = if (isPlayingAudio) "⏸" else "▶",
                            description = if (isPlayingAudio) "Pause" else "Play"
                        ) {
                            val player = mediaPlayer
                            when {
                                player == null -> {
                                    mediaPlayer = MediaPlayer().apply {
                                        setDataSource(currentAudioFile.absolutePath)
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
                        }
                    )
                } else {
                    add(
                        IconAction(
                            glyph = "⬇",
                            description = "Download from internet",
                            enabled = !isDownloading,
                            isLoading = isDownloading
                        ) { downloadFromInternet() }
                    )
                }
            }
        )
        downloadStatusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
fun RecordingStudioScreen(
    songRepository: SongRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSong by remember { mutableStateOf<Song?>(null) }
    val song = selectedSong

    if (song == null) {
        RecordingSongPickerScreen(
            songRepository = songRepository,
            onSongSelected = { selectedSong = it },
            onBack = onBack,
            modifier = modifier
        )
    } else {
        RecordingSessionScreen(
            song = song,
            onBack = { selectedSong = null },
            modifier = modifier
        )
    }
}

@Composable
private fun RecordingSongPickerScreen(
    songRepository: SongRepository,
    onSongSelected: (Song) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searchText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        songs = songRepository.getAllSongs("title")
    }

    val filteredSongs = remember(songs, searchText) {
        if (searchText.isBlank()) {
            songs
        } else {
            songs.filter {
                it.title.contains(searchText, ignoreCase = true) ||
                    it.artist.contains(searchText, ignoreCase = true)
            }
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Recording Studio",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(text = "Pick a song to record", fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))
        OutlinedTextField(
            value = searchText,
            onValueChange = { searchText = it },
            label = { Text("Search songs") },
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(filteredSongs) { song ->
                Text(
                    text = "${song.title} — ${song.artist}",
                    fontSize = 19.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSongSelected(song) }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                )
                HorizontalDivider()
            }
            if (filteredSongs.isEmpty()) {
                item { Text("----------------", fontSize = 21.sp) }
            }
        }
        Button(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) {
            Text("Back")
        }
    }
}

private enum class RecordingState { IDLE, RECORDING, STOPPED }

// The mic level on most devices is faint for a phone/tablet held at arm's length during a
// take, so recordings are peak-normalized up to this fraction of full scale. Capped by
// MAX_GAIN_BOOST so a near-silent take (background hiss with no real signal) doesn't get
// amplified into pure noise.
private const val TARGET_PEAK_FRACTION = 0.98f
private const val MAX_GAIN_BOOST = 20.0f

/**
 * Decodes [input] (an AAC/m4a file) and returns the largest absolute PCM sample value found,
 * i.e. the loudest instant in the recording. Used to compute a normalizing gain.
 */
private fun findPeakAmplitude(input: File): Int {
    val extractor = MediaExtractor()
    extractor.setDataSource(input.absolutePath)

    var trackIndex = -1
    var inputFormat: MediaFormat? = null
    for (i in 0 until extractor.trackCount) {
        val format = extractor.getTrackFormat(i)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
        if (mime.startsWith("audio/")) {
            trackIndex = i
            inputFormat = format
            break
        }
    }
    val format = inputFormat ?: run {
        extractor.release()
        return 0
    }
    extractor.selectTrack(trackIndex)

    val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    decoder.configure(format, null, null, 0)
    decoder.start()

    val bufferInfo = MediaCodec.BufferInfo()
    var extractorDone = false
    var decoderDone = false
    var peak = 0

    while (!decoderDone) {
        if (!extractorDone) {
            val inIndex = decoder.dequeueInputBuffer(10_000)
            if (inIndex >= 0) {
                val buffer = decoder.getInputBuffer(inIndex)!!
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    extractorDone = true
                } else {
                    decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }

        val outIndex = decoder.dequeueOutputBuffer(bufferInfo, 10_000)
        if (outIndex >= 0) {
            val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
            if (bufferInfo.size > 0) {
                val outBuffer = decoder.getOutputBuffer(outIndex)!!
                outBuffer.position(bufferInfo.offset)
                outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                outBuffer.order(ByteOrder.LITTLE_ENDIAN)
                val shortBuffer = outBuffer.asShortBuffer()
                for (i in 0 until shortBuffer.remaining()) {
                    val abs = kotlin.math.abs(shortBuffer.get(i).toInt())
                    if (abs > peak) peak = abs
                }
            }
            decoder.releaseOutputBuffer(outIndex, false)
            if (isEos) decoderDone = true
        }
    }

    decoder.stop()
    decoder.release()
    extractor.release()
    return peak
}

/** Gain that scales [input]'s loudest instant up to TARGET_PEAK_FRACTION of full scale. */
private fun computeNormalizingGain(input: File): Float {
    val peak = findPeakAmplitude(input)
    if (peak <= 0) return MAX_GAIN_BOOST
    val target = Short.MAX_VALUE * TARGET_PEAK_FRACTION
    return (target / peak).coerceIn(1.0f, MAX_GAIN_BOOST)
}

/**
 * Decodes [input] (an AAC/m4a file), multiplies every PCM sample by [gain] (clamped to avoid
 * wraparound), and re-encodes the result to [output] as AAC/m4a.
 */
private fun boostAudioGain(input: File, output: File, gain: Float) {
    val extractor = MediaExtractor()
    extractor.setDataSource(input.absolutePath)

    var trackIndex = -1
    var inputFormat: MediaFormat? = null
    for (i in 0 until extractor.trackCount) {
        val format = extractor.getTrackFormat(i)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
        if (mime.startsWith("audio/")) {
            trackIndex = i
            inputFormat = format
            break
        }
    }
    val format = inputFormat ?: run {
        extractor.release()
        input.copyTo(output, overwrite = true)
        return
    }
    extractor.selectTrack(trackIndex)

    val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    val channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    // Recordings come off the mic as mono. Rather than trust the OS to pan a true
    // single-channel stream to both speakers -- this tablet's audio HAL instead routes
    // it to the right channel only, leaving the left silent -- duplicate every sample
    // into both channels here so the output file is genuinely stereo with identical L/R.
    val upmixMonoToStereo = channelCount == 1
    val outputChannelCount = if (upmixMonoToStereo) 2 else channelCount

    val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
    decoder.configure(format, null, null, 0)
    decoder.start()

    val encoderFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, outputChannelCount).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
    }
    val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    encoder.configure(encoderFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    encoder.start()

    val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    var muxerTrackIndex = -1
    var muxerStarted = false

    val bufferInfo = MediaCodec.BufferInfo()
    var extractorDone = false
    var decoderDone = false
    var encoderDone = false

    while (!encoderDone) {
        if (!extractorDone) {
            val inIndex = decoder.dequeueInputBuffer(10_000)
            if (inIndex >= 0) {
                val buffer = decoder.getInputBuffer(inIndex)!!
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    extractorDone = true
                } else {
                    decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }

        if (!decoderDone) {
            var draining = true
            while (draining) {
                val outIndex = decoder.dequeueOutputBuffer(bufferInfo, 10_000)
                if (outIndex < 0) {
                    draining = false
                    continue
                }
                val outBuffer = decoder.getOutputBuffer(outIndex)!!
                val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0

                if (bufferInfo.size > 0) {
                    outBuffer.position(bufferInfo.offset)
                    outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                    outBuffer.order(ByteOrder.LITTLE_ENDIAN)
                    val shortBuffer = outBuffer.asShortBuffer()
                    for (i in 0 until shortBuffer.remaining()) {
                        val boosted = (shortBuffer.get(i) * gain).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        shortBuffer.put(i, boosted.toShort())
                    }

                    val encInIndex = encoder.dequeueInputBuffer(10_000)
                    if (encInIndex >= 0) {
                        val encInBuffer = encoder.getInputBuffer(encInIndex)!!
                        encInBuffer.clear()
                        val queuedSize: Int
                        if (upmixMonoToStereo) {
                            encInBuffer.order(ByteOrder.LITTLE_ENDIAN)
                            val outShorts = encInBuffer.asShortBuffer()
                            val monoSampleCount = shortBuffer.remaining()
                            for (i in 0 until monoSampleCount) {
                                val sample = shortBuffer.get(i)
                                outShorts.put(i * 2, sample)
                                outShorts.put(i * 2 + 1, sample)
                            }
                            queuedSize = monoSampleCount * 2 * 2
                        } else {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            encInBuffer.put(outBuffer)
                            queuedSize = bufferInfo.size
                        }
                        encoder.queueInputBuffer(
                            encInIndex, 0, queuedSize, bufferInfo.presentationTimeUs,
                            if (isEos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                        )
                    }
                } else if (isEos) {
                    val encInIndex = encoder.dequeueInputBuffer(10_000)
                    if (encInIndex >= 0) {
                        encoder.queueInputBuffer(encInIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                }

                decoder.releaseOutputBuffer(outIndex, false)
                if (isEos) {
                    decoderDone = true
                    draining = false
                }
            }
        }

        var draining = true
        while (draining) {
            val outIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000)
            when {
                outIndex >= 0 -> {
                    val encodedData = encoder.getOutputBuffer(outIndex)!!
                    val isEos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        bufferInfo.size = 0
                    }
                    if (bufferInfo.size > 0 && muxerStarted) {
                        encodedData.position(bufferInfo.offset)
                        encodedData.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(muxerTrackIndex, encodedData, bufferInfo)
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                    if (isEos) {
                        encoderDone = true
                        draining = false
                    }
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    muxerTrackIndex = muxer.addTrack(encoder.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                else -> draining = false
            }
        }
    }

    decoder.stop()
    decoder.release()
    encoder.stop()
    encoder.release()
    muxer.stop()
    muxer.release()
    extractor.release()
}

@Composable
private fun RecordingSessionScreen(
    song: Song,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var scrollMode by remember { mutableStateOf(ScrollMode.IDLE) }
    var countdownSeconds by remember { mutableStateOf(0) }
    var touchCount by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMicPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasMicPermission) permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    var recordingState by remember(song.id) { mutableStateOf(RecordingState.IDLE) }
    var recorder by remember(song.id) { mutableStateOf<MediaRecorder?>(null) }
    val tempFile = remember(song.id) { File(context.cacheDir, "recording_studio_temp.m4a") }
    var statusMessage by remember(song.id) { mutableStateOf<String?>(null) }
    var slotFiles by remember(song.id) { mutableStateOf(recordingSlots(context, song.title)) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var playingSlot by remember(song.id) { mutableStateOf<File?>(null) }
    var slotPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    val songAudioFile = remember(song.id) { findAudioFile(context, song.title) }
    var songAudioPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    var isSongAudioPlaying by remember(song.id) { mutableStateOf(false) }

    var guitarTrackFile by remember(song.id) { mutableStateOf(findGuitarAudioFile(context, song.title)) }
    var guitarPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    var isGuitarPlaying by remember(song.id) { mutableStateOf(false) }

    var backingRecordingState by remember(song.id) { mutableStateOf(RecordingState.IDLE) }
    var backingRecorder by remember(song.id) { mutableStateOf<MediaRecorder?>(null) }
    val backingTempFile = remember(song.id) { File(context.cacheDir, "recording_studio_backing_temp.m4a") }
    var backingStatusMessage by remember(song.id) { mutableStateOf<String?>(null) }

    fun stopSlotPlayback() {
        slotPlayer?.release()
        slotPlayer = null
        playingSlot = null
    }

    fun stopSongAudio() {
        songAudioPlayer?.release()
        songAudioPlayer = null
        isSongAudioPlaying = false
    }

    fun stopGuitarTrack() {
        guitarPlayer?.release()
        guitarPlayer = null
        isGuitarPlaying = false
    }

    fun playSongAudio() {
        val file = songAudioFile ?: return
        stopSlotPlayback()
        stopSongAudio()
        stopGuitarTrack()
        songAudioPlayer = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener { stopSongAudio() }
            prepare()
            start()
        }
        isSongAudioPlaying = true
    }

    fun playGuitarTrack() {
        val file = guitarTrackFile ?: return
        stopSlotPlayback()
        stopSongAudio()
        stopGuitarTrack()
        guitarPlayer = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener { stopGuitarTrack() }
            prepare()
            start()
        }
        isGuitarPlaying = true
    }

    DisposableEffect(song.id) {
        onDispose {
            try {
                recorder?.stop()
            } catch (_: Exception) {
            }
            recorder?.release()
            try {
                backingRecorder?.stop()
            } catch (_: Exception) {
            }
            backingRecorder?.release()
            slotPlayer?.release()
            songAudioPlayer?.release()
            guitarPlayer?.release()
        }
    }

    fun startRecording() {
        // Deliberately doesn't stop song-audio or guitar-track playback: if one is already
        // playing via playSongAudio()/playGuitarTrack(), letting it keep running is what makes
        // "play it and record your singing" work with the existing Play/Record buttons.
        stopSlotPlayback()
        statusMessage = null
        try {
            tempFile.parentFile?.mkdirs()
            @Suppress("DEPRECATION")
            recorder = MediaRecorder().apply {
                // Plain MIC, not VOICE_COMMUNICATION: the latter targets VoIP/telephony audio
                // paths and crashes on many tablets whose audio HAL doesn't support it. Gain is
                // boosted in post via boostAudioGain() instead of relying on the source's AGC.
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(tempFile.absolutePath)
                prepare()
                start()
            }
            recordingState = RecordingState.RECORDING
        } catch (e: Exception) {
            statusMessage = "Couldn't start recording: ${e.message}"
            recorder?.release()
            recorder = null
        }
    }

    fun stopRecording() {
        try {
            recorder?.stop()
            recordingState = RecordingState.STOPPED
        } catch (e: Exception) {
            statusMessage = "Recording failed: ${e.message}"
            recordingState = RecordingState.IDLE
        } finally {
            recorder?.release()
            recorder = null
        }
    }

    fun saveToSlot(slot: File) {
        slot.parentFile?.mkdirs()
        showSaveDialog = false
        statusMessage = "Saving..."
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    boostAudioGain(tempFile, slot, computeNormalizingGain(tempFile))
                } catch (_: Exception) {
                    tempFile.copyTo(slot, overwrite = true)
                }
            }
            tempFile.delete()
            recordingState = RecordingState.IDLE
            statusMessage = "Saved to ${slot.name}."
            slotFiles = recordingSlots(context, song.title)
        }
    }

    fun startBackingRecording() {
        stopSlotPlayback()
        stopSongAudio()
        stopGuitarTrack()
        backingStatusMessage = null
        try {
            backingTempFile.parentFile?.mkdirs()
            @Suppress("DEPRECATION")
            backingRecorder = MediaRecorder().apply {
                // Plain MIC, not VOICE_COMMUNICATION: the latter targets VoIP/telephony audio
                // paths and crashes on many tablets whose audio HAL doesn't support it. Gain is
                // boosted in post via boostAudioGain() instead of relying on the source's AGC.
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(backingTempFile.absolutePath)
                prepare()
                start()
            }
            backingRecordingState = RecordingState.RECORDING
        } catch (e: Exception) {
            backingStatusMessage = "Couldn't start recording: ${e.message}"
            backingRecorder?.release()
            backingRecorder = null
        }
    }

    fun stopBackingRecording() {
        try {
            backingRecorder?.stop()
            backingRecordingState = RecordingState.STOPPED
        } catch (e: Exception) {
            backingStatusMessage = "Recording failed: ${e.message}"
            backingRecordingState = RecordingState.IDLE
        } finally {
            backingRecorder?.release()
            backingRecorder = null
        }
    }

    fun saveBackingTrack() {
        val destination = guitarAudioFileFor(context, song.title) ?: return
        destination.parentFile?.mkdirs()
        backingStatusMessage = "Saving..."
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    boostAudioGain(backingTempFile, destination, computeNormalizingGain(backingTempFile))
                } catch (_: Exception) {
                    backingTempFile.copyTo(destination, overwrite = true)
                }
            }
            backingTempFile.delete()
            backingRecordingState = RecordingState.IDLE
            backingStatusMessage = "Backing track saved."
            guitarTrackFile = findGuitarAudioFile(context, song.title)
        }
    }

    fun discardBackingRecording() {
        backingTempFile.delete()
        backingRecordingState = RecordingState.IDLE
        backingStatusMessage = null
    }

    LaunchedEffect(touchCount) {
        if (touchCount == 0) return@LaunchedEffect

        scrollMode = ScrollMode.COUNTDOWN
        for (secondsLeft in AUTO_SCROLL_COUNTDOWN_SECONDS downTo 1) {
            countdownSeconds = secondsLeft
            delay(1000)
        }

        scrollMode = ScrollMode.SCROLLING
        val pixelsPerTick = with(density) { AUTO_SCROLL_DP_PER_SEC.dp.toPx() } * (AUTO_SCROLL_TICK_MS / 1000f)
        while (true) {
            delay(AUTO_SCROLL_TICK_MS)
            if (scrollState.value >= scrollState.maxValue) break
            scrollState.scrollBy(pixelsPerTick)
        }
        scrollMode = ScrollMode.IDLE
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save recording") },
            text = {
                Column {
                    slotFiles.forEachIndexed { index, slot ->
                        Text(
                            text = "Slot ${index + 1}${if (slot.exists()) " (overwrite existing)" else " (empty)"}",
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { saveToSlot(slot) }
                                .padding(vertical = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showSaveDialog = false }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Recording Studio",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Text(text = "${song.title} — ${song.artist}", fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))

        if (!hasMicPermission) {
            Text(
                text = "Microphone permission is required to record.",
                color = Color(0xFFE57373),
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .padding(end = 8.dp)
            ) {
                Text(
                    text = "RECORD CONTROLS",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Button(
                    onClick = { startRecording() },
                    enabled = hasMicPermission && recordingState != RecordingState.RECORDING &&
                        backingRecordingState != RecordingState.RECORDING && slotFiles.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Text(if (recordingState == RecordingState.RECORDING) "● Recording…" else "● Record")
                }
                Button(
                    onClick = { stopRecording() },
                    enabled = recordingState == RecordingState.RECORDING,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Text("■ Stop")
                }
                Button(
                    onClick = { showSaveDialog = true },
                    enabled = recordingState == RecordingState.STOPPED,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Text("Save Audio + Lyrics")
                }
                statusMessage?.let {
                    Text(text = it, color = Color(0xFF64B5F6), fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = "SONG AUDIO",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                if (songAudioFile == null) {
                    Text(
                        text = "No audio file found for this song.",
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                } else {
                    Text(
                        text = "Play along, or hit Record above to sing over it.",
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    Button(
                        onClick = { playSongAudio() },
                        enabled = !isSongAudioPlaying,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text(if (isSongAudioPlaying) "▶ Playing…" else "▶ Play")
                    }
                    Button(
                        onClick = { stopSongAudio() },
                        enabled = isSongAudioPlaying,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text("■ Stop")
                    }
                    Button(
                        onClick = { playSongAudio() },
                        enabled = isSongAudioPlaying,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text("⟲ Restart")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = "GUITAR BACKING TRACK",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                if (guitarTrackFile == null) {
                    Text(
                        text = "No guitar backing track found for this song.",
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                } else {
                    Text(
                        text = "Play along, or hit Record above to sing over it.",
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    Button(
                        onClick = { playGuitarTrack() },
                        enabled = !isGuitarPlaying,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text(if (isGuitarPlaying) "▶ Playing…" else "▶ Play")
                    }
                    Button(
                        onClick = { stopGuitarTrack() },
                        enabled = isGuitarPlaying,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text("■ Stop")
                    }
                    Button(
                        onClick = { playGuitarTrack() },
                        enabled = isGuitarPlaying,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text("⟲ Restart")
                    }
                }

                Text(
                    text = if (guitarTrackFile == null) "Record your own backing track:" else "Record a new backing track:",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)
                )
                Button(
                    onClick = { startBackingRecording() },
                    enabled = hasMicPermission && backingRecordingState != RecordingState.RECORDING &&
                        recordingState != RecordingState.RECORDING,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE53935)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Text(if (backingRecordingState == RecordingState.RECORDING) "● Recording…" else "● Record Backing Track")
                }
                Button(
                    onClick = { stopBackingRecording() },
                    enabled = backingRecordingState == RecordingState.RECORDING,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Text("■ Stop")
                }
                if (backingRecordingState == RecordingState.STOPPED) {
                    Button(
                        onClick = { saveBackingTrack() },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text(if (guitarTrackFile == null) "Save Backing Track" else "Save (Replace Existing)")
                    }
                    Button(
                        onClick = { discardBackingRecording() },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                    ) {
                        Text("Discard")
                    }
                }
                backingStatusMessage?.let {
                    Text(text = it, color = Color(0xFF64B5F6), fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = "SAVED RECORDINGS",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                slotFiles.forEachIndexed { index, slot ->
                    if (slot.exists()) {
                        Button(
                            onClick = {
                                if (playingSlot == slot) {
                                    stopSlotPlayback()
                                } else {
                                    stopSlotPlayback()
                                    stopSongAudio()
                                    stopGuitarTrack()
                                    slotPlayer = MediaPlayer().apply {
                                        setDataSource(slot.absolutePath)
                                        setOnCompletionListener { stopSlotPlayback() }
                                        prepare()
                                        start()
                                    }
                                    playingSlot = slot
                                }
                            },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        ) {
                            Text(if (playingSlot == slot) "⏸ Slot ${index + 1}" else "▶ Slot ${index + 1}")
                        }
                    } else {
                        Text(text = "Slot ${index + 1}: empty", fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                    }
                }
            }

            Column(modifier = Modifier.weight(0.65f).fillMaxHeight()) {
                Text(
                    text = "SONG CHORDS & LYRICS",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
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
                            awaitEachGesture {
                                awaitFirstDown(pass = PointerEventPass.Initial)
                                touchCount++
                            }
                        }
                        .padding(top = 4.dp)
                ) {
                    song.content.lines().forEach { rawLine ->
                        if (rawLine.contains(Regex("""\[[^]]+]"""))) {
                            ChordLine(rawLine)
                        } else {
                            val line = normalizeWhitespace(rawLine).trim()
                            Text(text = line.ifEmpty { " " }, fontSize = 16.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }

        Button(onClick = onBack, modifier = Modifier.padding(top = 8.dp)) {
            Text("Back")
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
