package com.songerizer

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.graphics.BitmapFactory
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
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
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.songerizer.admin.EnrichmentJobs
import com.songerizer.admin.EnrichmentStatus
import com.songerizer.admin.MetadataEnrichment
import com.songerizer.admin.SqlConsole
import com.songerizer.admin.SqlOutcome
import com.songerizer.data.local.AppSettings
import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.local.TempoDetector
import com.songerizer.data.local.audioFileFor
import com.songerizer.data.local.AudioDirSnapshot
import com.songerizer.data.local.findAudioFile
import com.songerizer.data.local.findGuitarAudioFile
import com.songerizer.data.local.guitarAudioFileFor
import com.songerizer.data.local.recordingSlots
import com.songerizer.data.local.renameSongFiles
import com.songerizer.data.model.Playlist
import com.songerizer.data.model.SavedFrequency
import com.songerizer.data.model.Song
import com.songerizer.data.model.isChord
import com.songerizer.data.model.transposeChord
import com.songerizer.data.model.transposeContent
import com.songerizer.data.model.transposeLabel
import com.songerizer.data.remote.ClaudeClient
import com.songerizer.data.remote.LrclibClient
import com.songerizer.ui.ChordFinderDialog
import com.songerizer.data.remote.YouTubeSearchResult
import com.songerizer.data.remote.downloadYouTubeAudio
import com.songerizer.data.remote.searchYouTube
import com.songerizer.data.remote.audioFileDurationSeconds
import com.songerizer.data.remote.replaceSongAudio
import com.songerizer.data.repository.DynamicPlaylists
import com.songerizer.data.repository.EinsteinRepository
import com.songerizer.lyricsync.LyricSyncJobs
import com.songerizer.data.repository.PlaylistRepository
import com.songerizer.data.repository.RANK_ASC_ORDER
import com.songerizer.data.repository.SavedFrequencyRepository
import com.songerizer.data.repository.SongFilter
import com.songerizer.data.repository.SongMatch
import com.songerizer.data.repository.SongRepository
import com.songerizer.data.repository.textSearch
import com.songerizer.data.repository.StatsRepository
import com.songerizer.ml.MiniLmEmbedder
import com.songerizer.playback.CarAudioService
import com.songerizer.server.AppServerService
import com.songerizer.server.AppServerState
import com.songerizer.ui.ReportSharedPlayback
import com.songerizer.ui.ReportSharedView
import com.songerizer.ui.fractionalRowAt
import com.songerizer.ui.theme.SongerizerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.TextUnit
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppSettings.init(applicationContext)
        val localDatabase = LocalDatabase(this)
        val songRepository = SongRepository(localDatabase)
        LyricSyncJobs.init(applicationContext, songRepository)
        LyricSyncJobs.nudge() // catch audio pushed over adb, lyrics edited elsewhere, etc.
        val statsRepository = StatsRepository(localDatabase)
        val einsteinRepository = EinsteinRepository(localDatabase)
        val playlistRepository = PlaylistRepository(localDatabase)
        val savedFrequencyRepository = SavedFrequencyRepository(localDatabase)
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
                        savedFrequencyRepository = savedFrequencyRepository,
                        localDatabase = localDatabase,
                        miniLmEmbedder = { miniLmEmbedder },
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

}

private enum class MenuOption(
    val label: String,
    @DrawableRes val iconRes: Int? = null,
    val visible: Boolean = true,
    // Matches the key the same icon is served/overridden under on the web side (see
    // SettingsRoutes.ICON_KEYS and SongerizerServer's NAV_ICON_REGEX handling) -- uploading a
    // replacement PNG from admin.html swaps this tile's icon too, not just the HTML nav's.
    val iconKey: String? = null
) {
    SIMON("Songbook", R.drawable.menu_simon, iconKey = "songbook"),
    DYLAN("Write A Song", R.drawable.menu_dylan, iconKey = "dylan"),
    KASEM("DJ Bees", R.drawable.menu_kasem, iconKey = "kasem"),
    CAR_AUDIO("Car Audio", R.drawable.menu_car_audio, iconKey = "car-audio"),
    GIG("The Gig", R.drawable.menu_gig, iconKey = "gig"),
    KARAOKE("Karaoke", R.drawable.menu_karaoke, iconKey = "karaoke"),
    ROCKYOKIE("Search YouTube", R.drawable.menu_rockyokie, iconKey = "rockyokie"),
    RECORDING_STUDIO("Recording Studio", R.drawable.menu_recording_studio, iconKey = "recording-studio"),
    EINSTEIN("Playlist Maker", R.drawable.menu_einstein, iconKey = "playlists"),
    FHZ("FHz", R.drawable.menu_fhz, iconKey = "fhz"),
    ABOUT("About", R.drawable.menu_about, iconKey = "about"),
    ADMIN("Admin", R.drawable.menu_admin, iconKey = "admin")
}

@Composable
fun SongerizerApp(
    songRepository: SongRepository,
    statsRepository: StatsRepository,
    einsteinRepository: EinsteinRepository,
    playlistRepository: PlaylistRepository,
    savedFrequencyRepository: SavedFrequencyRepository,
    localDatabase: LocalDatabase,
    miniLmEmbedder: () -> MiniLmEmbedder,
    modifier: Modifier = Modifier
) {
    var currentScreen by remember { mutableStateOf<MenuOption?>(null) }
    var songToEdit by remember { mutableStateOf<Song?>(null) }
    var simonSelectedSong by remember { mutableStateOf<Song?>(null) }
    // Songbook's list, search and scroll position, kept here so a trip to the full editor
    // (Write A Song) and back lands in the same place. Fresh each time Songbook is entered
    // from the menu.
    var songbookList by remember { mutableStateOf(SongbookListState()) }

    when (currentScreen) {
        null -> MainMenuScreen(onSelect = { currentScreen = it }, modifier = modifier)
        MenuOption.SIMON -> SongListScreen(
            songRepository = songRepository,
            statsRepository = statsRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
            selectedSong = simonSelectedSong,
            onSelectedSongChange = { simonSelectedSong = it },
            listState = songbookList,
            onBack = {
                songbookList = SongbookListState()
                currentScreen = null
            },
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
                val openedFromSongbook = songToEdit
                songToEdit = null
                if (editedSong != null) {
                    // Swap the edit into Songbook's list so it shows on Back.
                    songbookList.songs = songbookList.songs.map { if (it.id == editedSong.id) editedSong else it }
                    simonSelectedSong = editedSong
                    currentScreen = MenuOption.SIMON
                } else if (openedFromSongbook != null) {
                    // Deleted: back to Songbook's list, where it was, without the song.
                    songbookList.songs = songbookList.songs.filter { it.id != openedFromSongbook.id }
                    simonSelectedSong = null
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
            songRepository = songRepository,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.KASEM -> KasemScreen(
            songRepository = songRepository,
            playlistRepository = playlistRepository,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.CAR_AUDIO -> CarAudioScreen(
            songRepository = songRepository,
            playlistRepository = playlistRepository,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.GIG -> GigScreen(
            songRepository = songRepository,
            playlistRepository = playlistRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
            onBack = { currentScreen = null },
            modifier = modifier
        )
        MenuOption.KARAOKE -> KaraokeScreen(
            songRepository = songRepository,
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
        MenuOption.FHZ -> FrequencyScreen(
            savedFrequencyRepository = savedFrequencyRepository,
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
            text = "The Music I Love",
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
                    painter = overridableIconPainter(option.iconKey, option.iconRes),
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

/**
 * [fallbackRes] unless [iconKey] has a replacement uploaded from admin.html's Icons section (see
 * SettingsRoutes.saveIcon), in which case that PNG is decoded and used instead. Re-checks the
 * override file's mtime on every recomposition of this key so a fresh upload shows up the next
 * time this screen recomposes, without needing an app restart.
 */
@Composable
private fun overridableIconPainter(iconKey: String?, @DrawableRes fallbackRes: Int): Painter {
    if (iconKey == null) return painterResource(fallbackRes)
    val context = LocalContext.current
    val overrideFile = remember(iconKey) { File(context.getExternalFilesDir(null), "custom_icons/$iconKey.png") }
    val bitmap = remember(iconKey, overrideFile.lastModified()) {
        if (overrideFile.isFile) BitmapFactory.decodeFile(overrideFile.absolutePath)?.asImageBitmap() else null
    }
    return bitmap?.let { BitmapPainter(it) } ?: painterResource(fallbackRes)
}

private data class AboutEntry(val name: String, val description: String)

// Keep in step with ENTRIES in assets/web/about.html.
private val ABOUT_ENTRIES = listOf(
    AboutEntry(
        "Songbook",
        "Songbook is the “serious about the catalog” one—every song lives here with scrollable " +
            "lyrics and chords, plus the option to play MP3s if you want the audio version of “I " +
            "swear I knew this already.” Wrong key for your voice? Transpose it and pretend it was " +
            "always that way."
    ),
    AboutEntry(
        "Write A Song",
        "Write A Song is for the “what if I just wrote one line?” moments. It’s where new song " +
            "ideas go to be captured—lyrics and chords, no judgment, and definitely no pressure to " +
            "become a hit."
    ),
    AboutEntry(
        "Search YouTube",
        "Search YouTube is the “content from the internet, but make it usable” wizard. Search by " +
            "artist, title, partial lyrics, or paste a link—then save it as a song with its own MP3, " +
            "so it can live on your mobile device where it belongs."
    ),
    AboutEntry(
        "Playlist Maker",
        "Playlist Maker is the “let’s pretend we’re organizing the universe” section. It builds " +
            "sets of songs that belong together for… any reason. Sometimes it’s theme. Sometimes it’s " +
            "vibes. Sometimes it’s because your brain said, “These should meet.”"
    ),
    AboutEntry(
        "DJ Bees",
        "DJ Bees is the DJ who never takes a break and never takes requests from strangers. Pick " +
            "a playlist and it plays straight through, shuffled if you like. Missing an MP3? It goes " +
            "and finds one on YouTube, mid-set, without breaking a sweat."
    ),
    AboutEntry(
        "Car Audio",
        "Car Audio is DJ Bees for the road. Pick a playlist and it plays over your car’s " +
            "Bluetooth—song titles and artists show up on the dash, and the steering-wheel buttons " +
            "skip, go back, play and pause, no phone-fiddling required. It only plays songs whose " +
            "MP3s are already on the device."
    ),
    AboutEntry(
        "The Gig",
        "The Gig is for when you’re the one playing. Pick a playlist as your set list and step " +
            "through it song by song—lyrics and chords up front, auto-scroll on a tap, and the screen " +
            "stays awake so it doesn’t go dark mid-verse. Tap ▶ to play the song along with you and " +
            "the chords and lyrics scroll in time with it, just like Karaoke."
    ),
    AboutEntry(
        "Karaoke",
        "Karaoke is for when the shower isn’t a big enough venue. Pick a playlist and sing along " +
            "while the lyrics scroll with the music. Songs that have been lyric-synced light up each " +
            "word as it’s sung and show the current chord, so the only thing left to get wrong is the " +
            "singing."
    ),
    AboutEntry(
        "Recording Studio",
        "Recording Studio is the “I can do it myself” room. Record yourself singing a song, keep " +
            "up to two takes of each, add your own guitar backing track, and carry your musical " +
            "brainwaves around like you’re in a documentary."
    ),
    AboutEntry(
        "FHz",
        "FHz plays a plain sine-wave tone at any frequency you type in, fractions of a Hz " +
            "included. Save the ones you like with a note about why, and come back to them later."
    ),
    AboutEntry(
        "Shared",
        "Shared is “here, look at my screen” without handing over your phone. Tap 📤 on a song, " +
            "and anyone with the web page open on its Shared tab sees the lyrics and scrolls along " +
            "with you. Chords optional, for the singers."
    ),
    AboutEntry(
        "Admin",
        "Admin is the room with all the switches. Start the web server to use all this from a " +
            "browser, add your Claude API key, sync lyrics to the music, fill in missing song " +
            "details, or poke the database directly. Backups and restores are on the website’s Admin " +
            "page."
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

// One row per MetadataEnrichment pass on the Admin screen: some start control(s), a spinner +
// Cancel button while that pass's EnrichmentJobs key is running, and the done/total or final
// message underneath -- shared here since all four passes need the same surrounding layout, only
// the start control(s) differ (word density additionally needs a batch-size field, see below).
@Composable
private fun EnrichmentControlsRow(
    jobKey: String,
    status: EnrichmentStatus,
    startControls: @Composable RowScope.() -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(bottom = 4.dp)
    ) {
        startControls()
        if (status.running) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            TextButton(onClick = { EnrichmentJobs.cancel(jobKey) }) { Text("Cancel") }
        }
    }
    val statusText = status.message ?: if (status.running) {
        if (status.total > 0) "${status.done}/${status.total}…" else "Running…"
    } else null
    statusText?.let {
        Text(text = it, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
    }
}

@Composable
private fun EnrichmentPassRow(label: String, jobKey: String, status: EnrichmentStatus, onStart: () -> Unit) {
    EnrichmentControlsRow(jobKey, status) {
        Button(onClick = onStart, enabled = !status.running) { Text(label) }
    }
}

@Composable
private fun AdminScreen(
    localDatabase: LocalDatabase,
    songRepository: SongRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(AppServerState.isAlive) }
    var serverAddresses by remember { mutableStateOf(AppServerState.addresses) }
    var error by remember { mutableStateOf<String?>(AppServerState.lastError) }
    var showServer by remember { mutableStateOf(false) }
    var usbOnly by remember { mutableStateOf(AppServerState.usbOnly) }

    var sql by rememberSaveable { mutableStateOf("SELECT * FROM songs LIMIT 20") }
    var outcome by remember { mutableStateOf<SqlOutcome?>(null) }
    var queryRunning by remember { mutableStateOf(false) }

    var showSettings by remember { mutableStateOf(false) }
    var displayNameField by remember { mutableStateOf(AppSettings.displayName) }
    var anthropicKeyField by remember { mutableStateOf("") }
    var settingsMessage by remember { mutableStateOf<String?>(null) }

    var showEnrichment by remember { mutableStateOf(false) }
    var showLyricSync by remember { mutableStateOf(false) }
    val lyricSyncStatus by LyricSyncJobs.status.collectAsState()
    var lyricSyncQueuedMessage by remember { mutableStateOf<String?>(null) }
    val lyricSyncScope = rememberCoroutineScope()
    // The technical/tempo/descriptive-tag/word-density passes themselves live in
    // com.songerizer.admin.MetadataEnrichment; EnrichmentJobs runs them as background jobs owned
    // by the process (not this Composable), shared with the HTTP server's
    // /api/admin/enrich/{type}/{start,status,cancel} routes -- so a pass started from the browser
    // shows up here too, survives navigating away from this screen, and can be cancelled from
    // either place.
    val enrichmentStatuses by EnrichmentJobs.statuses.collectAsState()
    var wordDensityBatchSize by rememberSaveable { mutableStateOf("5") }

    val pageScroll = rememberScrollState()

    fun runSql() {
        if (sql.isBlank() || queryRunning) return
        queryRunning = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { SqlConsole.run(localDatabase.database, sql) }
            outcome = result
            queryRunning = false
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(pageScroll)) {
            Text(
                text = "Admin",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text(
                text = "Query songs.db directly. SELECT / WITH / PRAGMA / EXPLAIN return rows; " +
                    "anything else runs as a statement.",
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            OutlinedTextField(
                value = sql,
                onValueChange = { sql = it },
                label = { Text("SQL") },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                minLines = 2,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(bottom = 8.dp)
            ) {
                Button(onClick = { runSql() }, enabled = sql.isNotBlank() && !queryRunning) { Text("Run") }
                if (queryRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }

            when (val result = outcome) {
                is SqlOutcome.Failure -> Text(
                    text = result.text,
                    color = Color(0xFFE53935),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                is SqlOutcome.Message -> Text(
                    text = result.text,
                    color = Color(0xFF43A047),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                is SqlOutcome.Rows -> SqlResultView(
                    rows = result,
                    // Fixed height: its LazyColumn can't be measured unbounded inside the scrolling page.
                    modifier = Modifier.height(360.dp).fillMaxWidth()
                )
                null -> Unit
            }

            Text(
                text = (if (showServer) "▾ Web server" else "▸ Web server") + (if (running) " (running)" else ""),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF64B5F6),
                modifier = Modifier
                    .clickable { showServer = !showServer }
                    .padding(vertical = 6.dp)
            )
            if (showServer) {
                Text(
                    text = "Serves the whole app (browse/play/search/playlists/FHz, plus this Admin " +
                        "console) to a browser on another device -- same WiFi, or over Tailscale " +
                        "from anywhere. No TLS here, so only run it on a trusted network or an " +
                        "already-encrypted overlay like Tailscale. Choose \"USB only\" for a device " +
                        "with no network: the server listens on loopback and you reach it with " +
                        "`adb forward tcp:8080 tcp:8080`.",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Row(modifier = Modifier.padding(bottom = 8.dp)) {
                    FilterChip(
                        selected = !usbOnly,
                        onClick = { usbOnly = false },
                        enabled = !running,
                        label = { Text("WiFi / network") }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilterChip(
                        selected = usbOnly,
                        onClick = { usbOnly = true },
                        enabled = !running,
                        label = { Text("USB only (adb forward)") }
                    )
                }
                Text(
                    text = if (running) "● Server running" else "○ Server stopped",
                    color = if (running) Color(0xFF43A047) else Color.Gray,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace
                )
                if (running) {
                    if (serverAddresses.isEmpty()) {
                        Text("Resolving address…", fontSize = 12.sp, color = Color.Gray)
                    } else {
                        Text(
                            "Connect from a browser at:",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        serverAddresses.forEach { address ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SelectionContainer(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = address,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(vertical = 1.dp)
                                    )
                                }
                                TextButton(onClick = {
                                    val sharedUrl = "$address/shared.html"
                                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                        as android.content.ClipboardManager
                                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Shared song URL", sharedUrl))
                                    android.widget.Toast.makeText(context, "Copied $sharedUrl", android.widget.Toast.LENGTH_SHORT).show()
                                }) {
                                    Text("Copy URL", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                error?.let {
                    Text(
                        text = "Error: $it",
                        color = Color(0xFFE53935),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }

            Text(
                text = if (showSettings) "▾ Settings" else "▸ Settings",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF64B5F6),
                modifier = Modifier
                    .clickable { showSettings = !showSettings }
                    .padding(vertical = 6.dp)
            )
            if (showSettings) {
                OutlinedTextField(
                    value = displayNameField,
                    onValueChange = { displayNameField = it },
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                )
                Text(
                    text = "Used for the \"Shared From …\" page in the web UI.",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Button(onClick = {
                    AppSettings.displayName = displayNameField.trim()
                    settingsMessage = "Display name saved."
                }) { Text("Save name") }

                OutlinedTextField(
                    value = anthropicKeyField,
                    onValueChange = { anthropicKeyField = it },
                    label = { Text("Anthropic API key override (blank = keep current)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp)
                )
                Button(onClick = {
                    if (anthropicKeyField.isNotBlank()) AppSettings.anthropicApiKeyOverride = anthropicKeyField.trim()
                    anthropicKeyField = ""
                    settingsMessage = "Key saved."
                }) { Text("Save key") }
                Text(
                    text = "Anthropic: " + (if (AppSettings.anthropicApiKeyOverride != null) "custom" else "build default"),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
                settingsMessage?.let {
                    Text(text = it, color = Color(0xFF43A047), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Text(
                    text = "Custom icon uploads are in admin.html (open the web server above in a browser).",
                    fontSize = 12.sp,
                    color = Color.Gray,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                )
            }

            Text(
                text = if (showEnrichment) "▾ Enrich song metadata" else "▸ Enrich song metadata",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF64B5F6),
                modifier = Modifier
                    .clickable { showEnrichment = !showEnrichment }
                    .padding(vertical = 6.dp)
            )
            if (showEnrichment) {
                Text(
                    text = "Technical properties (bitrate, sample rate, channels, duration, file " +
                        "size) are read straight off each song's local mp3 -- fast, no network, " +
                        "so the whole library is reprocessed every tap. Tempo (BPM) is estimated " +
                        "by decoding and analyzing the audio itself, so it's slower, and only " +
                        "processes songs without a tempo yet, so tap it again after adding new " +
                        "songs rather than to redo the whole library. Descriptive tags (album, " +
                        "genre, year, composer, etc.) come from Claude, 100 songs at a time to " +
                        "stay within rate limits -- tap again to keep going through the rest of " +
                        "the library. Word density (words/min) runs on-device speech recognition " +
                        "over a sample of each song and stores words heard per minute as its own " +
                        "metric -- a coarse, genre-blind signal (handy for flagging rap-heavy or " +
                        "instrumental tracks), not a literal lyric count, and needs Android 13+ " +
                        "with on-device speech recognition available. It's slow enough (several seconds per chunk of each song) that " +
                        "a full library can take hours, so it only processes a batch of songs per " +
                        "tap -- set how many below, and tap again later to keep going.",
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                EnrichmentPassRow(
                    label = "Fill technical properties",
                    jobKey = "technical",
                    status = enrichmentStatuses["technical"] ?: EnrichmentStatus(),
                    onStart = { EnrichmentJobs.start("technical") { onProgress, shouldStop -> MetadataEnrichment.runTechnical(context, songRepository, onProgress, shouldStop) } }
                )
                EnrichmentPassRow(
                    label = "Detect tempo (BPM)",
                    jobKey = "tempo",
                    status = enrichmentStatuses["tempo"] ?: EnrichmentStatus(),
                    onStart = { EnrichmentJobs.start("tempo") { onProgress, shouldStop -> MetadataEnrichment.runTempo(context, songRepository, onProgress, shouldStop) } }
                )
                EnrichmentControlsRow(
                    jobKey = "word-density",
                    status = enrichmentStatuses["word-density"] ?: EnrichmentStatus()
                ) {
                    val wordDensityStatus = enrichmentStatuses["word-density"] ?: EnrichmentStatus()
                    OutlinedTextField(
                        value = wordDensityBatchSize,
                        onValueChange = { if (it.length <= 4 && it.all(Char::isDigit)) wordDensityBatchSize = it },
                        label = { Text("Songs") },
                        singleLine = true,
                        enabled = !wordDensityStatus.running,
                        modifier = Modifier.width(90.dp)
                    )
                    Button(
                        onClick = {
                            val limit = wordDensityBatchSize.toIntOrNull()?.coerceAtLeast(1) ?: 5
                            EnrichmentJobs.start("word-density") { onProgress, shouldStop ->
                                MetadataEnrichment.runWordDensity(context, songRepository, onProgress, shouldStop, limit)
                            }
                        },
                        enabled = !wordDensityStatus.running
                    ) { Text("Detect word density (words/min)") }
                }
                TextButton(
                    onClick = {
                        sql = "SELECT title, artist, word_count, word_density_wpm FROM songs " +
                            "WHERE word_density_wpm IS NOT NULL ORDER BY word_density_wpm DESC"
                        runSql()
                        scope.launch { pageScroll.animateScrollTo(0) }
                    },
                    modifier = Modifier.padding(bottom = 4.dp)
                ) { Text("View word-density results (jumps to the SQL box above)") }
                EnrichmentPassRow(
                    label = "Fetch descriptive tags via Claude",
                    jobKey = "descriptive-tags",
                    status = enrichmentStatuses["descriptive-tags"] ?: EnrichmentStatus(),
                    onStart = { EnrichmentJobs.start("descriptive-tags") { onProgress, shouldStop -> MetadataEnrichment.runDescriptiveTags(songRepository, onProgress, shouldStop) } }
                )
            }

            Text(
                text = if (showLyricSync) "▾ Lyric sync" else "▸ Lyric sync",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF64B5F6),
                modifier = Modifier
                    .clickable { showLyricSync = !showLyricSync }
                    .padding(vertical = 6.dp)
            )
            if (showLyricSync) {
                Text(
                    text = if (!LyricSyncJobs.isSupported) {
                        "On-device lyric sync isn't built into this copy of the app (it needs a 64-bit " +
                            "device and a build with whisper.cpp). Use align_lyrics.py on the PC instead."
                    } else {
                        "Works out when each lyric word is sung, for the karaoke highlight and scrolling, " +
                            "by listening to each song's mp3 on this device. Roughly a minute or two per " +
                            "song, so a whole library takes hours -- keep the app open meanwhile. Songs " +
                            "already synced re-sync by themselves when their lyrics or mp3 change; this " +
                            "button also does the ones never synced. The first run downloads the speech " +
                            "model (~${com.songerizer.lyricsync.WhisperModel.APPROX_MB} MB)."
                    },
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                if (LyricSyncJobs.isSupported) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        Button(
                            onClick = { lyricSyncScope.launch { lyricSyncQueuedMessage = "Queued ${LyricSyncJobs.requestAllOutOfDate()} song(s)." } },
                            enabled = !lyricSyncStatus.running
                        ) { Text("Sync all out-of-date songs") }
                        if (lyricSyncStatus.running) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            TextButton(onClick = { LyricSyncJobs.cancel() }) { Text("Cancel") }
                        }
                    }
                    val text = if (lyricSyncStatus.running) {
                        "\"${lyricSyncStatus.songTitle ?: "…"}\": ${lyricSyncStatus.step ?: "starting"}" +
                            (if (lyricSyncStatus.queued > 0) " -- ${lyricSyncStatus.queued} more queued" else "")
                    } else lyricSyncStatus.message ?: lyricSyncQueuedMessage
                    text?.let { Text(text = it, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp)) }
                }
            }
        }

        BottomActionBar(
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
            actions = listOf(
                if (running) {
                    IconAction(glyph = "■", description = "Stop server", containerColor = Color(0xFFE53935)) {
                        AppServerService.stop(context)
                        running = false
                        serverAddresses = emptyList()
                        error = null
                    }
                } else {
                    IconAction(glyph = "▶", description = "Start server") {
                        try {
                            AppServerService.start(context, usbOnly)
                            running = true
                            error = null
                            // Give the service a moment to bind + resolve its addresses.
                            scope.launch {
                                delay(500)
                                running = AppServerState.isAlive
                                serverAddresses = AppServerState.addresses
                                error = AppServerState.lastError
                                // Only open the details when there's an error to show in them.
                                if (error != null) showServer = true
                            }
                        } catch (e: Exception) {
                            error = e.message ?: "couldn't start server"
                            showServer = true
                        }
                    }
                }
            )
        )
    }
}

/** Horizontally + vertically scrollable grid for a SELECT result; header stays aligned with rows. */
@Composable
private fun SqlResultView(rows: SqlOutcome.Rows, modifier: Modifier = Modifier) {
    if (rows.columns.isEmpty()) {
        Text("No columns.", color = Color.Gray, modifier = modifier)
        return
    }
    val hScroll = rememberScrollState()
    val cell = Modifier.width(160.dp).padding(horizontal = 6.dp, vertical = 4.dp)
    Column(modifier) {
        Row(modifier = Modifier.horizontalScroll(hScroll)) {
            rows.columns.forEach { name ->
                Text(
                    text = name,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = cell
                )
            }
        }
        HorizontalDivider()
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(rows.rows) { row ->
                Row(modifier = Modifier.horizontalScroll(hScroll)) {
                    row.forEach { value ->
                        Text(
                            text = value ?: "NULL",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = if (value == null) Color.Gray else Color.Unspecified,
                            maxLines = 8,
                            modifier = cell
                        )
                    }
                }
                HorizontalDivider()
            }
            item {
                Text(
                    text = "${rows.rows.size} row(s)" +
                        if (rows.truncated) " — truncated at ${SqlConsole.MAX_ROWS}" else "",
                    fontSize = 12.sp,
                    color = Color.Gray,
                    modifier = Modifier.padding(vertical = 6.dp)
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

/**
 * DJ Bees used to be YouTube search (that job now lives in Search YouTube, which needs a found
 * video to seed its save form anyway). DJ Bees is now a DJ: pick playlists, and it builds a
 * queue from their combined songs and plays it straight through, downloading audio on the
 * fly (same YouTube-search-and-download path Search YouTube/SongDetailScreen use) for any song
 * that doesn't already have a local MP3.
 */
@Composable
private fun KasemScreen(
    songRepository: SongRepository,
    playlistRepository: PlaylistRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    // False only once the initial load below has actually finished -- distinguishes "still
    // loading" from "genuinely no saved playlists" so the empty-state text below doesn't flash
    // during the brief window where playlists is still its initial emptyList().
    var isLoadingPlaylists by remember { mutableStateOf(true) }
    // Loaded alongside playlists so both the dynamic-playlist song counts and startDj() (which
    // needs to resolve a dynamic playlist's membership) can reuse it without re-querying.
    var allSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var shuffle by remember { mutableStateOf(true) }
    // Name of the playlist currently queued up, shown in the "DJ Playlist: <name>" header
    // while playing. Only one playlist can be playing at a time -- tapping one jumps straight
    // into playback rather than accumulating a multi-playlist selection.
    var currentPlaylistName by remember { mutableStateOf<String?>(null) }

    var queue by remember { mutableStateOf<List<Song>>(emptyList()) }
    // Song ids that entered the queue via the Guitar Backing Tracks dynamic playlist -- the
    // playback effect below plays their "_guitar" backing track rather than the full mix.
    var guitarTrackSongIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var queueIndex by remember { mutableStateOf(0) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    // True only once the current player has finished preparing -- guards pause/resume against
    // calling start()/pause() on a player that's still in prepareAsync().
    var playerReady by remember { mutableStateOf(false) }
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

    LaunchedEffect(Unit) {
        val songs = songRepository.getAllSongs("title COLLATE NOCASE")
        allSongs = songs
        playlists = DynamicPlaylists.getAll(context, songs) + playlistRepository.getAllPlaylists()
        isLoadingPlaylists = false
    }

    DisposableEffect(Unit) {
        onDispose { mediaPlayer?.release() }
    }

    fun releasePlayer() {
        mediaPlayer?.release()
        mediaPlayer = null
        isPlaying = false
        playerReady = false
    }

    // Prev/Next: move the selection. If a track was already playing (or loading to play) when
    // you pressed it, immediately start the newly-selected one; if nothing was playing, just
    // move the highlight and leave playback stopped.
    fun selectTrack(step: Int) {
        if (queue.isEmpty()) return
        val wasActive = isPlaying || isLoadingTrack
        releasePlayer()
        queueIndex = ((queueIndex + step) % queue.size + queue.size) % queue.size
        isLoadingTrack = false
        statusMessage = null
        if (wasActive) {
            armed = true
            consecutiveFailures = 0
            playToken++
        } else {
            armed = false
        }
    }

    // Jump straight to a specific queue entry. A long-press on a title plays it immediately;
    // a plain tap just moves the selection (and keeps playing there if a track was already
    // playing, same rule as Prev/Next).
    fun jumpToTrack(index: Int, play: Boolean) {
        if (index !in queue.indices) return
        val wasActive = isPlaying || isLoadingTrack
        releasePlayer()
        queueIndex = index
        isLoadingTrack = false
        statusMessage = null
        if (play || wasActive) {
            armed = true
            consecutiveFailures = 0
            playToken++
        } else {
            armed = false
        }
    }

    // Pause or resume the current track in place, so resume continues from the same spot
    // rather than restarting. No-op until a track has actually started (nothing to pause).
    fun togglePause() {
        val player = mediaPlayer ?: return
        if (!playerReady) return
        if (player.isPlaying) {
            player.pause()
            isPlaying = false
        } else {
            player.start()
            isPlaying = true
        }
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
        // Songs pulled in via the Guitar Backing Tracks playlist play their hand-copied
        // "_guitar" track; fall back to the full mix if that file has since gone missing.
        var audioFile = if (song.id in guitarTrackSongIds) {
            findGuitarAudioFile(context, song.title, song.artist) ?: findAudioFile(context, song.title, song.artist)
        } else {
            findAudioFile(context, song.title, song.artist)
        }
        if (audioFile == null) {
            val destination = audioFileFor(context, song.title, song.artist)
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
                playerReady = true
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

    fun startDj(playlist: Playlist) {
        scope.launch {
            val songs = if (DynamicPlaylists.isDynamic(playlist.id)) {
                DynamicPlaylists.songsFor(playlist.id, context, allSongs)
            } else {
                playlistRepository.getSongsForPlaylist(playlist.id)
            }
            if (songs.isEmpty()) {
                statusMessage = "That playlist has no songs."
                return@launch
            }
            releasePlayer()
            armed = false
            consecutiveFailures = 0
            queueIndex = 0
            guitarTrackSongIds = if (playlist.id == DynamicPlaylists.GUITAR_BACKING_TRACKS_ID) {
                songs.map { it.id }.toSet()
            } else {
                emptySet()
            }
            currentPlaylistName = playlist.name
            queue = if (shuffle) songs.shuffled() else songs
        }
    }

    fun backToPlaylists() {
        releasePlayer()
        armed = false
        queue = emptyList()
        queueIndex = 0
        statusMessage = null
        currentPlaylistName = null
    }

    if (queue.isEmpty()) {
        Column(modifier = modifier.fillMaxHeight()) {
            Text(
                text = "DJ Bees",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text("Pick a playlist to play.", fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))

            PlaylistPickerList(
                playlists = playlists,
                isLoading = isLoadingPlaylists,
                onPick = { startDj(it) },
                modifier = Modifier.weight(1f)
            )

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

            BottomActionBar(onBack = onBack)
        }
        return
    }

    val currentSong = queue.getOrNull(queueIndex)
    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "DJ Playlist: ${currentPlaylistName.orEmpty()}",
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
            IconActionButton(
                IconAction(
                    glyph = if (isPlaying) "⏸" else "⏯",
                    description = if (isPlaying) "Pause" else "Resume",
                    enabled = playerReady
                ) { togglePause() }
            )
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { jumpToTrack(index, play = false) },
                            onLongClick = { jumpToTrack(index, play = true) }
                        )
                        .padding(vertical = 4.dp)
                )
            }
        }

        BottomActionBar(onBack = { backToPlaylists() }, modifier = Modifier.padding(top = 8.dp))
    }
}

/**
 * Car Audio: DJ Bees' pick-a-playlist-and-go, but played through CarAudioService's MediaSession
 * so a car's Bluetooth head unit shows what's playing and its steering-wheel buttons control it.
 * This screen never owns a player -- it reads from and sends to a MediaController -- so a skip
 * from the steering wheel shows up here too, and playback outlives the screen: leaving via the
 * menu button keeps the music going, and coming back picks the running queue back up.
 *
 * Only songs with an MP3 already on the device get queued. There are no on-the-fly YouTube
 * downloads like DJ Bees has: a car's connection is unreliable, and the whole queue is handed
 * to the session (and so to the car) up front.
 */
@Composable
private fun CarAudioScreen(
    songRepository: SongRepository,
    playlistRepository: PlaylistRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var isLoadingPlaylists by remember { mutableStateOf(true) }
    // Needed to resolve dynamic playlists' membership (same as DJ Bees).
    var allSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var shuffle by remember { mutableStateOf(true) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isStarting by remember { mutableStateOf(false) }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    // Mirrors of the session's state, refreshed by the listener below on every player event --
    // including ones the car caused.
    var queue by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var queueIndex by remember { mutableStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }
    var nowPlaying by remember { mutableStateOf(MediaMetadata.EMPTY) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val songs = songRepository.getAllSongs("title COLLATE NOCASE")
        allSongs = songs
        playlists = DynamicPlaylists.getAll(context, songs) + playlistRepository.getAllPlaylists()
        isLoadingPlaylists = false
    }

    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, CarAudioService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            { controller = runCatching { future.get() }.getOrNull() },
            ContextCompat.getMainExecutor(context)
        )
        // Only disconnects this screen; the service keeps playing if it was.
        onDispose { MediaController.releaseFuture(future) }
    }

    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose {}
        fun sync() {
            queue = List(c.mediaItemCount) { c.getMediaItemAt(it) }
            queueIndex = c.currentMediaItemIndex
            isPlaying = c.isPlaying
            isBuffering = c.playbackState == Player.STATE_BUFFERING
            playlistName = c.playlistMetadata.title?.toString().orEmpty()
            nowPlaying = c.mediaMetadata
        }
        sync()
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = sync()
        }
        c.addListener(listener)
        onDispose { c.removeListener(listener) }
    }

    fun startCarAudio(playlist: Playlist) {
        if (controller == null) {
            statusMessage = "Still connecting to the player — try again in a moment."
            return
        }
        isStarting = true
        statusMessage = null
        scope.launch {
            val songs = if (DynamicPlaylists.isDynamic(playlist.id)) {
                DynamicPlaylists.songsFor(playlist.id, context, allSongs)
            } else {
                playlistRepository.getSongsForPlaylist(playlist.id)
            }
            // Songs pulled in via the Guitar Backing Tracks playlist play their "_guitar" track,
            // falling back to the full mix (same rule as DJ Bees).
            val isGuitarPlaylist = playlist.id == DynamicPlaylists.GUITAR_BACKING_TRACKS_ID
            val playable = withContext(Dispatchers.IO) {
                val audioDir = AudioDirSnapshot(context)
                songs.mapNotNull { song ->
                    val file = (if (isGuitarPlaylist) audioDir.findGuitarAudioFile(song.title, song.artist) else null)
                        ?: audioDir.findAudioFile(song.title, song.artist)
                    file?.let { song to it }
                }
            }
            isStarting = false
            val c = controller ?: return@launch
            if (playable.isEmpty()) {
                statusMessage = if (songs.isEmpty()) {
                    "That playlist has no songs."
                } else {
                    "None of that playlist's songs have an MP3 on this device."
                }
                return@launch
            }
            val ordered = if (shuffle) playable.shuffled() else playable
            val items = ordered.mapIndexed { index, (song, file) ->
                carAudioMediaItem(song, file, position = index + 1, total = ordered.size)
            }
            c.setPlaylistMetadata(MediaMetadata.Builder().setTitle(playlist.name).build())
            // Wraps around at either end, like DJ Bees' Prev/Next.
            c.repeatMode = Player.REPEAT_MODE_ALL
            c.setMediaItems(items, 0, 0L)
            c.prepare()
            c.play()
            val skipped = songs.size - playable.size
            if (skipped > 0) {
                statusMessage = if (skipped == 1) {
                    "Skipped 1 song with no MP3 on this device."
                } else {
                    "Skipped $skipped songs with no MP3 on this device."
                }
            }
        }
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    // Stop = drop back to the start of the current track, not paused mid-song (matches DJ Bees,
    // where Play after Stop restarts the track).
    fun stopPlayback() {
        val c = controller ?: return
        c.stop()
        c.seekToDefaultPosition()
    }

    fun backToPlaylists() {
        controller?.run {
            stop()
            clearMediaItems()
        }
        statusMessage = null
    }

    if (queue.isEmpty()) {
        Column(modifier = modifier.fillMaxHeight()) {
            Text(
                text = "Car Audio",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text(
                "Pick a playlist to play over your car's Bluetooth.",
                fontSize = 16.sp,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            PlaylistPickerList(
                playlists = playlists,
                isLoading = isLoadingPlaylists || isStarting,
                onPick = { startCarAudio(it) },
                modifier = Modifier.weight(1f)
            )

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

            BottomActionBar(onBack = onBack)
        }
        return
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Car Audio: $playlistName",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        Text("Now Playing", fontSize = 14.sp, color = Color.Gray)
        Text(
            text = when {
                isBuffering -> "Loading…"
                nowPlaying.title != null -> nowPlaying.title.toString()
                else -> "—"
            },
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = nowPlaying.artist?.toString().orEmpty(),
            fontSize = 16.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconActionButton(IconAction("⏮", "Previous track") { controller?.seekToPreviousMediaItem() })
            IconActionButton(
                IconAction(
                    glyph = if (isPlaying) "⏸" else "▶",
                    description = if (isPlaying) "Pause" else "Play"
                ) { togglePlay() }
            )
            IconActionButton(IconAction("■", "Stop") { stopPlayback() })
            IconActionButton(IconAction("⏭", "Next track") { controller?.seekToNextMediaItem() })
        }
        Text(
            "Your car's steering-wheel and dash controls work too once it's connected over Bluetooth.",
            fontSize = 12.sp,
            color = Color.Gray,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        Text(
            text = "Queue (${queueIndex + 1}/${queue.size})",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            itemsIndexed(queue) { index, item ->
                Text(
                    text = item.mediaMetadata.title?.toString().orEmpty(),
                    fontSize = 16.sp,
                    fontWeight = if (index == queueIndex) FontWeight.Bold else FontWeight.Normal,
                    color = if (index == queueIndex) Color(0xFF64B5F6) else Color.Unspecified,
                    modifier = Modifier
                        .fillMaxWidth()
                        // Tap jumps there (keeping the current play/pause state); long-press
                        // jumps there and plays.
                        .combinedClickable(
                            onClick = { controller?.seekToDefaultPosition(index) },
                            onLongClick = {
                                controller?.run {
                                    seekToDefaultPosition(index)
                                    if (playbackState == Player.STATE_IDLE) prepare()
                                    play()
                                }
                            }
                        )
                        .padding(vertical = 4.dp)
                )
            }
        }

        BottomActionBar(
            onBack = { backToPlaylists() },
            backLabel = "Playlists",
            actions = listOf(IconAction("🏠", "Main menu (keeps playing)") { onBack() }),
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

/**
 * One Car Audio queue entry. This metadata is what the session publishes to the car over
 * Bluetooth. Anything left null here (notably cover art) is filled in by ExoPlayer from the
 * MP3's own ID3 tags. The URI is also stashed in requestMetadata for CarAudioService's
 * onAddMediaItems.
 */
private fun carAudioMediaItem(song: Song, file: File, position: Int, total: Int): MediaItem {
    val uri = file.toUri()
    return MediaItem.Builder()
        .setMediaId(song.id.toString())
        .setUri(uri)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artist.ifBlank { null })
                .setAlbumTitle(song.album)
                .setAlbumArtist(song.albumArtist)
                .setGenre(song.genre)
                .setRecordingYear(song.year)
                // Queue position rather than the album's track number -- it's what the car
                // shows as "track 3 of 20".
                .setTrackNumber(position)
                .setTotalTrackCount(total)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build()
        )
        .build()
}

/** The tap-a-playlist list shared by DJ Bees, Car Audio and The Gig, including its loading/empty states. */
@Composable
private fun PlaylistPickerList(
    playlists: List<Playlist>,
    isLoading: Boolean,
    onPick: (Playlist) -> Unit,
    modifier: Modifier = Modifier
) {
    if (isLoading) {
        Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Text("Loading playlists…", fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp))
            }
        }
        return
    }
    LazyColumn(modifier = modifier) {
        items(playlists, key = { it.id }) { playlist ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(playlist) }
                    .padding(vertical = 4.dp, horizontal = 4.dp)
            ) {
                Column {
                    Text(text = playlist.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (playlist.songCount == 1) "1 song" else "${playlist.songCount} songs",
                        fontSize = 14.sp
                    )
                }
            }
        }
        if (playlists.none { !it.isDynamic }) {
            item {
                Text(
                    "No saved playlists yet — build one in Playlist Maker, or just pick a dynamic list above.",
                    fontSize = 16.sp,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        }
    }
}

/**
 * The Gig: DJ Bees' playlist picker, but for performing yourself instead of listening. Pick a
 * playlist as the set list and it steps through the songs one at a time in Songbook's song view
 * (SongPerformanceView -- chords over lyrics, touch-to-start auto-scroll), with Prev/Next and a
 * set-list overlay to jump around, plus a quick in-place edit (SongQuickEditor) for fixing a
 * song mid-set. The lyrics are laid out like Karaoke's, on a reading line; ▶ plays the song's
 * audio (found like Karaoke's) and the chords and lyrics then follow it the way Karaoke's do.
 * Unlike Karaoke, nothing plays until asked and songs don't advance on their own. The screen is
 * kept awake while a set is up.
 */
@Composable
private fun GigScreen(
    songRepository: SongRepository,
    playlistRepository: PlaylistRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var isLoadingPlaylists by remember { mutableStateOf(true) }
    // Needed to resolve dynamic playlists' membership (same as DJ Bees).
    var allSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    // Off by default -- unlike DJ Bees, a set list's order is usually deliberate.
    var shuffle by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var setName by remember { mutableStateOf<String?>(null) }
    var setList by remember { mutableStateOf<List<Song>>(emptyList()) }
    var setIndex by remember { mutableStateOf(0) }
    var showSetList by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }
    // One-line confirmation under the song ("Saved." / "Shared …"), cleared on moving to another song.
    var editMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Audio for the current song, started with ▶ (same Guitar Backing Tracks rule as Karaoke).
    var guitarTrackSongIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    // True once the current player has finished preparing -- guards pause/resume and the lyrics'
    // position polling against a player that's still in prepareAsync().
    var playerReady by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isLoadingTrack by remember { mutableStateOf(false) }
    // The guitar track is a different recording from the one the word timings were made from.
    var playingGuitarTrack by remember { mutableStateOf(false) }
    var loadJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) {
        val songs = songRepository.getAllSongs("title COLLATE NOCASE")
        allSongs = songs
        playlists = DynamicPlaylists.getAll(context, songs) + playlistRepository.getAllPlaylists()
        isLoadingPlaylists = false
    }

    DisposableEffect(Unit) {
        onDispose { mediaPlayer?.release() }
    }

    fun releasePlayer() {
        loadJob?.cancel()
        loadJob = null
        isLoadingTrack = false
        mediaPlayer?.release()
        mediaPlayer = null
        isPlaying = false
        playerReady = false
        playingGuitarTrack = false
    }

    fun startGig(playlist: Playlist) {
        scope.launch {
            val songs = if (DynamicPlaylists.isDynamic(playlist.id)) {
                DynamicPlaylists.songsFor(playlist.id, context, allSongs)
            } else {
                playlistRepository.getSongsForPlaylist(playlist.id)
            }
            if (songs.isEmpty()) {
                statusMessage = "That playlist has no songs."
                return@launch
            }
            releasePlayer()
            statusMessage = null
            setIndex = 0
            showSetList = false
            guitarTrackSongIds = if (playlist.id == DynamicPlaylists.GUITAR_BACKING_TRACKS_ID) {
                songs.map { it.id }.toSet()
            } else {
                emptySet()
            }
            setName = playlist.name
            setList = if (shuffle) songs.shuffled() else songs
        }
    }

    fun backToPlaylists() {
        releasePlayer()
        setList = emptyList()
        setIndex = 0
        showSetList = false
        setName = null
    }

    if (setList.isEmpty()) {
        Column(modifier = modifier.fillMaxHeight()) {
            Text(
                text = "The Gig",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text("Pick a playlist to perform.", fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))

            PlaylistPickerList(
                playlists = playlists,
                isLoading = isLoadingPlaylists,
                onPick = { startGig(it) },
                modifier = Modifier.weight(1f)
            )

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

            BottomActionBar(onBack = onBack)
        }
        return
    }

    // Don't let the screen time out mid-song while a set is up.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val currentSong = setList[setIndex]
    // Counts as viewing it, same as opening it from Songbook -- keeps Songbook's
    // recently-viewed / never-viewed sorts honest.
    LaunchedEffect(currentSong.id) {
        songRepository.updateLastViewed(currentSong.id)
    }

    // align_lyrics.py's word timings for the current song, tagged with its id so a previous song's
    // timings are never applied to the next one while these load.
    var wordTimings by remember { mutableStateOf<Pair<Int, String?>?>(null) }
    LaunchedEffect(currentSong.id) {
        wordTimings = currentSong.id to songRepository.getWordTimings(currentSong.id)
    }
    // Lets the web Shared page follow along while this song is the shared one.
    ReportSharedPlayback(currentSong.id, mediaPlayer, playerReady, timed = !playingGuitarTrack)

    fun goTo(index: Int) {
        if (index in setList.indices && index != setIndex) {
            releasePlayer()
            setIndex = index
        }
        showSetList = false
        editMessage = null
    }

    // ▶: the first press finds the song's audio (downloading it if need be) and starts it; after
    // that it pauses and resumes. Once the track ends, ▶ plays it again from the top.
    fun togglePlay() {
        mediaPlayer?.let { player ->
            if (!playerReady) return
            if (player.isPlaying) {
                player.pause()
                isPlaying = false
            } else {
                player.start()
                isPlaying = true
            }
            return
        }
        if (isLoadingTrack) return
        val song = currentSong
        editMessage = null
        isLoadingTrack = true
        loadJob = scope.launch {
            val guitarFile = if (song.id in guitarTrackSongIds) findGuitarAudioFile(context, song.title, song.artist) else null
            val file = guitarFile ?: findOrDownloadSongAudio(context, song)
            isLoadingTrack = false
            loadJob = null
            if (file == null) {
                editMessage = "Couldn't find audio for \"${song.title}\"."
                return@launch
            }
            val player = MediaPlayer()
            mediaPlayer = player
            playingGuitarTrack = guitarFile != null
            player.setOnPreparedListener {
                // Guards against a stale callback from a player that's since been superseded.
                if (mediaPlayer === player) {
                    player.start()
                    isPlaying = true
                    playerReady = true
                }
            }
            player.setOnCompletionListener {
                // Keep the finished player, and the lyrics parked at the end; ▶ plays it again.
                if (mediaPlayer === player) isPlaying = false
            }
            try {
                player.setDataSource(file.absolutePath)
                player.prepareAsync()
            } catch (e: Exception) {
                releasePlayer()
                editMessage = "Couldn't play \"${song.title}\": ${e.message}"
            }
        }
    }

    // Swap the edited copy into the set in place so the view shows it immediately, without
    // reloading the playlist (which would lose a shuffled order).
    fun finishEditing(updated: Song?) {
        isEditing = false
        if (updated != null) {
            setList = setList.toMutableList().also { it[setIndex] = updated }
            editMessage = "Saved."
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "${setName.orEmpty()}  •  ${setIndex + 1}/${setList.size}",
            fontSize = 14.sp,
            color = Color.Gray,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 4.dp)
        )

        if (isEditing) {
            SongQuickEditor(
                song = currentSong,
                songRepository = songRepository,
                einsteinRepository = einsteinRepository,
                miniLmEmbedder = miniLmEmbedder,
                onDone = { finishEditing(it) },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            return@Column
        }

        if (showSetList) {
            Text(
                text = "Set List",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            LazyColumn(modifier = Modifier.weight(1f)) {
                itemsIndexed(setList) { index, song ->
                    Text(
                        text = "${index + 1}. ${song.title}",
                        fontSize = 18.sp,
                        fontWeight = if (index == setIndex) FontWeight.Bold else FontWeight.Normal,
                        color = if (index == setIndex) Color(0xFF64B5F6) else Color.Unspecified,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { goTo(index) }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                    )
                    HorizontalDivider()
                }
            }
        } else {
            SongPerformanceView(
                song = currentSong,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                wordTimingsJson = wordTimings?.takeIf { it.first == currentSong.id && !playingGuitarTrack }?.second,
                // Non-null whenever there's a prepared player, paused included, so pausing just
                // holds the lyrics where they are (as in Karaoke).
                audioPositionMs = {
                    mediaPlayer?.takeIf { playerReady }?.let { runCatching { it.currentPosition }.getOrNull() }
                },
                karaokeLayout = true,
                audioDurationMs = {
                    mediaPlayer?.takeIf { playerReady }?.let { runCatching { it.duration }.getOrNull() }
                        ?.takeIf { it > 0 } ?: currentSong.durationMs?.toInt()
                }
            )
            val next = setList.getOrNull(setIndex + 1)
            if (isLoadingTrack || next != null) {
                Text(
                    text = if (isLoadingTrack) "Finding the audio…" else "Next: ${next?.title}",
                    fontSize = 14.sp,
                    color = Color.Gray,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            editMessage?.let {
                Text(text = it, color = Color(0xFF64B5F6), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }

        BottomActionBar(
            onBack = { if (showSetList) showSetList = false else backToPlaylists() },
            modifier = Modifier.padding(top = 8.dp),
            singleLine = true,
            actions = listOf(
                IconAction("⏮", "Previous song", enabled = setIndex > 0) { goTo(setIndex - 1) },
                IconAction(
                    glyph = if (isPlaying) "⏸" else "▶",
                    description = if (isPlaying) "Pause" else "Play the song",
                    enabled = mediaPlayer == null || playerReady,
                    isLoading = isLoadingTrack
                ) { togglePlay() },
                IconAction(
                    glyph = "☰",
                    description = "Set list",
                    containerColor = if (showSetList) Color(0xFF1E88E5) else null
                ) { showSetList = !showSetList },
                IconAction("⏭", "Next song", enabled = setIndex < setList.size - 1) { goTo(setIndex + 1) },
                IconAction("✏", "Edit song", enabled = !showSetList) {
                    releasePlayer()
                    editMessage = null
                    isEditing = true
                },
                IconAction("📤", "Share to web", enabled = !showSetList) {
                    AppSettings.sharedSongId = currentSong.id
                    editMessage = "Shared \"${currentSong.title}\" — open Shared from a browser to view it."
                }
            )
        )
    }
}

/**
 * The song's own audio file: the local mp3 if there is one, otherwise the top YouTube result for
 * its title and artist, downloaded into place (same as DJ Bees). Null if neither works out.
 */
private suspend fun findOrDownloadSongAudio(context: Context, song: Song): File? {
    findAudioFile(context, song.title, song.artist)?.let { return it }
    val destination = audioFileFor(context, song.title, song.artist) ?: return null
    val query = listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(" ")
    val topResult = searchYouTube(query).getOrNull()?.firstOrNull() ?: return null
    return if (downloadYouTubeAudio(topResult.url, destination).isSuccess) destination else null
}

/**
 * Karaoke: The Gig's pick-a-playlist set list, but the phone plays each song's audio (same
 * local-MP3-or-YouTube resolution as DJ Bees, including the Guitar Backing Tracks rule) and the
 * screen shows only the words to sing (KaraokeLyricsView), scrolled in step with the track so the
 * last line reaches the reading line as the song ends. Songs advance on their own; the set stops
 * after the last one rather than wrapping around.
 */
@Composable
private fun KaraokeScreen(
    songRepository: SongRepository,
    playlistRepository: PlaylistRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var isLoadingPlaylists by remember { mutableStateOf(true) }
    // Needed to resolve dynamic playlists' membership (same as DJ Bees).
    var allSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    // Off by default, like The Gig -- a set list's order is usually deliberate.
    var shuffle by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    var setName by remember { mutableStateOf<String?>(null) }
    var setList by remember { mutableStateOf<List<Song>>(emptyList()) }
    // Songs that came in via the Guitar Backing Tracks playlist play their "_guitar" track.
    var guitarTrackSongIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var setIndex by remember { mutableStateOf(0) }
    var showSetList by remember { mutableStateOf(false) }

    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    // True only once the current player has finished preparing -- guards pause/resume and the
    // lyrics' position polling against a player that's still in prepareAsync().
    var playerReady by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var isLoadingTrack by remember { mutableStateOf(false) }
    // Bumped to (re)load the current song, so restarting at an unchanged index still retriggers
    // the playback effect below.
    var playToken by remember { mutableStateOf(0) }
    // Chord written at the reading line, reported by KaraokeLyricsView for the bottom bar's box.
    var currentChord by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val songs = songRepository.getAllSongs("title COLLATE NOCASE")
        allSongs = songs
        playlists = DynamicPlaylists.getAll(context, songs) + playlistRepository.getAllPlaylists()
        isLoadingPlaylists = false
    }

    DisposableEffect(Unit) {
        onDispose { mediaPlayer?.release() }
    }

    fun releasePlayer() {
        mediaPlayer?.release()
        mediaPlayer = null
        isPlaying = false
        playerReady = false
    }

    // Loads and plays exactly setList[setIndex]. Like DJ Bees' effect, it never changes one of its
    // own keys and then keeps going -- the only setIndex changes in here are immediately followed by
    // a return (or happen later in a player callback), so a superseded run can't leak a player.
    LaunchedEffect(setList, setIndex, playToken) {
        if (setList.isEmpty()) return@LaunchedEffect
        val song = setList[setIndex]
        isLoadingTrack = true
        val resolved = (if (song.id in guitarTrackSongIds) findGuitarAudioFile(context, song.title, song.artist) else null)
            ?: findOrDownloadSongAudio(context, song)
        isLoadingTrack = false
        if (resolved == null) {
            if (setIndex < setList.size - 1) {
                statusMessage = "Couldn't find audio for \"${song.title}\" — skipped it."
                setIndex++
            } else {
                statusMessage = "Couldn't find audio for \"${song.title}\"."
            }
            return@LaunchedEffect
        }
        val player = MediaPlayer()
        mediaPlayer = player
        player.setOnPreparedListener {
            // Guards against a stale callback from a player that's since been superseded.
            if (mediaPlayer === player) {
                player.start()
                isPlaying = true
                playerReady = true
            }
        }
        player.setOnCompletionListener {
            if (mediaPlayer !== player) return@setOnCompletionListener
            if (setIndex < setList.size - 1) {
                releasePlayer()
                setIndex++
            } else {
                // Keep the finished player (and the lyrics parked at the end); ⏯ plays it again.
                isPlaying = false
                statusMessage = "That's the set — nice singing!"
            }
        }
        try {
            player.setDataSource(resolved.absolutePath)
            player.prepareAsync()
        } catch (e: Exception) {
            releasePlayer()
            statusMessage = "Couldn't play \"${song.title}\": ${e.message}"
        }
    }

    fun togglePause() {
        val player = mediaPlayer ?: return
        if (!playerReady) return
        if (player.isPlaying) {
            player.pause()
            isPlaying = false
        } else {
            player.start()
            isPlaying = true
        }
    }

    fun goTo(index: Int) {
        showSetList = false
        if (index !in setList.indices) return
        releasePlayer()
        statusMessage = null
        setIndex = index
        playToken++
    }

    fun startKaraoke(playlist: Playlist) {
        scope.launch {
            val songs = if (DynamicPlaylists.isDynamic(playlist.id)) {
                DynamicPlaylists.songsFor(playlist.id, context, allSongs)
            } else {
                playlistRepository.getSongsForPlaylist(playlist.id)
            }
            if (songs.isEmpty()) {
                statusMessage = "That playlist has no songs."
                return@launch
            }
            releasePlayer()
            statusMessage = null
            showSetList = false
            setIndex = 0
            guitarTrackSongIds = if (playlist.id == DynamicPlaylists.GUITAR_BACKING_TRACKS_ID) {
                songs.map { it.id }.toSet()
            } else {
                emptySet()
            }
            setName = playlist.name
            setList = if (shuffle) songs.shuffled() else songs
            playToken++
        }
    }

    fun backToPlaylists() {
        releasePlayer()
        setList = emptyList()
        setIndex = 0
        showSetList = false
        setName = null
        statusMessage = null
    }

    if (setList.isEmpty()) {
        Column(modifier = modifier.fillMaxHeight()) {
            Text(
                text = "Karaoke",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Text("Pick a playlist to sing along to.", fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))

            PlaylistPickerList(
                playlists = playlists,
                isLoading = isLoadingPlaylists,
                onPick = { startKaraoke(it) },
                modifier = Modifier.weight(1f)
            )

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

            BottomActionBar(onBack = onBack)
        }
        return
    }

    // Don't let the screen time out mid-song.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val currentSong = setList[setIndex]
    // Counts as viewing it, same as The Gig.
    LaunchedEffect(currentSong.id) {
        songRepository.updateLastViewed(currentSong.id)
    }
    // align_lyrics.py's word timings for the current song, tagged with its id so a previous song's
    // timings are never applied to the next one while these load.
    var wordTimings by remember { mutableStateOf<Pair<Int, String?>?>(null) }
    LaunchedEffect(currentSong.id) {
        wordTimings = currentSong.id to songRepository.getWordTimings(currentSong.id)
    }
    // Lets the web Shared page follow along while this song is the shared one (timed like the view above).
    ReportSharedPlayback(currentSong.id, mediaPlayer, playerReady, timed = true)

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "${setName.orEmpty()}  •  ${setIndex + 1}/${setList.size}",
            fontSize = 14.sp,
            color = Color.Gray,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = currentSong.title + if (currentSong.artist.isNotBlank()) " — ${currentSong.artist}" else "",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 4.dp)
        )

        if (showSetList) {
            LazyColumn(modifier = Modifier.weight(1f)) {
                itemsIndexed(setList) { index, song ->
                    Text(
                        text = "${index + 1}. ${song.title}",
                        fontSize = 18.sp,
                        fontWeight = if (index == setIndex) FontWeight.Bold else FontWeight.Normal,
                        color = if (index == setIndex) Color(0xFF64B5F6) else Color.Unspecified,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { goTo(index) }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                    )
                    HorizontalDivider()
                }
            }
        } else {
            KaraokeLyricsView(
                song = currentSong,
                wordTimingsJson = wordTimings?.takeIf { it.first == currentSong.id }?.second,
                player = mediaPlayer,
                playerReady = playerReady,
                onChordChange = { currentChord = it },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            val upNext = setList.getOrNull(setIndex + 1)
            Text(
                text = when {
                    isLoadingTrack -> "Finding the audio…"
                    upNext != null -> "Next: ${upNext.title}"
                    else -> "Last song of the set"
                },
                fontSize = 14.sp,
                color = Color.Gray,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        statusMessage?.let {
            Text(text = it, color = Color(0xFF64B5F6), fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
        }

        BottomActionBar(
            onBack = { if (showSetList) showSetList = false else backToPlaylists() },
            modifier = Modifier.padding(top = 8.dp),
            singleLine = true,
            actions = listOf(
                IconAction("⏮", "Previous song", enabled = setIndex > 0) { goTo(setIndex - 1) },
                IconAction(
                    glyph = if (isPlaying) "⏸" else "▶",
                    description = if (isPlaying) "Pause" else "Play",
                    enabled = playerReady,
                    isLoading = isLoadingTrack
                ) { togglePause() },
                IconAction(
                    glyph = "☰",
                    description = "Set list",
                    containerColor = if (showSetList) Color(0xFF1E88E5) else null
                ) { showSetList = !showSetList },
                IconAction("⏭", "Next song", enabled = setIndex < setList.size - 1) { goTo(setIndex + 1) }
            ),
            trailing = { KaraokeChordBox(currentChord) }
        )
    }
}

/**
 * Button-sized square in the bottom bar showing the chord written at the reading line. It's read
 * from the song content, not heard in the audio, so it's exactly as in step as the lyrics are.
 */
@Composable
private fun KaraokeChordBox(chord: String?) {
    val text = chord ?: "–"
    Surface(
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .size(width = 52.dp, height = 44.dp)
            .semantics { contentDescription = "Current chord: $text" }
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = text,
                color = Color(0xFF64B5F6),
                fontWeight = FontWeight.Bold,
                fontSize = when {
                    text.length <= 2 -> 22.sp
                    text.length <= 4 -> 16.sp
                    else -> 12.sp
                },
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** How far down the lyrics viewport the line being sung sits. */
private const val KARAOKE_READING_LINE_FRACTION = 0.35f
private const val KARAOKE_TICK_MS = 40L

/**
 * A chord to show in Karaoke's chord box from [frac] (0..1) of the way through lyric [line]. [col]
 * is the character of the display line it sits on (for timing it to the word there), or null for
 * an intro chord from a bracket-only line, which has no spot of its own.
 */
private data class KaraokeChord(val line: Int, val frac: Float, val name: String, val col: Int? = null)

/** Where stripped-line position [pos] lands once the line is whitespace-collapsed and trimmed for display. */
private fun karaokeDisplayIndex(stripped: CharSequence, pos: Int): Int =
    normalizeWhitespace(stripped.substring(0, pos.coerceIn(0, stripped.length))).trimStart().length

/**
 * [sourceLines] gives, for each display line, the 0-based line of the song content it came from
 * (-1 for a verse-break blank) -- how align_lyrics.py's word timings find their display line.
 */
private class KaraokeLyrics(val lines: List<String>, val chords: List<KaraokeChord>, val sourceLines: List<Int>)

/**
 * Display row [row] (fractional, as fractionalRowAt gives it) as a fractional line of the song
 * content, through [sourceLines] -- what the Shared page needs, since its lines are the content's.
 * A verse-break blank sits between the lines either side of it; past either end it carries on a
 * line per row.
 */
private fun karaokeContentLine(sourceLines: List<Int>, row: Float): Float {
    if (sourceLines.isEmpty()) return row
    fun source(d: Int): Float {
        val c = d.coerceIn(0, sourceLines.size - 1)
        val own = sourceLines[c]
        val base = if (own >= 0) own.toFloat() else {
            val prev = (c downTo 0).firstOrNull { sourceLines[it] >= 0 }?.let { sourceLines[it] }
            val next = (c until sourceLines.size).firstOrNull { sourceLines[it] >= 0 }?.let { sourceLines[it] }
            when {
                prev != null && next != null -> (prev + next) / 2f
                prev != null -> prev + 1f
                next != null -> next - 1f
                else -> c.toFloat()
            }
        }
        return base + (d - c)
    }
    val d = kotlin.math.floor(row).toInt()
    return source(d) + (source(d + 1) - source(d)) * (row - d)
}

private val KARAOKE_BRACKET_REGEX = Regex("""\[([^\]]*)]""")
private val KARAOKE_TOKEN_REGEX = Regex("""\S+""")

/**
 * Song content reduced to just the words to sing: bracketed chords and section labels ("[G]",
 * "[Chorus]") are removed, lines that were nothing but chords are dropped, and runs of blank lines
 * collapse to a single verse break.
 *
 * Alongside, it keeps where each chord sat so the chord box can show the one at the reading line:
 * an inline "[G]" lands at its spot in its own line; a plain chord line ("G    D    Em") lands on
 * the lyric line below it at matching columns; a bracket-only line ("[G] [D]", an intro) is spread
 * over the start of the next lyric line, before that line's own first chord. Mirrored in
 * web/karaoke.html.
 */
private fun karaokeLyrics(content: String): KaraokeLyrics {
    val lines = mutableListOf<String>()
    val sourceLines = mutableListOf<Int>()
    val chords = mutableListOf<KaraokeChord>()
    // Chords from chord-only lines waiting for the lyric line they're played over; the Int is the
    // column for plain chord lines, null for bracket-only ones.
    val pending = mutableListOf<Pair<String, Int?>>()
    content.lines().forEachIndexed { rawIndex, raw ->
        // Strip the brackets, noting where each real chord sat in the stripped text.
        val own = mutableListOf<Pair<String, Int>>()
        val stripped = StringBuilder()
        var last = 0
        KARAOKE_BRACKET_REGEX.findAll(raw).forEach { m ->
            stripped.append(raw, last, m.range.first)
            if (isChord(m.groupValues[1])) own.add(m.groupValues[1].trim() to stripped.length)
            last = m.range.last + 1
        }
        stripped.append(raw, last, raw.length)
        val line = normalizeWhitespace(stripped.toString()).trim()
        val tokens = line.split(' ').filter { it.isNotEmpty() }
        val chordsOnly = tokens.isNotEmpty() && tokens.all { isChord(it) || it == "|" || it == "-" || it == "/" }
        when {
            // Only a genuinely blank line marks a verse break; a stripped chord/label line just vanishes.
            raw.isBlank() -> if (lines.isNotEmpty() && lines.last().isNotEmpty()) {
                lines.add("")
                sourceLines.add(-1)
            }
            line.isEmpty() -> own.forEach { pending.add(it.first to null) }
            chordsOnly -> {
                own.forEach { pending.add(it.first to null) }
                KARAOKE_TOKEN_REGEX.findAll(stripped).forEach { t ->
                    if (isChord(t.value)) pending.add(t.value to t.range.first)
                }
            }
            else -> {
                val index = lines.size
                lines.add(line)
                sourceLines.add(rawIndex)
                val length = stripped.length.coerceAtLeast(1).toFloat()
                val ownEvents = own.map { (name, pos) ->
                    KaraokeChord(index, (pos / length).coerceIn(0f, 0.99f), name, karaokeDisplayIndex(stripped, pos))
                }
                val spreadCount = pending.count { it.second == null }
                val spreadSpan = ownEvents.minOfOrNull { it.frac } ?: 1f
                var k = 0
                val pendingEvents = pending.map { (name, column) ->
                    val frac = if (column != null) column / length else (k++).toFloat() / spreadCount * spreadSpan
                    KaraokeChord(index, frac.coerceIn(0f, 0.99f), name, column?.let { karaokeDisplayIndex(stripped, it) })
                }
                pending.clear()
                // Stable sort: at an equal spot the line's own chord comes last, so it wins.
                chords += (pendingEvents + ownEvents).sortedBy { it.frac }
            }
        }
    }
    while (lines.lastOrNull()?.isEmpty() == true) {
        lines.removeAt(lines.lastIndex)
        sourceLines.removeAt(sourceLines.lastIndex)
    }
    return KaraokeLyrics(lines, chords, sourceLines)
}

/** The chord in effect at [frac] of the way through lyric [line]; before line 0, the song's first chord. */
private fun karaokeChordAt(chords: List<KaraokeChord>, line: Int, frac: Float): String? {
    if (line < 0) return chords.firstOrNull()?.name
    var current: String? = null
    for (c in chords) {
        if (c.line < line || (c.line == line && c.frac <= frac)) current = c.name else break
    }
    return current
}

/** A lyric word's sung time (seconds), and its [start, end) characters in display line [line]. */
private class KaraokeWord(val line: Int, val start: Int, val end: Int, val t: Float, val te: Float)

/** When display line [line] is sung: its first word's start to its last word's end, in seconds. */
private class KaraokeLineSpan(val line: Int, val start: Float, val end: Float)

private class KaraokeTimings(val words: List<KaraokeWord>, val spans: List<KaraokeLineSpan>)

/** Below this share of words actually heard in the audio, timings are too guessy to drive the view. */
private const val KARAOKE_MIN_COVERAGE = 0.4
/** How long the lyrics take to glide from one sung line to the next. */
private const val KARAOKE_GLIDE_S = 0.5f

/**
 * Places align_lyrics.py's word timings ([json], from SongRepository.getWordTimings) onto
 * [lyrics]' display lines: each timed word goes to the display line made from its content line,
 * found by its text in order along that line. Null when there are no usable timings, in which case
 * the view falls back to scrolling by track progress.
 */
private fun karaokeTimings(json: String?, lyrics: KaraokeLyrics): KaraokeTimings? {
    if (json == null) return null
    val root = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return null
    if (root.optDouble("coverage", 0.0) < KARAOKE_MIN_COVERAGE) return null
    val array = root.optJSONArray("words") ?: return null
    val displayLineFor = HashMap<Int, Int>()
    lyrics.sourceLines.forEachIndexed { display, source -> if (source >= 0) displayLineFor[source] = display }
    val searchFrom = HashMap<Int, Int>()
    val words = mutableListOf<KaraokeWord>()
    for (i in 0 until array.length()) {
        val w = array.optJSONObject(i) ?: continue
        if (w.isNull("t")) continue
        val line = displayLineFor[w.optInt("line", -1)] ?: continue
        val text = w.optString("w")
        if (text.isEmpty()) continue
        val at = lyrics.lines[line].indexOf(text, searchFrom[line] ?: 0)
        if (at < 0) continue
        searchFrom[line] = at + text.length
        val t = w.getDouble("t").toFloat()
        val te = w.optDouble("te", t.toDouble()).toFloat()
        words += KaraokeWord(line, at, at + text.length, t, maxOf(t, te))
    }
    if (words.isEmpty()) return null
    // Line starts never go backwards, so the glide between lines always moves forward in time.
    val spans = mutableListOf<KaraokeLineSpan>()
    var lastStart = 0f
    words.groupBy { it.line }.forEach { (line, lineWords) ->
        val start = maxOf(lineWords.first().t, lastStart)
        spans += KaraokeLineSpan(line, start, maxOf(lineWords.last().te, start))
        lastStart = start
    }
    return KaraokeTimings(words, spans)
}

/** Index into [KaraokeTimings.words] of the word being sung at [time]: the last one started, or -1. */
private fun karaokeCurrentWord(timings: KaraokeTimings, time: Float): Int {
    var current = -1
    timings.words.forEachIndexed { i, w -> if (w.t <= time) current = i }
    return current
}

/**
 * Where (y within the lyrics column, from [lineTop]) the reading line should be at [time]: on the
 * line being sung, holding there while it's sung, then gliding to the next line over the last
 * KARAOKE_GLIDE_S before it starts. Before the first sung line it waits on that line; after the
 * last, it stays put.
 */
private fun karaokeTimedY(spans: List<KaraokeLineSpan>, time: Float, lineTop: (Int) -> Float): Float {
    val i = spans.indexOfLast { it.start <= time }
    if (i < 0) return lineTop(spans.first().line)
    val current = spans[i]
    val next = spans.getOrNull(i + 1) ?: return lineTop(current.line)
    val glideStart = maxOf(next.start - KARAOKE_GLIDE_S, current.start)
    if (time <= glideStart || next.start <= glideStart) return lineTop(current.line)
    val f = ((time - glideStart) / (next.start - glideStart)).coerceIn(0f, 1f)
    val eased = f * f * (3 - 2 * f)
    return lineTop(current.line) + (lineTop(next.line) - lineTop(current.line)) * eased
}

/** A chord change at [t] seconds into the track. */
private class KaraokeChordTime(val t: Float, val name: String)

/** Chords change this much before their word, so there's a moment to see the change coming. */
private const val KARAOKE_CHORD_LEAD_S = 0.2f

/**
 * When each chord in [lyrics] is played, from the word timings: a chord starts with the word it
 * sits over (partway through it when it's mid-word, like "satis[G]fied"), and one after a line's
 * last word starts as that word ends. Intro chords from a bracket-only line are spread evenly over
 * the gap before their line is sung. Chords on lines with no timed words are left out.
 */
private fun karaokeChordTimes(lyrics: KaraokeLyrics, timings: KaraokeTimings): List<KaraokeChordTime> {
    val wordsByLine = timings.words.groupBy { it.line }
    val out = mutableListOf<KaraokeChordTime>()
    lyrics.chords.groupBy { it.line }.forEach { (line, chords) ->
        val words = wordsByLine[line] ?: return@forEach
        val lineStart = words.first().t
        val gapStart = minOf(timings.spans.lastOrNull { it.line < line }?.end ?: 0f, lineStart)
        val intro = chords.filter { it.col == null }
        intro.forEachIndexed { k, c -> out += KaraokeChordTime(gapStart + (lineStart - gapStart) * k / intro.size, c.name) }
        chords.forEach { c ->
            val col = c.col ?: return@forEach
            val word = words.firstOrNull { it.end > col }
            val t = when {
                word == null -> words.last().te
                col <= word.start -> word.t
                else -> word.t + (word.te - word.t) * (col - word.start) / (word.end - word.start)
            }
            out += KaraokeChordTime(t, c.name)
        }
    }
    return out.sortedBy { it.t }
}

/** The chord playing at [time]: the last change at or before it (with the lead), else the first one. */
private fun karaokeChordAtTime(times: List<KaraokeChordTime>, time: Float): String? =
    times.lastOrNull { it.t <= time + KARAOKE_CHORD_LEAD_S }?.name ?: times.firstOrNull()?.name

/**
 * The lyrics, big and centered, with their scroll position driven by [player]'s playback position.
 *
 * With word timings ([wordTimingsJson], from align_lyrics.py): the line being sung sits on the
 * reading line (KARAOKE_READING_LINE_FRACTION down the view) and the lyrics glide to each next
 * line as it starts; on that line, words already sung are colored and the current word is marked.
 *
 * Without them: the lyrics are padded so that a fraction f of the way through the track puts the
 * point f of the way through the words on the reading line -- so the first line starts there and
 * the last line arrives there as the song ends.
 *
 * Either way, pausing stops the scroll, and dragging the lyrics nudges them ahead of / behind the
 * track; that offset sticks for the rest of the song. [onChordChange] gets the current chord as
 * it changes: timed to the words when there are timings (karaokeChordTimes), otherwise the chord
 * written at the reading line.
 */
@Composable
private fun KaraokeLyricsView(
    song: Song,
    wordTimingsJson: String?,
    player: MediaPlayer?,
    playerReady: Boolean,
    onChordChange: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    key(song.id) {
        val lyrics = remember(song.content) { karaokeLyrics(song.content) }
        val lines = lyrics.lines
        val timings = remember(lyrics, wordTimingsJson) { karaokeTimings(wordTimingsJson, lyrics) }
        val chordTimes = remember(lyrics, timings) {
            timings?.let { karaokeChordTimes(lyrics, it) }?.takeIf { it.isNotEmpty() }
        }
        val scrollState = rememberScrollState()
        var nudgePx by remember { mutableStateOf(0) }
        // Each lyric line's top and height within the scrolling column, filled in at layout.
        val lineTops = remember(lines) { FloatArray(lines.size) }
        val lineHeights = remember(lines) { IntArray(lines.size) }
        // Bumped when a line's measured position changes, so the chord is recomputed after layout
        // and not just on scroll.
        var layoutVersion by remember { mutableStateOf(0) }
        // Index into timings.words of the word being sung, or -1.
        var currentWord by remember { mutableStateOf(-1) }
        // Set from inside BoxWithConstraints below, where the viewport height is known.
        var readingLinePx by remember { mutableStateOf(0f) }

        // With timed chords, show the first one until playback starts moving it.
        LaunchedEffect(chordTimes) {
            chordTimes?.let { onChordChange(it.first().name) }
        }

        LaunchedEffect(player, playerReady, timings) {
            if (player == null || !playerReady) return@LaunchedEffect
            var shownChord: String? = null
            while (true) {
                // runCatching: the player can be released between ticks (skip/back) before this
                // effect is cancelled, and a released MediaPlayer throws on every call.
                val (positionMs, playerDurationMs) = runCatching { player.currentPosition to player.duration }
                    .getOrNull() ?: break
                val expected: Int? = if (timings != null) {
                    val time = positionMs / 1000f
                    currentWord = karaokeCurrentWord(timings, time)
                    if (chordTimes != null) {
                        val chord = karaokeChordAtTime(chordTimes, time)
                        if (chord != shownChord) {
                            shownChord = chord
                            onChordChange(chord)
                        }
                    }
                    if (readingLinePx > 0f && lineHeights.any { it > 0 }) {
                        (karaokeTimedY(timings.spans, time) { lineTops[it] } - readingLinePx).roundToInt()
                    } else null
                } else {
                    val durationMs = if (playerDurationMs > 0) playerDurationMs.toLong() else (song.durationMs ?: 0L)
                    if (durationMs > 0) {
                        val progress = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                        (scrollState.maxValue * progress).roundToInt()
                    } else null
                }
                if (expected != null) {
                    if (scrollState.isScrollInProgress) {
                        // The singer is dragging (or flinging) -- remember where they put it.
                        nudgePx = scrollState.value - expected
                    } else {
                        val target = (expected + nudgePx).coerceIn(0, scrollState.maxValue)
                        if (target != scrollState.value) scrollState.scrollTo(target)
                    }
                }
                delay(KARAOKE_TICK_MS)
            }
        }

        BoxWithConstraints(modifier = modifier) {
            val viewportHeight = maxHeight
            val readingLine = viewportHeight * KARAOKE_READING_LINE_FRACTION
            val readingLinePxHere = with(LocalDensity.current) { readingLine.toPx() }
            SideEffect { readingLinePx = readingLinePxHere }
            // Lets the web Shared page mirror this screen's scrolling while this song is the shared one.
            ReportSharedView(
                songId = song.id,
                anchor = {
                    fractionalRowAt(lineTops, scrollState.value + readingLinePxHere)
                        ?.let { karaokeContentLine(lyrics.sourceLines, it) }
                },
                timedFollowing = { player != null && playerReady && timings != null }
            )

            // Untimed: whatever sits on the reading line decides the chord -- so it follows a nudge too.
            LaunchedEffect(lyrics, readingLinePxHere, chordTimes) {
                if (chordTimes != null) return@LaunchedEffect
                snapshotFlow { scrollState.value to layoutVersion }
                    .map { (scroll, _) ->
                        val y = scroll + readingLinePxHere + 1f
                        var line = -1
                        for (i in lines.indices) if (lineTops[i] <= y) line = i else break
                        val frac = if (line >= 0 && lineHeights[line] > 0) {
                            ((y - lineTops[line]) / lineHeights[line]).coerceIn(0f, 1f)
                        } else 0f
                        karaokeChordAt(lyrics.chords, line, frac)
                    }
                    .distinctUntilChanged()
                    .collect { onChordChange(it) }
            }

            // Faint band marking the reading line, behind the words.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = readingLine - 6.dp)
                    .height(48.dp)
                    .background(Color(0xFF64B5F6).copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            )
            val currentLine = timings?.words?.getOrNull(currentWord)?.line ?: -1
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 8.dp)
            ) {
                // Top + bottom padding add up to exactly one viewport, so the scroll range equals
                // the lyrics' own height and progress maps straight onto it.
                Spacer(modifier = Modifier.height(readingLine))
                if (lines.isEmpty()) {
                    Text(
                        "No lyrics for this song — just enjoy it.",
                        fontSize = 20.sp,
                        color = Color.Gray,
                        textAlign = TextAlign.Center
                    )
                }
                lines.forEachIndexed { index, line ->
                    val text = if (timings != null && index == currentLine) {
                        karaokeSungLine(line, timings, currentWord)
                    } else {
                        AnnotatedString(line.ifEmpty { " " })
                    }
                    Text(
                        text = text,
                        fontSize = 26.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                val top = coords.positionInParent().y
                                val height = coords.size.height
                                if (lineTops[index] != top || lineHeights[index] != height) {
                                    lineTops[index] = top
                                    lineHeights[index] = height
                                    layoutVersion++
                                }
                            }
                    )
                }
                Spacer(modifier = Modifier.height(viewportHeight - readingLine))
            }
        }
    }
}

/**
 * The line being sung, with the words already sung on it colored and the current word
 * ([currentWord], an index into timings.words) also shaded behind -- color and background only,
 * so the centered line never reflows as the highlight moves.
 */
private fun karaokeSungLine(line: String, timings: KaraokeTimings, currentWord: Int): AnnotatedString {
    val sung = Color(0xFF64B5F6)
    val currentLine = timings.words[currentWord].line
    return buildAnnotatedString {
        append(line)
        timings.words.forEachIndexed { i, w ->
            if (w.line != currentLine || i > currentWord) return@forEachIndexed
            val style = if (i == currentWord) {
                SpanStyle(color = sung, background = sung.copy(alpha = 0.22f))
            } else {
                SpanStyle(color = sung)
            }
            addStyle(style, w.start, w.end)
        }
    }
}

private const val TONE_SAMPLE_RATE_HZ = 44100

/**
 * Drives a single AudioTrack with a continuously-generated sine wave. Runs its own write
 * loop on a background thread (AudioTrack.write blocks until the device has room) so the
 * Compose side just calls start()/setFrequency()/stop(); frequency changes take effect on
 * the next ~1024-sample chunk without restarting the track, which is what lets the FHz
 * sequence player glide from one queued frequency to the next with no click or gap.
 */
private class ToneOscillator {
    @Volatile private var frequencyHz = 440.0
    @Volatile private var running = false
    private var thread: Thread? = null

    fun setFrequency(hz: Double) {
        frequencyHz = hz
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread {
            val minBufferSize = AudioTrack.getMinBufferSize(
                TONE_SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(TONE_SAMPLE_RATE_HZ)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                maxOf(minBufferSize, TONE_SAMPLE_RATE_HZ / 10),
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            track.play()
            var phase = 0.0
            val chunk = ShortArray(1024)
            val twoPi = 2.0 * Math.PI
            while (running) {
                val phaseIncrement = twoPi * frequencyHz / TONE_SAMPLE_RATE_HZ
                for (i in chunk.indices) {
                    chunk[i] = (sin(phase) * Short.MAX_VALUE * 0.5).toInt().toShort()
                    phase += phaseIncrement
                    if (phase > twoPi) phase -= twoPi
                }
                track.write(chunk, 0, chunk.size)
            }
            track.stop()
            track.release()
        }.apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }
}

/** Renders e.g. 417.0 as "417" but 417.5 as "417.5", for compact saved/queued tone labels. */
private fun formatHz(hz: Double): String =
    if (hz == hz.toLong().toDouble()) hz.toLong().toString() else hz.toString()

/**
 * FHz plays a single sine-wave tone through the phone speaker at any frequency (fractional
 * Hz allowed) for by-ear frequency testing. "Test a frequency" plays one tone on demand,
 * live-updating if you edit the number while it's playing. "Saved tones" lets a tried
 * frequency be kept with a free-text comment (e.g. "relaxing", "claims to be healing") and
 * picked back out of the list on a later visit.
 */
@Composable
private fun FrequencyScreen(
    savedFrequencyRepository: SavedFrequencyRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val oscillator = remember { ToneOscillator() }
    DisposableEffect(Unit) { onDispose { oscillator.stop() } }
    val coroutineScope = rememberCoroutineScope()

    var manualFrequencyText by rememberSaveable { mutableStateOf("440") }
    var isManualPlaying by remember { mutableStateOf(false) }

    var savedFrequencies by remember { mutableStateOf<List<SavedFrequency>>(emptyList()) }
    var isSavingComment by remember { mutableStateOf(false) }
    var saveCommentText by rememberSaveable { mutableStateOf("") }

    fun refreshSavedFrequencies() {
        coroutineScope.launch { savedFrequencies = savedFrequencyRepository.getAll() }
    }

    LaunchedEffect(Unit) { refreshSavedFrequencies() }

    // Live-updates the manual test tone as the frequency field is edited while playing,
    // instead of requiring a stop/replay to hear the new value.
    LaunchedEffect(manualFrequencyText, isManualPlaying) {
        if (isManualPlaying) {
            manualFrequencyText.toDoubleOrNull()?.takeIf { it > 0 }?.let { oscillator.setFrequency(it) }
        }
    }

    fun toggleManualPlay() {
        val freq = manualFrequencyText.toDoubleOrNull()
        if (isManualPlaying) {
            isManualPlaying = false
            oscillator.stop()
        } else if (freq != null && freq > 0) {
            oscillator.setFrequency(freq)
            oscillator.start()
            isManualPlaying = true
        }
    }

    fun saveCurrentFrequency() {
        val freq = manualFrequencyText.toDoubleOrNull()
        if (freq == null || freq <= 0) return
        val comment = saveCommentText.trim()
        coroutineScope.launch {
            savedFrequencyRepository.save(freq, comment)
            refreshSavedFrequencies()
        }
        saveCommentText = ""
        isSavingComment = false
    }

    fun deleteSavedFrequency(id: Int) {
        coroutineScope.launch {
            savedFrequencyRepository.delete(id)
            refreshSavedFrequencies()
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "FHz",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            Text("Test a frequency", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 16.dp)) {
                OutlinedTextField(
                    value = manualFrequencyText,
                    onValueChange = { manualFrequencyText = it },
                    label = { Text("Hz") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.width(140.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Button(onClick = { toggleManualPlay() }) {
                    Text(if (isManualPlaying) "Stop" else "Play")
                }
                Spacer(modifier = Modifier.width(12.dp))
                OutlinedButton(
                    onClick = { isSavingComment = true },
                    enabled = manualFrequencyText.toDoubleOrNull()?.let { it > 0 } == true
                ) {
                    Text("Save")
                }
            }

            if (isSavingComment) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 16.dp)) {
                    OutlinedTextField(
                        value = saveCommentText,
                        onValueChange = { saveCommentText = it },
                        label = { Text("Comment, e.g. relaxing") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { saveCurrentFrequency() }),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Button(onClick = { saveCurrentFrequency() }) { Text("Save") }
                    Spacer(modifier = Modifier.width(4.dp))
                    TextButton(onClick = { isSavingComment = false; saveCommentText = "" }) { Text("Cancel") }
                }
            }

            if (savedFrequencies.isNotEmpty()) {
                Text("Saved tones", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
                savedFrequencies.forEach { saved ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isManualPlaying) {
                                manualFrequencyText = formatHz(saved.frequencyHz)
                            }
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = if (saved.comment.isBlank()) {
                                "${formatHz(saved.frequencyHz)} Hz"
                            } else {
                                "${formatHz(saved.frequencyHz)} Hz — ${saved.comment}"
                            },
                            fontSize = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "✕",
                            fontSize = 16.sp,
                            modifier = Modifier
                                .clickable { deleteSavedFrequency(saved.id) }
                                .padding(8.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        BottomActionBar(onBack = {
            oscillator.stop()
            isManualPlaying = false
            onBack()
        })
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
    val context = LocalContext.current
    var playlists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    // Kept alongside playlists so expanding a dynamic playlist below doesn't need its own query.
    var allSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var hasLoaded by remember { mutableStateOf(false) }
    var isCreatingNew by remember { mutableStateOf(false) }
    var editingPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var expandedDynamicId by remember { mutableStateOf<Int?>(null) }
    var showExplore by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var isRebuildingIndex by remember { mutableStateOf(false) }
    var rebuildProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var rebuildStatusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        val songs = songRepository.getAllSongs("title COLLATE NOCASE")
        allSongs = songs
        playlists = DynamicPlaylists.getAll(context, songs) + playlistRepository.getAllPlaylists()
        hasLoaded = true
    }

    LaunchedEffect(Unit) { refresh() }

    // Re-embeds every song into song_vectors, one at a time -- mainly for songs saved before
    // Write A Song/Search YouTube started writing embeddings on save (see SongRepository.upsertSong callers),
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
                        miniLmEmbedder().embedSong(
                            song.title, song.artist, song.songKey, song.capo, song.content,
                            song.genre, song.album, song.year, song.composer,
                            song.albumArtist, song.durationMs
                        )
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

    if (showExplore) {
        EinsteinExploreScreen(
            songRepository = songRepository,
            einsteinRepository = einsteinRepository,
            playlistRepository = playlistRepository,
            miniLmEmbedder = miniLmEmbedder,
            onBack = { showExplore = false },
            modifier = modifier
        )
        return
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
            text = "Playlist Maker",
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
                        .clickable {
                            if (playlist.isDynamic) {
                                expandedDynamicId = if (expandedDynamicId == playlist.id) null else playlist.id
                            } else {
                                editingPlaylist = playlist
                            }
                        }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = playlist.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (playlist.songCount == 1) "1 song" else "${playlist.songCount} songs",
                            fontSize = 14.sp
                        )
                    }
                    if (playlist.isDynamic) {
                        // Auto-built from the library (naming convention / detected tempo) --
                        // there's no fixed membership to edit or delete, only to view.
                        Text(
                            text = if (expandedDynamicId == playlist.id) "▾ Dynamic" else "▸ Dynamic",
                            fontSize = 13.sp,
                            color = Color(0xFF64B5F6)
                        )
                    } else {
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
                }
                if (playlist.isDynamic && expandedDynamicId == playlist.id) {
                    val songs = DynamicPlaylists.songsFor(playlist.id, context, allSongs)
                    Column(modifier = Modifier.padding(start = 12.dp, bottom = 4.dp)) {
                        if (songs.isEmpty()) {
                            Text(text = "No songs match yet.", fontSize = 14.sp, color = Color.Gray)
                        }
                        songs.forEach { song ->
                            Text(text = song.title, fontSize = 15.sp, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
                HorizontalDivider()
            }
            if (hasLoaded && playlists.none { !it.isDynamic }) {
                item {
                    Text(
                        text = "No saved playlists yet — create one below.",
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
                IconAction(glyph = "🔎", description = "Explore songs") { showExplore = true },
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

private const val EXPLORE_RESULT_LIMIT = 100

/**
 * Einstein's metadata-aware search bench. A free-form prompt (optional) is embedded on-device
 * and used to rank songs by meaning; the collapsible filter panel constrains which songs are
 * eligible (genre / key / year / length / rank), the same constraints whether or not there's
 * a prompt. Beyond text search it can also answer questions *about a group* of songs, purely
 * with vector math (no Claude): pick some songs, then "More like selected" (their combined
 * vibe), "Rank by fit" (which of them least belong), and a coherence % for how tight the set
 * is. Whatever's selected can be saved straight to a playlist.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EinsteinExploreScreen(
    songRepository: SongRepository,
    einsteinRepository: EinsteinRepository,
    playlistRepository: PlaylistRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var prompt by remember { mutableStateOf("") }
    var showFilters by remember { mutableStateOf(false) }
    var allGenres by remember { mutableStateOf<List<String>>(emptyList()) }
    var allKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedGenres by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var yearMinText by remember { mutableStateOf("") }
    var yearMaxText by remember { mutableStateOf("") }
    var minutesMinText by remember { mutableStateOf("") }
    var minutesMaxText by remember { mutableStateOf("") }
    var rankMinText by remember { mutableStateOf("") }
    var rankMaxText by remember { mutableStateOf("") }

    var results by remember { mutableStateOf<List<SongMatch>>(emptyList()) }
    var selected by remember { mutableStateOf<Map<Int, Song>>(emptyMap()) }
    var showingFitRanking by remember { mutableStateOf(false) }
    var coherence by remember { mutableStateOf<Float?>(null) }
    var playlistName by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        allGenres = songRepository.getDistinctGenres()
        allKeys = songRepository.getDistinctKeys()
    }

    fun buildFilter() = SongFilter(
        genres = selectedGenres,
        keys = selectedKeys,
        yearMin = yearMinText.toIntOrNull(),
        yearMax = yearMaxText.toIntOrNull(),
        durationMinMs = minutesMinText.toDoubleOrNull()?.let { (it * 60_000).toLong() },
        durationMaxMs = minutesMaxText.toDoubleOrNull()?.let { (it * 60_000).toLong() },
        rankMin = rankMinText.toIntOrNull(),
        rankMax = rankMaxText.toIntOrNull()
    )

    fun toggle(song: Song) {
        selected = if (selected.containsKey(song.id)) selected - song.id else selected + (song.id to song)
    }

    fun runSearch() {
        isSearching = true
        statusMessage = null
        showingFitRanking = false
        coherence = null
        scope.launch {
            try {
                val filter = buildFilter()
                val query = prompt.trim()
                results = if (query.isEmpty()) {
                    einsteinRepository.searchFiltered(null, filter, EXPLORE_RESULT_LIMIT)
                } else {
                    val embedding = withContext(Dispatchers.Default) { miniLmEmbedder().embed(query) }
                    einsteinRepository.searchFiltered(embedding, filter, EXPLORE_RESULT_LIMIT)
                }
                if (results.isEmpty()) statusMessage = "No songs match those filters."
            } catch (e: Exception) {
                statusMessage = "Search failed: ${e.message}"
            } finally {
                isSearching = false
            }
        }
    }

    fun moreLikeThese(seedIds: Collection<Int>) {
        if (seedIds.isEmpty()) return
        isSearching = true
        statusMessage = null
        showingFitRanking = false
        coherence = null
        scope.launch {
            try {
                results = einsteinRepository.moreLikeThese(seedIds, buildFilter(), EXPLORE_RESULT_LIMIT)
                if (results.isEmpty()) {
                    statusMessage = "Nothing similar found — are these songs embedded? Try Rebuild search index."
                }
            } catch (e: Exception) {
                statusMessage = "Search failed: ${e.message}"
            } finally {
                isSearching = false
            }
        }
    }

    fun rankByFit() {
        val ids = selected.keys.toList()
        if (ids.size < 2) return
        isSearching = true
        statusMessage = null
        scope.launch {
            try {
                results = einsteinRepository.rankByFit(ids)
                coherence = einsteinRepository.coherence(ids)
                showingFitRanking = true
                if (results.isEmpty()) statusMessage = "None of the selected songs are embedded yet."
            } catch (e: Exception) {
                statusMessage = "Couldn't rank: ${e.message}"
            } finally {
                isSearching = false
            }
        }
    }

    fun save() {
        val trimmed = playlistName.trim()
        if (trimmed.isBlank() || selected.isEmpty() || isSaving) return
        isSaving = true
        statusMessage = null
        scope.launch {
            try {
                playlistRepository.createPlaylist(trimmed, selected.keys.toList())
                statusMessage = "Saved playlist \"$trimmed\" (${selected.size} songs)."
                playlistName = ""
            } catch (e: Exception) {
                statusMessage = "Save failed: ${e.message}"
            } finally {
                isSaving = false
            }
        }
    }

    fun clearFilters() {
        selectedGenres = emptySet()
        selectedKeys = emptySet()
        yearMinText = ""
        yearMaxText = ""
        minutesMinText = ""
        minutesMaxText = ""
        rankMinText = ""
        rankMaxText = ""
    }

    val filterCount = selectedGenres.size + selectedKeys.size +
        listOf(yearMinText, yearMaxText, minutesMinText, minutesMaxText, rankMinText, rankMaxText).count { it.isNotBlank() }
    val visibleResults = if (showingFitRanking) results else results.filter { !selected.containsKey(it.song.id) }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Playlist Maker — Explore",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        OutlinedTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = { Text("Describe the songs — theme, mood, lyric… (optional)") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (!isSearching) runSearch() }),
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
        )
        Text(
            text = (if (showFilters) "▾ Filters" else "▸ Filters") + if (filterCount > 0) "  ($filterCount)" else "",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF64B5F6),
            modifier = Modifier
                .clickable { showFilters = !showFilters }
                .padding(vertical = 6.dp)
        )

        if (showFilters) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 8.dp)
            ) {
                if (allGenres.isNotEmpty()) {
                    Text("Genre", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        allGenres.forEach { genre ->
                            FilterChip(
                                selected = genre in selectedGenres,
                                onClick = {
                                    selectedGenres =
                                        if (genre in selectedGenres) selectedGenres - genre else selectedGenres + genre
                                },
                                label = { Text(genre, fontSize = 13.sp) }
                            )
                        }
                    }
                }
                if (allKeys.isNotEmpty()) {
                    Text("Key", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        allKeys.forEach { key ->
                            FilterChip(
                                selected = key in selectedKeys,
                                onClick = {
                                    selectedKeys =
                                        if (key in selectedKeys) selectedKeys - key else selectedKeys + key
                                },
                                label = { Text(key, fontSize = 13.sp) }
                            )
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    OutlinedTextField(
                        value = yearMinText,
                        onValueChange = { yearMinText = it.filter(Char::isDigit) },
                        label = { Text("Year from") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    OutlinedTextField(
                        value = yearMaxText,
                        onValueChange = { yearMaxText = it.filter(Char::isDigit) },
                        label = { Text("Year to") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    OutlinedTextField(
                        value = minutesMinText,
                        onValueChange = { minutesMinText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Min length (min)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    OutlinedTextField(
                        value = minutesMaxText,
                        onValueChange = { minutesMaxText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Max length (min)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                // Rank range, both ends inclusive (e.g. 1 to 3); unranked songs are left out once either is set.
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    OutlinedTextField(
                        value = rankMinText,
                        onValueChange = { rankMinText = it.filter(Char::isDigit) },
                        label = { Text("Rank from (1–10)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    OutlinedTextField(
                        value = rankMaxText,
                        onValueChange = { rankMaxText = it.filter(Char::isDigit) },
                        label = { Text("Rank to (1–10)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (filterCount > 0) {
                    Text(
                        text = "Clear filters",
                        fontSize = 13.sp,
                        color = Color(0xFF64B5F6),
                        modifier = Modifier.clickable { clearFilters() }.padding(top = 8.dp)
                    )
                }
            }
        }

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(vertical = 4.dp))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
        ) {
            Text(
                text = "Selected (${selected.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            coherence?.let {
                Text(text = "Coherence ${(it * 100).toInt()}%", fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
            }
            if (visibleResults.any { !selected.containsKey(it.song.id) }) {
                Text(
                    text = "Select all",
                    fontSize = 13.sp,
                    color = Color(0xFF64B5F6),
                    modifier = Modifier.clickable {
                        selected = selected + visibleResults.associate { it.song.id to it.song }
                    }
                )
            }
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            if (!showingFitRanking && selected.isNotEmpty()) {
                items(selected.values.sortedBy { it.title.lowercase() }, key = { "sel-${it.id}" }) { song ->
                    ExploreSongRow(
                        song = song,
                        checked = true,
                        trailing = null,
                        onToggle = { toggle(song) },
                        onMoreLikeThis = { moreLikeThese(listOf(song.id)) }
                    )
                }
                item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
            }
            items(visibleResults, key = { "res-${it.song.id}" }) { match ->
                ExploreSongRow(
                    song = match.song,
                    checked = selected.containsKey(match.song.id),
                    trailing = if (showingFitRanking) "fit ${((1f - match.distance) * 100).toInt()}%" else null,
                    onToggle = { toggle(match.song) },
                    onMoreLikeThis = { moreLikeThese(listOf(match.song.id)) }
                )
            }
            if (visibleResults.isEmpty() && selected.isEmpty() && !isSearching) {
                item { Text("----------------", fontSize = 21.sp) }
            }
        }

        OutlinedTextField(
            value = playlistName,
            onValueChange = { playlistName = it },
            label = { Text("Playlist name (to save the selected songs)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        )

        BottomActionBar(
            onBack = onBack,
            modifier = Modifier.padding(top = 4.dp),
            actions = listOf(
                IconAction(
                    glyph = "🔍",
                    description = "Search",
                    enabled = !isSearching,
                    isLoading = isSearching
                ) { runSearch() },
                IconAction(
                    glyph = "✨",
                    description = "More like selected songs",
                    enabled = selected.isNotEmpty() && !isSearching
                ) { moreLikeThese(selected.keys.toList()) },
                IconAction(
                    glyph = "🎯",
                    description = "Rank selected songs by fit",
                    enabled = selected.size >= 2 && !isSearching
                ) { rankByFit() },
                IconAction(
                    glyph = "💾",
                    description = "Save selected as playlist",
                    enabled = selected.isNotEmpty() && playlistName.isNotBlank() && !isSaving,
                    isLoading = isSaving
                ) { save() }
            )
        )
    }
}

@Composable
private fun ExploreSongRow(
    song: Song,
    checked: Boolean,
    trailing: String?,
    onToggle: () -> Unit,
    onMoreLikeThis: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 4.dp, horizontal = 4.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
            Text(text = song.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                text = listOfNotNull(
                    song.artist.takeIf { it.isNotBlank() },
                    song.genre?.takeIf { it.isNotBlank() },
                    song.year?.takeIf { it > 0 }?.toString()
                ).joinToString("  •  "),
                fontSize = 13.sp
            )
        }
        trailing?.let {
            Text(text = it, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
        }
        Surface(
            onClick = onMoreLikeThis,
            shape = RoundedCornerShape(8.dp),
            tonalElevation = 2.dp,
            modifier = Modifier
                .size(width = 44.dp, height = 40.dp)
                .semantics { contentDescription = "More songs like ${song.title}" }
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "≈", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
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
 * YouTube search now lives here rather than in DJ Bees (which became the DJ) -- this screen
 * is the only place that needs a found video: it searches, then lets you fill in/edit the
 * title, artist, capo and lyrics before saving the video's audio + those details as a song.
 *
 * With [replaceAudioFor] (Write A Song's "Find a better mp3"), it searches for that song straight
 * away and a picked video replaces the song's mp3 instead of making a new song (ReplaceAudioPanel);
 * [onAudioReplaced] then gets a line for the editor's status.
 */
@Composable
private fun RockyokieScreen(
    songRepository: SongRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    replaceAudioFor: Song? = null,
    onAudioReplaced: (message: String) -> Unit = {}
) {
    var query by remember {
        mutableStateOf(replaceAudioFor?.let { listOf(it.title, it.artist).filter(String::isNotBlank).joinToString(" ") } ?: "")
    }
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

    // Finding a better mp3: search for the song right away.
    LaunchedEffect(Unit) {
        if (replaceAudioFor != null && query.isNotBlank()) runSearch()
    }

    val youTubeResult = selectedResult
    if (youTubeResult != null && replaceAudioFor != null) {
        ReplaceAudioPanel(
            song = replaceAudioFor,
            result = youTubeResult,
            songRepository = songRepository,
            onBack = { selectedResult = null },
            onReplaced = onAudioReplaced,
            modifier = modifier
        )
        return
    }
    if (youTubeResult == null) {
        Column(modifier = modifier.fillMaxHeight()) {
            Text(
                text = if (replaceAudioFor != null) "Find a better mp3" else "Search YouTube",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = if (replaceAudioFor != null) 0.dp else 8.dp)
            )
            if (replaceAudioFor != null) {
                CurrentMp3Line(replaceAudioFor, modifier = Modifier.padding(bottom = 8.dp))
            }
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
    // Set by the first save: later saves update (and rename) this song instead of adding another.
    var savedSong by remember(youTubeResult) { mutableStateOf<Song?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var isFetchingLyrics by remember { mutableStateOf(false) }
    var showChordFinder by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun fetchLyricsFromLrclib() {
        if (title.isBlank()) {
            statusMessage = "Enter a title first."
            return
        }
        isFetchingLyrics = true
        statusMessage = null
        scope.launch {
            fetchLyrics(title, artist)
                .onSuccess { content = it; statusMessage = "Lyrics from LRCLIB. Use 🎸 Find chords to add chords." }
                .onFailure { statusMessage = it.message ?: "Lyrics lookup failed" }
            isFetchingLyrics = false
        }
    }

    if (showChordFinder) {
        ChordFinderDialog(
            title = title,
            artist = artist,
            onDismiss = { showChordFinder = false },
            onImport = { sheet, site ->
                content = sheet
                statusMessage = "Chords from $site. Check them, then save."
                showChordFinder = false
            }
        )
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(
            text = "Search YouTube",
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
                    description = if (content.isBlank()) "Get lyrics (LRCLIB)" else "Get lyrics: clear the editor first",
                    enabled = !isFetchingLyrics && content.isBlank(),
                    isLoading = isFetchingLyrics
                ) { fetchLyricsFromLrclib() }
            )
            add(
                IconAction(
                    glyph = "🎸",
                    description = "Find chords on chord sites",
                    enabled = title.isNotBlank()
                ) { showChordFinder = true }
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
                        savedSong?.let { previous ->
                            // Already saved (and downloaded): update the row and rename its files.
                            try {
                                val (_, fileRenameFailures) = saveSongWithEmbedding(
                                    context = context,
                                    songRepository = songRepository,
                                    einsteinRepository = einsteinRepository,
                                    miniLmEmbedder = miniLmEmbedder,
                                    original = previous,
                                    title = title,
                                    artist = artist,
                                    capo = capo,
                                    content = content,
                                    rank = previous.rank
                                )
                                savedSong = previous.copy(title = title, artist = artist, capo = capo, content = content)
                                statusMessage = if (fileRenameFailures.isEmpty()) "Saved."
                                else "Saved, but couldn't rename: ${fileRenameFailures.joinToString()}"
                            } catch (e: Exception) {
                                statusMessage = "Save failed: ${e.message}"
                            }
                            isSaving = false
                            return@launch
                        }
                        val audioFile = audioFileFor(context, title, artist)
                        if (audioFile == null) {
                            statusMessage = "Save failed: couldn't resolve a file name for this title"
                            isSaving = false
                            return@launch
                        }
                        downloadYouTubeAudio(youTubeResult.url, audioFile)
                            .onSuccess {
                                try {
                                    val songId = songRepository.upsertSong(
                                        songId = null,
                                        title = title,
                                        artist = artist,
                                        capo = capo,
                                        content = content
                                    )
                                    // An existing song keeps its lyrics when none were typed
                                    val saved = songRepository.getById(songId)
                                        ?: Song(id = songId, title = title, artist = artist, content = content, capo = capo)
                                    val embedding = withContext(Dispatchers.Default) {
                                        miniLmEmbedder().embedSong(
                                            title, artist, songKey = null, capo = saved.capo, content = saved.content
                                        )
                                    }
                                    einsteinRepository.upsertEmbedding(songId, embedding)
                                    savedSong = saved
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

/** "For <title> · current mp3 3:41" (or "no mp3 yet"), under Find a better mp3's heading. */
@Composable
private fun CurrentMp3Line(song: Song, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var current by remember(song.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id) {
        current = withContext(Dispatchers.IO) {
            val file = findAudioFile(context, song.title, song.artist)
            when {
                file == null -> "no mp3 yet"
                else -> audioFileDurationSeconds(file)?.let { "current mp3 ${formatDuration(it)}" } ?: "current mp3"
            }
        }
    }
    Text(
        text = "For \"${song.title}\"" + (current?.let { " · $it" } ?: ""),
        fontSize = 14.sp,
        color = Color.Gray,
        modifier = modifier
    )
}

/**
 * Find a better mp3, once a video is picked: watch it on YouTube to check it's the version the
 * lyrics follow, then use it as [song]'s mp3 (replaceSongAudio, which also queues the lyrics to
 * re-sync to the new recording).
 */
@Composable
private fun ReplaceAudioPanel(
    song: Song,
    result: YouTubeSearchResult,
    songRepository: SongRepository,
    onBack: () -> Unit,
    onReplaced: (message: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isDownloading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    fun replace() {
        isDownloading = true
        statusMessage = null
        scope.launch {
            replaceSongAudio(context, songRepository, song, result.url)
                .onSuccess {
                    isDownloading = false
                    onReplaced(
                        "Replaced the mp3 with \"${result.title.ifBlank { result.url }}\". " +
                            if (LyricSyncJobs.isSupported) "Re-syncing the lyrics to it." else "Run align_lyrics.py to re-sync the lyrics."
                    )
                }
                .onFailure {
                    isDownloading = false
                    statusMessage = "Download failed: ${it.message}"
                }
        }
    }

    Column(modifier = modifier.fillMaxHeight()) {
        Text(text = "Find a better mp3", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        CurrentMp3Line(song, modifier = Modifier.padding(bottom = 16.dp))
        Text(text = result.title.ifBlank { result.url }, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        if (result.uploaderName.isNotBlank()) {
            Text(
                text = "${result.uploaderName}  •  ${formatDuration(result.durationSeconds)}  •  " +
                    formatViewCount(result.viewCount),
                fontSize = 14.sp
            )
        }
        Text(
            text = "Watch it first to check it's the version your lyrics follow. Using it replaces the " +
                "song's current mp3 and re-syncs the lyrics to it.",
            fontSize = 14.sp,
            color = Color.Gray,
            modifier = Modifier.padding(top = 16.dp)
        )
        if (isDownloading) {
            Text("Downloading…", fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        }
        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(modifier = Modifier.weight(1f))
        BottomActionBar(
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
            actions = listOf(
                IconAction(
                    glyph = "⬇",
                    description = "Use this as the song's mp3",
                    enabled = !isDownloading,
                    isLoading = isDownloading
                ) { replace() },
                IconAction(glyph = "▶", description = "Watch on YouTube", containerColor = Color(0xFFFF0000)) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, result.url.toUri()))
                    } catch (e: ActivityNotFoundException) {
                        statusMessage = "No browser or YouTube app installed to open this link"
                    }
                }
            )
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
    // The song as last saved -- so a second save after a rename moves files from the name the
    // first save gave them, not songToEdit's original one.
    var savedSong by remember(songToEdit) { mutableStateOf(songToEdit) }
    val context = LocalContext.current
    var title by remember(songToEdit) { mutableStateOf(songToEdit?.title ?: "") }
    var capo by remember(songToEdit) { mutableStateOf(songToEdit?.capo ?: "") }
    var artist by remember(songToEdit) { mutableStateOf(songToEdit?.artist ?: "") }
    var rank by remember(songToEdit) { mutableStateOf(songToEdit?.rank ?: "") }
    var content by remember(songToEdit) { mutableStateOf(songToEdit?.content ?: "") }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showChordProgressions by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var isFetchingLyrics by remember { mutableStateOf(false) }
    var showChordFinder by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    // Showing Search YouTube in place of the form to find a better mp3 -- inside this screen, so
    // unsaved edits are still here on the way back.
    var findingAudio by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Lyric-to-audio sync status line: refreshed after each save (edited lyrics make the old
    // timings stale) and live while LyricSyncJobs works on this song.
    var lyricSyncText by remember { mutableStateOf<String?>(null) }
    var lyricSyncRefresh by remember { mutableStateOf(0) }
    val lyricSyncJob by LyricSyncJobs.status.collectAsState()
    val syncingThisSong = lyricSyncJob.running && lyricSyncJob.songId == savedSong?.id
    LaunchedEffect(savedSong?.id, lyricSyncRefresh, lyricSyncJob) {
        lyricSyncText = savedSong?.let { LyricSyncJobs.describe(it.id, it.title, it.artist) }
    }

    fun fetchLyricsFromLrclib() {
        if (title.isBlank()) {
            statusMessage = "Enter a title first."
            return
        }
        isFetchingLyrics = true
        statusMessage = null
        scope.launch {
            fetchLyrics(title, artist)
                .onSuccess { content = it; statusMessage = "Lyrics from LRCLIB. Use 🎸 Find chords to add chords." }
                .onFailure { statusMessage = it.message ?: "Lyrics lookup failed" }
            isFetchingLyrics = false
        }
    }

    // The saved song, since its files are named for its saved title and artist.
    val songForAudio = savedSong
    if (findingAudio && songForAudio != null) {
        RockyokieScreen(
            songRepository = songRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
            onBack = { findingAudio = false },
            replaceAudioFor = songForAudio,
            onAudioReplaced = { message ->
                findingAudio = false
                statusMessage = message
                lyricSyncRefresh++
            },
            modifier = modifier
        )
        return
    }

    if (showChordFinder) {
        ChordFinderDialog(
            title = title,
            artist = artist,
            onDismiss = { showChordFinder = false },
            onImport = { sheet, site ->
                content = sheet
                statusMessage = "Chords from $site. Check them, then save."
                showChordFinder = false
            }
        )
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
                            songRepository.deleteSong(songToEdit.id)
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
            text = if (originalTitle != null) "Write A Song — Edit Song" else "Write A Song — New Song",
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
        lyricSyncText?.let {
            Text(text = it, fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(bottom = 8.dp))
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
                    description = if (content.isBlank()) "Get lyrics (LRCLIB)" else "Get lyrics: clear the editor first",
                    enabled = !isFetchingLyrics && content.isBlank(),
                    isLoading = isFetchingLyrics
                ) { fetchLyricsFromLrclib() }
            )
            add(
                IconAction(
                    glyph = "🎸",
                    description = "Find chords on chord sites",
                    enabled = title.isNotBlank()
                ) { showChordFinder = true }
            )
            savedSong?.id?.let { songId ->
                add(
                    IconAction(
                        glyph = "⏱",
                        description = "Sync lyrics to audio (after changing the lyrics or mp3, or if the highlight drifts)",
                        enabled = !syncingThisSong,
                        isLoading = syncingThisSong
                    ) {
                        scope.launch {
                            // The flag lets align_lyrics.py on the PC pick it up too, where on-device
                            // sync isn't available (32-bit devices, builds without whisper.cpp).
                            songRepository.requestLyricResync(songId)
                            if (LyricSyncJobs.isSupported) LyricSyncJobs.request(songId)
                            lyricSyncRefresh++
                        }
                    }
                )
                add(
                    IconAction(glyph = "📺", description = "Find a better mp3 on YouTube") {
                        statusMessage = null
                        findingAudio = true
                    }
                )
            }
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
                            val (_, fileRenameFailures) = saveSongWithEmbedding(
                                context = context,
                                songRepository = songRepository,
                                einsteinRepository = einsteinRepository,
                                miniLmEmbedder = miniLmEmbedder,
                                original = savedSong,
                                title = title,
                                artist = artist,
                                capo = capo,
                                content = content,
                                rank = rank
                            )
                            if (originalTitle == null) {
                                title = ""
                                capo = ""
                                artist = ""
                                rank = ""
                                content = ""
                            } else {
                                savedSong = savedSong?.copy(title = title, artist = artist, capo = capo, content = content, rank = rank)
                            }
                            lyricSyncRefresh++
                            statusMessage = if (fileRenameFailures.isEmpty()) {
                                "Saved."
                            } else {
                                "Saved, but couldn't rename: ${fileRenameFailures.joinToString()}"
                            }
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

/**
 * Upserts a song row (renaming it if [title] differs from [original]'s), moves its mp3/guitar
 * track/recordings to match a new title or artist (see renameSongFiles), and refreshes its
 * semantic-search embedding so Songbook search reflects the edit. Shared by Write A Song and
 * The Gig's quick edit. Returns the song's id and any files that couldn't be renamed.
 */
private suspend fun saveSongWithEmbedding(
    context: Context,
    songRepository: SongRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    original: Song?,
    title: String,
    artist: String,
    capo: String,
    content: String,
    rank: String
): Pair<Int, List<String>> {
    val songId = songRepository.upsertSong(
        songId = original?.id,
        title = title,
        artist = artist,
        capo = capo,
        content = content,
        rank = rank
    )
    val fileRenameFailures = if (original != null) {
        val includeTitleOnlyFiles = !songRepository.otherSongSharesFileTitle(songId, original.title)
        withContext(Dispatchers.IO) {
            renameSongFiles(context, original.title, original.artist, title, artist, includeTitleOnlyFiles)
        }
    } else {
        emptyList()
    }
    val embedding = withContext(Dispatchers.Default) {
        miniLmEmbedder().embedSong(
            title = title,
            artist = artist,
            songKey = original?.songKey,
            capo = capo,
            content = content,
            genre = original?.genre,
            album = original?.album,
            year = original?.year,
            composer = original?.composer,
            albumArtist = original?.albumArtist,
            durationMs = original?.durationMs
        )
    }
    einsteinRepository.upsertEmbedding(songId, embedding)
    return songId to fileRenameFailures
}

/**
 * In-place edit form used by The Gig and Songbook: the same fields as Write A Song's edit mode,
 * minus its extras (delete, Get lyrics, Find chords, chord progressions), for fixing a title, chord or line
 * without leaving the song. [onDone] gets the updated song on save, or null on cancel.
 * [onOpenFullEditor], when given, adds a button that jumps to Write A Song for those extras
 * (unsaved changes here are dropped).
 */
@Composable
private fun SongQuickEditor(
    song: Song,
    songRepository: SongRepository,
    einsteinRepository: EinsteinRepository,
    miniLmEmbedder: () -> MiniLmEmbedder,
    onDone: (Song?) -> Unit,
    modifier: Modifier = Modifier,
    onOpenFullEditor: (() -> Unit)? = null
) {
    var title by remember(song.id) { mutableStateOf(song.title) }
    var artist by remember(song.id) { mutableStateOf(song.artist) }
    var capo by remember(song.id) { mutableStateOf(song.capo) }
    var rank by remember(song.id) { mutableStateOf(song.rank) }
    var content by remember(song.id) { mutableStateOf(song.content) }
    var isSaving by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    fun save() {
        isSaving = true
        statusMessage = null
        scope.launch {
            try {
                val (_, fileRenameFailures) = saveSongWithEmbedding(
                    context = context,
                    songRepository = songRepository,
                    einsteinRepository = einsteinRepository,
                    miniLmEmbedder = miniLmEmbedder,
                    original = song,
                    title = title,
                    artist = artist,
                    capo = capo,
                    content = content,
                    rank = rank
                )
                if (fileRenameFailures.isNotEmpty()) {
                    android.widget.Toast.makeText(
                        context,
                        "Saved, but couldn't rename: ${fileRenameFailures.joinToString()}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                onDone(song.copy(title = title, artist = artist, capo = capo, content = content, rank = rank))
            } catch (e: Exception) {
                statusMessage = "Save failed: ${e.message}"
            } finally {
                isSaving = false
            }
        }
    }

    Column(modifier = modifier) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text("Title") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        )
        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            OutlinedTextField(
                value = artist,
                onValueChange = { artist = it },
                label = { Text("Artist") },
                singleLine = true,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            OutlinedTextField(
                value = capo,
                onValueChange = { capo = it },
                label = { Text("Capo") },
                singleLine = true,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            OutlinedTextField(
                value = rank,
                onValueChange = { rank = it },
                label = { Text("Rank") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        OutlinedTextField(
            value = content,
            onValueChange = { content = it },
            label = { Text("Lyrics / Chords") },
            modifier = Modifier.fillMaxWidth().weight(1f).padding(bottom = 8.dp)
        )

        statusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(bottom = 8.dp))
        }

        BottomActionBar(
            onBack = { onDone(null) },
            backLabel = "Cancel",
            actions = buildList {
                add(
                    IconAction(
                        glyph = "💾",
                        description = "Save",
                        enabled = title.isNotBlank() && !isSaving,
                        isLoading = isSaving
                    ) { save() }
                )
                if (onOpenFullEditor != null) {
                    add(IconAction(glyph = "📝", description = "Full editor", enabled = !isSaving) { onOpenFullEditor() })
                }
            }
        )
    }
}

/**
 * The ✨ button: the song's plain lyrics from LRCLIB (no chords -- 🎸 Find chords brings those in
 * from a chord site), or a failure saying LRCLIB doesn't have it.
 */
internal suspend fun fetchLyrics(title: String, artist: String): Result<String> =
    LrclibClient.findPlainLyrics(title, artist)?.let { Result.success(it) }
        ?: Result.failure(Exception("LRCLIB has no lyrics for this song. Paste them in, or use 🎸 Find chords."))

private data class IconAction(
    val glyph: String,
    val description: String,
    val enabled: Boolean = true,
    val isLoading: Boolean = false,
    val containerColor: Color? = null,
    val onClick: () -> Unit
)

@Composable
private fun IconActionButton(
    action: IconAction,
    // Overridable so BottomActionBar's single-line mode can let the icons share the row's width.
    sizeModifier: Modifier = Modifier.size(width = 52.dp, height = 44.dp)
) {
    val contentColor = if (action.containerColor != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    LongPressHint(action.description, modifier = sizeModifier) {
    Surface(
        onClick = action.onClick,
        enabled = action.enabled && !action.isLoading,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 2.dp,
        color = action.containerColor ?: MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxSize()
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
}

/**
 * Long-pressing [content] shows [label] in a small tooltip above it -- the phone's stand-in for
 * hover text, so an icon-only button can always say what it does. A normal tap still goes to the
 * button; the tooltip handles only the long press, so it works on disabled buttons too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LongPressHint(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = modifier,
        content = content
    )
}

/**
 * The "?" button's legend: every icon in the row it was opened from, with what it does. Built
 * from the buttons' own descriptions, so it always matches what's on screen.
 */
@Composable
private fun ButtonHelpDialog(items: List<Pair<String, String>>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Got it") } },
        title = { Text("What these buttons do") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { (glyph, description) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 48.dp, height = 36.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(glyph, fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(description, fontSize = 15.sp)
                    }
                }
                Text(
                    text = "Tip: long-press any button to see its name.",
                    fontSize = 12.sp,
                    color = Color.Gray,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        }
    )
}

/**
 * The standard bottom action row, shared by every screen: a single real "Back" button on the
 * bottom-left, followed by any screen-specific actions as compact icon buttons. Routing every
 * screen through this is what keeps those rows looking and behaving the same everywhere -- the
 * only text button is Back; everything else is an icon.
 *
 * [singleLine] keeps everything on one row instead of wrapping: Back gets tighter padding and
 * the icons split the remaining width evenly (shrinking below their usual 52dp if needed), for
 * screens like The Gig where a second row would eat into the lyrics on a small phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BottomActionBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    backLabel: String = "Back",
    actions: List<IconAction> = emptyList(),
    singleLine: Boolean = false,
    // Optional non-button item after the actions (e.g. Karaoke's current-chord box).
    trailing: (@Composable () -> Unit)? = null
) {
    var showHelp by remember { mutableStateOf(false) }
    if (showHelp) {
        ButtonHelpDialog(actions.map { it.glyph to it.description }) { showHelp = false }
    }
    // Every row with icons gets a "?" at the end that lists them -- there's no hover on a phone.
    val helpAction = IconAction(glyph = "?", description = "What do these buttons do?") { showHelp = true }
    val actions = if (actions.isEmpty()) actions else actions + helpAction
    if (singleLine) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = onBack, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(backLabel) }
            actions.forEach { action ->
                IconActionButton(action, sizeModifier = Modifier.weight(1f, fill = false).widthIn(max = 52.dp).fillMaxWidth().height(44.dp))
            }
            trailing?.invoke()
        }
        return
    }
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(onClick = onBack) { Text(backLabel) }
        actions.forEach { action -> IconActionButton(action) }
        trailing?.invoke()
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
    listState: SongbookListState,
    onBack: () -> Unit,
    onEditSong: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    // The list, search box and scroll position live in listState (held by the caller), so
    // opening a song, either editor, and Back all return to the same spot in the list.
    var songs by listState::songs
    var searchPrompt by listState::searchPrompt
    var songCount by remember { mutableStateOf<Int?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    var searchStatusMessage by remember { mutableStateOf<String?>(null) }
    var isEditingSelected by remember(selectedSong?.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        songCount = statsRepository.getSongCount()
        // Default list: same as the ★↑ button (rank 1 first, then title; unranked last).
        if (!listState.loaded) {
            songs = songRepository.getAllSongs(RANK_ASC_ORDER)
            listState.loaded = true
        }
    }

    fun runSemanticSearch() {
        isSearching = true
        searchStatusMessage = null
        scope.launch {
            try {
                // Words typed match first (title, then artist, then lyrics), same as the
                // website's search; songs that only match by meaning follow.
                val textHits = textSearch(songRepository.getAllSongs("title COLLATE NOCASE"), searchPrompt)
                val embedding = withContext(Dispatchers.Default) { miniLmEmbedder().embed(searchPrompt) }
                val textIds = textHits.map { it.id }.toSet()
                songs = textHits + einsteinRepository.search(embedding).map { it.song }.filter { it.id !in textIds }
                if (songs.isEmpty()) searchStatusMessage = "No matches found."
            } catch (e: Exception) {
                searchStatusMessage = "Search failed: ${e.message}"
            } finally {
                isSearching = false
            }
        }
    }

    if (selectedSong != null && isEditingSelected) {
        SongQuickEditor(
            song = selectedSong,
            songRepository = songRepository,
            einsteinRepository = einsteinRepository,
            miniLmEmbedder = miniLmEmbedder,
            onDone = { updated ->
                isEditingSelected = false
                if (updated != null) {
                    // Swap the edit into the current results so the list shows it on Back.
                    songs = songs.map { if (it.id == updated.id) updated else it }
                    onSelectedSongChange(updated)
                }
            },
            onOpenFullEditor = { onEditSong(selectedSong) },
            modifier = modifier.fillMaxHeight()
        )
        return
    }

    if (selectedSong != null) {
        SongDetailScreen(
            song = selectedSong,
            songRepository = songRepository,
            onBack = { onSelectedSongChange(null) },
            onEdit = { isEditingSelected = true },
            onSaveTransposed = { semitones ->
                val songId = selectedSong.id
                scope.launch {
                    if (!songRepository.saveTransposed(songId, semitones)) return@launch
                    val updated = songRepository.getById(songId) ?: return@launch
                    // Swap it into the current results so the list shows it on Back.
                    songs = songs.map { if (it.id == updated.id) updated else it }
                    onSelectedSongChange(updated)
                    val embedding = withContext(Dispatchers.Default) {
                        miniLmEmbedder().embedSong(
                            title = updated.title,
                            artist = updated.artist,
                            songKey = updated.songKey,
                            capo = updated.capo,
                            content = updated.content,
                            genre = updated.genre,
                            album = updated.album,
                            year = updated.year,
                            composer = updated.composer,
                            albumArtist = updated.albumArtist,
                            durationMs = updated.durationMs
                        )
                    }
                    einsteinRepository.upsertEmbedding(songId, embedding)
                }
            },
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

        LazyColumn(state = listState.scroll, modifier = Modifier.weight(1f)) {
            items(songs) { song ->
                val rank = song.rank.trim()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(rankRowColor(rank) ?: Color.Transparent)
                        .clickable {
                            scope.launch {
                                songRepository.updateLastViewed(song.id)
                                onSelectedSongChange(song)
                            }
                        }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                ) {
                    Text(text = song.title, fontSize = 21.sp, modifier = Modifier.weight(1f))
                    if (rank.isNotEmpty()) {
                        Text(
                            text = "★$rank",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
                HorizontalDivider()
            }
            if (songs.isEmpty()) {
                item { Text("----------------", fontSize = 21.sp) }
            }
        }

        var showSortHelp by remember { mutableStateOf(false) }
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
            SongListAction("★↑", "Sort by rank, then title") {
                scope.launch { songs = songRepository.getAllSongs(RANK_ASC_ORDER) }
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
            SongListIconButton(SongListAction("?", "What do these buttons do?") { showSortHelp = true })
        }
        if (showSortHelp) {
            ButtonHelpDialog(actions.map { it.glyph to it.description }) { showSortHelp = false }
        }
    }
}

/** Songbook's list as left: the songs shown, search text, scroll position. */
class SongbookListState {
    var songs by mutableStateOf<List<Song>>(emptyList())
    var loaded = false
    var searchPrompt by mutableStateOf("")
    val scroll = LazyListState()
}

// Songbook row tint by rank: rank 1 red, through orange, yellow, green and blue, to rank 10
// purple; translucent so the title stays readable. Unranked (or anything else) gets none.
// Same hues as the website's Songbook list (index.html rankHue).
private val RANK_HUES = floatArrayOf(0f, 25f, 45f, 60f, 95f, 140f, 175f, 200f, 230f, 270f)

private fun rankRowColor(rank: String): Color? {
    val n = rank.trim().toIntOrNull()?.takeIf { it in 1..10 } ?: return null
    return Color.hsv(RANK_HUES[n - 1], 0.7f, 0.9f).copy(alpha = 0.3f)
}

private data class SongListAction(val glyph: String, val description: String, val onClick: () -> Unit)

@Composable
private fun SongListIconButton(action: SongListAction) {
    LongPressHint(action.description, modifier = Modifier.size(width = 52.dp, height = 44.dp)) {
    Surface(
        onClick = action.onClick,
        shape = RoundedCornerShape(8.dp),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxSize()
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
private fun ChordLine(line: String, lyricColor: Color = Color.Unspecified) {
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
                    Text(text = text, fontSize = 18.sp, fontFamily = FontFamily.Monospace, color = lyricColor)
                }
            }
        }
    }
}

private const val AUTO_SCROLL_DP_PER_SEC = 12f
private const val AUTO_SCROLL_TICK_MS = 50L
private const val AUTO_SCROLL_COUNTDOWN_SECONDS = 20

private enum class ScrollMode { IDLE, COUNTDOWN, SCROLLING }

/** Karaoke's color for sung words, used for the line being sung in a chorded song view. */
private val SUNG_LINE_COLOR = Color(0xFF64B5F6)

/** How far down the lyrics viewport the line being sung sits while a song view follows the audio. */
private const val FOLLOW_READING_LINE_FRACTION = 0.3f

/**
 * When each line of the song content (index = content line, as align_lyrics.py numbers them) is
 * sung, from the word timing JSON (SongRepository.getWordTimings); null when there are none or
 * too few words were heard to trust them (same KARAOKE_MIN_COVERAGE bar as Karaoke).
 */
private fun contentLineSpans(json: String?): List<KaraokeLineSpan>? {
    if (json == null) return null
    val root = runCatching { org.json.JSONObject(json) }.getOrNull() ?: return null
    if (root.optDouble("coverage", 0.0) < KARAOKE_MIN_COVERAGE) return null
    val array = root.optJSONArray("words") ?: return null
    // Content line -> (first word start, last word end), in lyric order.
    val byLine = LinkedHashMap<Int, Pair<Float, Float>>()
    for (i in 0 until array.length()) {
        val w = array.optJSONObject(i) ?: continue
        if (w.isNull("t")) continue
        val line = w.optInt("line", -1).takeIf { it >= 0 } ?: continue
        val t = w.getDouble("t").toFloat()
        val te = maxOf(t, w.optDouble("te", t.toDouble()).toFloat())
        byLine[line] = byLine[line]?.let { (start, end) -> start to maxOf(end, te) } ?: (t to te)
    }
    if (byLine.isEmpty()) return null
    // Line starts never go backwards, so gliding between lines always moves forward in time.
    var lastStart = 0f
    return byLine.map { (line, span) ->
        val start = maxOf(span.first, lastStart)
        lastStart = start
        KaraokeLineSpan(line, start, maxOf(span.second, start))
    }
}

/** What followSungLine is doing: whether it's driving the scroll, and the content line being sung (-1 if none). */
private class SungLineFollow(val following: Boolean, val line: Int)

/**
 * While [positionMs] gives a playback position (the song's own mp3 is playing -- not a guitar
 * track, whose timing differs), keeps [scrollState] on the line being sung: that line sits
 * [readingFraction] down the viewport, gliding to each next line as it starts (same motion as
 * Karaoke, karaokeTimedY). [lineTops] holds each content line's top within the scrolling content,
 * filled in at layout. Dragging nudges it ahead/behind and the offset sticks.
 *
 * Without [spans] but with [durationMs] (The Gig, whose lyrics are padded like Karaoke's so the
 * scroll range is exactly the lyrics' height), it scrolls by track progress instead: a fraction f
 * through the track puts the point f through the lyrics on the reading line.
 */
@Composable
private fun followSungLine(
    scrollState: ScrollState,
    spans: List<KaraokeLineSpan>?,
    lineTops: FloatArray,
    viewportHeightPx: () -> Int,
    positionMs: () -> Int?,
    readingFraction: Float = FOLLOW_READING_LINE_FRACTION,
    durationMs: (() -> Int?)? = null
): SungLineFollow {
    val position by rememberUpdatedState(positionMs)
    val viewport by rememberUpdatedState(viewportHeightPx)
    val duration by rememberUpdatedState(durationMs)
    val byProgress = durationMs != null
    var following by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf(-1) }
    LaunchedEffect(spans, lineTops, byProgress, readingFraction) {
        if (spans == null && !byProgress) {
            following = false
            line = -1
            return@LaunchedEffect
        }
        var nudgePx = 0
        while (true) {
            val ms = position()
            val expected: Int? = when {
                ms == null -> null
                spans != null -> {
                    val time = ms / 1000f
                    line = spans.lastOrNull { it.start <= time }?.line ?: -1
                    val y = karaokeTimedY(spans, time) { lineTops.getOrElse(it) { 0f } }
                    (y - viewport() * readingFraction).roundToInt()
                }
                else -> duration?.invoke()?.takeIf { it > 0 }?.let { total ->
                    (scrollState.maxValue * (ms.toFloat() / total).coerceIn(0f, 1f)).roundToInt()
                }
            }
            following = expected != null
            if (expected != null) {
                if (scrollState.isScrollInProgress) {
                    nudgePx = scrollState.value - expected
                } else {
                    val target = (expected + nudgePx).coerceIn(0, scrollState.maxValue)
                    if (target != scrollState.value) scrollState.scrollTo(target)
                }
            }
            delay(KARAOKE_TICK_MS)
        }
    }
    return SungLineFollow(following, line)
}

/**
 * The song content as rows, one per content line -- chord-annotated lines via ChordLine, the rest
 * as plain monospace text -- recording each row's top into [lineTops] for followSungLine. The
 * lyrics of row [highlightLine] (the line being sung, or -1) are colored like Karaoke's sung words.
 */
@Composable
private fun ChordedLyricsRows(content: String, fontSize: TextUnit, lineTops: FloatArray, highlightLine: Int = -1) {
    content.lines().forEachIndexed { index, rawLine ->
        Box(modifier = Modifier.onGloballyPositioned { coords ->
            if (index < lineTops.size) lineTops[index] = coords.positionInParent().y
        }) {
            val lyricColor = if (index == highlightLine) SUNG_LINE_COLOR else Color.Unspecified
            if (rawLine.contains(Regex("""\[[^]]+]"""))) {
                ChordLine(rawLine, lyricColor)
            } else {
                val line = normalizeWhitespace(rawLine).trim()
                Text(text = line.ifEmpty { " " }, fontSize = fontSize, fontFamily = FontFamily.Monospace, color = lyricColor)
            }
        }
    }
}

/**
 * The read-it-while-you-play part of a song: title, artist/key/capo/tempo line, and the
 * chord-annotated lyrics with touch-to-start auto-scroll. Shared by Songbook's SongDetailScreen
 * and The Gig so a song reads exactly the same in both.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SongPerformanceView(
    song: Song,
    modifier: Modifier = Modifier,
    // align_lyrics.py word timings and the song mp3's playback position (null when it isn't
    // playing): together they make the view follow the singing instead of auto-scrolling at a
    // fixed speed.
    wordTimingsJson: String? = null,
    audioPositionMs: () -> Int? = { null },
    // The Gig: lay the lyrics out like Karaoke's -- padded so the first line starts on a marked
    // reading line and the last can reach it -- and, while a track plays without usable word
    // timings (or it's the guitar track), scroll by track progress over [audioDurationMs].
    karaokeLayout: Boolean = false,
    audioDurationMs: () -> Int? = { null },
    // Songbook: lyric sync status ("Sync 87%", "Not synced"), shown after the rank.
    lyricSyncLabel: String? = null,
    // Songbook: stores the current transpose shift as the song's own chords and key (a Save
    // button appears beside Reset). Null (The Gig) keeps transposing view-only.
    onSaveTransposed: ((semitones: Int) -> Unit)? = null
) {
    // Keyed on song.id so moving to another song (The Gig's Prev/Next) starts back at the top
    // with auto-scroll idle, rather than inheriting the previous song's scroll position.
    key(song.id) {
        val scrollState = rememberScrollState()
        var scrollMode by remember { mutableStateOf(ScrollMode.IDLE) }
        var countdownSeconds by remember { mutableStateOf(0) }
        // Incremented on every touch of the lyrics area; restarting the LaunchedEffect below
        // so any touch (tap or drag-to-reposition) restarts the countdown from scratch.
        var touchCount by remember { mutableStateOf(0) }
        // Persisted on/off for touch-to-start auto-scroll; when off, touches never arm the countdown.
        var autoScrollEnabled by remember { mutableStateOf(AppSettings.autoScrollEnabled) }
        // Half-step chord shift from the transpose buttons -- view-only unless saved. Resets to 0
        // when moving to another song, and when a save changes the stored content.
        var semitones by remember(song.content) { mutableStateOf(0) }
        val content = remember(song.content, semitones) { transposeContent(song.content, semitones) }
        val density = LocalDensity.current
        val lineSpans = remember(wordTimingsJson) { contentLineSpans(wordTimingsJson) }
        val lineTops = remember(song.content) { FloatArray(song.content.lines().size) }
        var viewportHeightPx by remember { mutableStateOf(0) }
        val readingFraction = if (karaokeLayout) KARAOKE_READING_LINE_FRACTION else FOLLOW_READING_LINE_FRACTION
        val follow = followSungLine(
            scrollState = scrollState,
            spans = if (autoScrollEnabled) lineSpans else null,
            lineTops = lineTops,
            viewportHeightPx = { viewportHeightPx },
            positionMs = audioPositionMs,
            readingFraction = readingFraction,
            durationMs = if (karaokeLayout && autoScrollEnabled) audioDurationMs else null
        )
        val following = follow.following
        // For the touch handler below, which is set up once and would otherwise see a stale value.
        val followingNow by rememberUpdatedState(following)
        // Lets the web Shared page mirror this screen's scrolling while this song is the shared one.
        ReportSharedView(
            songId = song.id,
            anchor = {
                if (viewportHeightPx <= 0) null
                else fractionalRowAt(lineTops, scrollState.value + viewportHeightPx * readingFraction)
            },
            timedFollowing = { following && lineSpans != null && autoScrollEnabled }
        )
        // Following the audio replaces the touch-to-start scroll; cancel one already under way.
        LaunchedEffect(following) {
            if (following) touchCount = 0
        }

        LaunchedEffect(touchCount) {
            // touchCount drops back to 0 when auto-scroll is switched off, cancelling any
            // countdown/scroll in progress.
            if (touchCount == 0) {
                scrollMode = ScrollMode.IDLE
                return@LaunchedEffect
            }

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

        Column(modifier = modifier) {
            // Title, song info, transpose buttons and the auto-scroll toggle share one wrapping line:
            // a single row in landscape, wrapping only as far as needed on a narrow portrait screen.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(bottom = 4.dp)
            ) {
                Text(
                    text = song.title,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
                Text(
                    text = "${song.artist} • Key ${transposeChord(song.songKey, semitones)} • Capo ${song.capo}" +
                        (song.tempoBpm?.let { " • ${it.roundToInt()} BPM" } ?: "") +
                        " • " + (song.rank.trim().takeIf { it.isNotEmpty() }?.let { "Rank $it" } ?: "Unranked") +
                        (lyricSyncLabel?.let { " • $it" } ?: ""),
                    fontSize = 16.sp,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.CenterVertically)
                ) {
                    OutlinedButton(
                        onClick = { semitones-- },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text("− ½", fontSize = 14.sp) }
                    Text(
                        text = transposeLabel(semitones).ifEmpty { "0" },
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(32.dp)
                    )
                    OutlinedButton(
                        onClick = { semitones++ },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text("+ ½", fontSize = 14.sp) }
                    if (semitones != 0) {
                        TextButton(
                            onClick = { semitones = 0 },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.height(32.dp)
                        ) { Text("Reset", fontSize = 14.sp) }
                        // A whole octave changes nothing, so there's nothing to save.
                        if (onSaveTransposed != null && semitones % 12 != 0) {
                            TextButton(
                                onClick = { onSaveTransposed(semitones) },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier.height(32.dp)
                            ) { Text("💾 Save", fontSize = 14.sp) }
                        }
                    }
                }
                // Toggle chip doubles as the countdown/scrolling status so it needs no line of its own.
                FilterChip(
                    selected = autoScrollEnabled,
                    onClick = {
                        autoScrollEnabled = !autoScrollEnabled
                        AppSettings.autoScrollEnabled = autoScrollEnabled
                        if (!autoScrollEnabled) touchCount = 0
                    },
                    label = {
                        Text(
                            text = when {
                                following -> "♪ Following song"
                                else -> when (scrollMode) {
                                ScrollMode.COUNTDOWN -> "Auto-scroll in ${countdownSeconds}s"
                                ScrollMode.SCROLLING -> "▶ Auto-scrolling"
                                ScrollMode.IDLE -> "Auto-scroll"
                                }
                            },
                            fontSize = 14.sp
                        )
                    },
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { viewportHeightPx = it.height }
            ) {
                val readingLine = with(density) { (viewportHeightPx * readingFraction).toDp() }
                if (karaokeLayout && viewportHeightPx > 0) {
                    // Faint band marking the reading line, behind the words (as in Karaoke).
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset(y = readingLine - 6.dp)
                            .height(60.dp)
                            .background(Color(0xFF64B5F6).copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                // Observe the down event at the Initial pass so we detect every touch
                                // (including the start of a manual drag-to-reposition) without
                                // consuming it or interfering with the scrollable's own gesture handling.
                                // While following the audio, a drag is a nudge, not a countdown.
                                awaitFirstDown(pass = PointerEventPass.Initial)
                                if (autoScrollEnabled && !followingNow) touchCount++
                            }
                        }
                        .padding(top = 4.dp)
                ) {
                    // Top + bottom padding add up to one viewport, so the scroll range equals the
                    // lyrics' own height and track progress maps straight onto it (as in Karaoke).
                    if (karaokeLayout) Spacer(modifier = Modifier.height(readingLine))
                    ChordedLyricsRows(content, 18.sp, lineTops, highlightLine = if (karaokeLayout) follow.line else -1)
                    if (karaokeLayout) {
                        Spacer(modifier = Modifier.height(with(density) { viewportHeightPx.toDp() } - readingLine))
                    }
                }
            }
        }
    }
}

@Composable
fun SongDetailScreen(
    song: Song,
    songRepository: SongRepository,
    onBack: () -> Unit,
    onEdit: (Song) -> Unit,
    onSaveTransposed: ((semitones: Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    var audioFile by remember(song.id) { mutableStateOf(findAudioFile(context, song.title, song.artist)) }
    val guitarAudioFile = remember(song.id) { findGuitarAudioFile(context, song.title, song.artist) }
    var useGuitarVersion by remember(song.id) { mutableStateOf(audioFile == null && guitarAudioFile != null) }
    var mediaPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    var isPlayingAudio by remember(song.id) { mutableStateOf(false) }
    var isDownloading by remember(song.id) { mutableStateOf(false) }
    var downloadStatusMessage by remember(song.id) { mutableStateOf<String?>(null) }
    // Re-runs TempoDetector against this one song's audio without touching the stored
    // tempo_bpm -- lets you spot-check a handful of songs whose real BPM you know before
    // deciding a detector change is actually worth re-running over the whole library.
    var isCheckingTempo by remember(song.id) { mutableStateOf(false) }
    var tempoCheckResult by remember(song.id) { mutableStateOf<String?>(null) }
    var shareMessage by remember(song.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun checkTempo() {
        val file = audioFile ?: return
        isCheckingTempo = true
        tempoCheckResult = null
        scope.launch {
            val bpm = withContext(Dispatchers.Default) { TempoDetector.detect(file) }
            val stored = song.tempoBpm?.roundToInt()
            tempoCheckResult = when {
                bpm == null -> "Couldn't detect a beat period." + (stored?.let { " (stored: $it BPM)" } ?: "")
                else -> "Just detected: ${bpm.roundToInt()} BPM" + (stored?.let { " (stored: $it BPM)" } ?: "")
            }
            isCheckingTempo = false
        }
    }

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
                    val destination = audioFileFor(context, song.title, song.artist)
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

    // align_lyrics.py word timings, so the lyrics follow the singing while the studio version plays.
    var wordTimingsJson by remember(song.id) { mutableStateOf<String?>(null) }
    var lyricSyncLabel by remember(song.id) { mutableStateOf<String?>(null) }
    // Also on content: a transpose Save re-stamps the timings for the new chords.
    LaunchedEffect(song.id, song.content) {
        wordTimingsJson = songRepository.getWordTimings(song.id)
        lyricSyncLabel = songRepository.getLyricSyncStatus(song.id, audioFile?.length()).shortLabel
    }
    // Lets the web Shared page follow along while this song is the shared one.
    ReportSharedPlayback(song.id, mediaPlayer, playerReady = mediaPlayer != null, timed = !useGuitarVersion)

    Column(modifier = modifier.fillMaxHeight()) {
        SongPerformanceView(
            song = song,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            wordTimingsJson = wordTimingsJson,
            lyricSyncLabel = lyricSyncLabel,
            onSaveTransposed = onSaveTransposed,
            // Only the studio version: the guitar track is a different recording, timed differently.
            audioPositionMs = {
                mediaPlayer?.takeIf { isPlayingAudio && !useGuitarVersion }
                    ?.let { runCatching { it.currentPosition }.getOrNull() }
            }
        )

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
                if (audioFile != null) {
                    add(
                        IconAction(
                            glyph = "🥁",
                            description = "Re-check tempo",
                            enabled = !isCheckingTempo,
                            isLoading = isCheckingTempo
                        ) { checkTempo() }
                    )
                }
                add(
                    IconAction(glyph = "📤", description = "Share to web") {
                        AppSettings.sharedSongId = song.id
                        shareMessage = "Shared \"${song.title}\" — open Shared from a browser to view it."
                    }
                )
            }
        )
        shareMessage?.let {
            Text(text = it, color = Color(0xFF64B5F6), modifier = Modifier.padding(top = 8.dp))
        }
        downloadStatusMessage?.let {
            Text(text = it, color = Color(0xFFE57373), modifier = Modifier.padding(top = 8.dp))
        }
        tempoCheckResult?.let {
            Text(text = it, color = Color(0xFF64B5F6), modifier = Modifier.padding(top = 8.dp))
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
            songRepository = songRepository,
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
internal fun computeNormalizingGain(input: File): Float {
    val peak = findPeakAmplitude(input)
    if (peak <= 0) return MAX_GAIN_BOOST
    val target = Short.MAX_VALUE * TARGET_PEAK_FRACTION
    return (target / peak).coerceIn(1.0f, MAX_GAIN_BOOST)
}

/**
 * Decodes [input] (an AAC/m4a file), multiplies every PCM sample by [gain] (clamped to avoid
 * wraparound), and re-encodes the result to [output] as AAC/m4a.
 */
internal fun boostAudioGain(input: File, output: File, gain: Float) {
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
    songRepository: SongRepository,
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
    var slotFiles by remember(song.id) { mutableStateOf(recordingSlots(context, song.title, song.artist)) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var playingSlot by remember(song.id) { mutableStateOf<File?>(null) }
    var slotPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    val songAudioFile = remember(song.id) { findAudioFile(context, song.title, song.artist) }
    var songAudioPlayer by remember(song.id) { mutableStateOf<MediaPlayer?>(null) }
    var isSongAudioPlaying by remember(song.id) { mutableStateOf(false) }

    // align_lyrics.py word timings: while the song audio plays, the teleprompter follows the
    // singing (followSungLine) instead of scrolling at a fixed speed.
    var wordTimingsJson by remember(song.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id) {
        wordTimingsJson = songRepository.getWordTimings(song.id)
    }
    val lineSpans = remember(wordTimingsJson) { contentLineSpans(wordTimingsJson) }
    val lineTops = remember(song.content) { FloatArray(song.content.lines().size) }
    var viewportHeightPx by remember { mutableStateOf(0) }
    val following = followSungLine(
        scrollState = scrollState,
        spans = lineSpans,
        lineTops = lineTops,
        viewportHeightPx = { viewportHeightPx },
        positionMs = {
            songAudioPlayer?.takeIf { isSongAudioPlaying }?.let { runCatching { it.currentPosition }.getOrNull() }
        }
    ).following
    // Following the audio replaces the tap-to-start scroll; cancel one already under way.
    LaunchedEffect(following) {
        if (following) touchCount = 0
    }

    var guitarTrackFile by remember(song.id) { mutableStateOf(findGuitarAudioFile(context, song.title, song.artist)) }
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
            slotFiles = recordingSlots(context, song.title, song.artist)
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
        val destination = guitarAudioFileFor(context, song.title, song.artist) ?: return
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
            guitarTrackFile = findGuitarAudioFile(context, song.title, song.artist)
        }
    }

    fun discardBackingRecording() {
        backingTempFile.delete()
        backingRecordingState = RecordingState.IDLE
        backingStatusMessage = null
    }

    LaunchedEffect(touchCount) {
        if (touchCount == 0) {
            scrollMode = ScrollMode.IDLE
            return@LaunchedEffect
        }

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
                    .verticalScroll(rememberScrollState())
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
                if (following) {
                    Text(
                        text = "♪ Following song",
                        color = Color(0xFF64B5F6),
                        fontSize = 14.sp,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                } else when (scrollMode) {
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
                        .onSizeChanged { viewportHeightPx = it.height }
                        .verticalScroll(scrollState)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(pass = PointerEventPass.Initial)
                                // While following the audio, a drag is a nudge, not a countdown.
                                if (!following) touchCount++
                            }
                        }
                        .padding(top = 4.dp)
                ) {
                    ChordedLyricsRows(song.content, 16.sp, lineTops)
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
