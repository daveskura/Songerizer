package com.songerizer.data.local

import android.content.Context
import io.requery.android.database.DefaultDatabaseErrorHandler
import io.requery.android.database.sqlite.SQLiteCustomExtension
import io.requery.android.database.sqlite.SQLiteCustomFunction
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import io.requery.android.database.sqlite.SQLiteFunction
import java.io.File
import java.io.FileOutputStream

private const val DB_NAME = "songs.db"

/**
 * Opens songs.db from app-specific external storage
 * (/sdcard/Android/data/com.songerizer/files/songs.db), seeding it from the
 * bundled asset on first run. Updating the data on a deployed device is then
 * just `adb push songs.db` to that path followed by relaunching the app --
 * no reinstall needed.
 *
 * Uses requery's sqlite-android build rather than the stock
 * android.database.sqlite.SQLiteDatabase: the framework SQLite has no loadable-extension
 * support at all (needed to query song_vectors via the vendored sqlite-vec extension, see
 * jniLibs/) and on some older OS builds (e.g. Android 7.1, API 25) its bundled SQLite lacks
 * FTS5, which songs_fts's sync triggers (batch_processing/setup_fts_search.py) need on every
 * write to the songs table.
 */
class LocalDatabase(context: Context) {

    private val appContext = context.applicationContext

    val database: SQLiteDatabase by lazy {
        val config = SQLiteDatabaseConfiguration(
            ensureDbFile().absolutePath,
            SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.OPEN_READWRITE,
            emptyList<SQLiteCustomFunction>(),
            emptyList<SQLiteFunction>(),
            listOfNotNull(vectorExtension())
        )
        SQLiteDatabase.openDatabase(config, null, DefaultDatabaseErrorHandler())
            .also { ensurePlaylistSchema(it); ensureSongMetadataColumns(it); ensureSavedFrequenciesSchema(it) }
    }

    // Playlists are app-managed data, not part of songs.db's seeded/pushed content, so the
    // tables are created here (idempotently) rather than shipped in the asset -- that way they
    // exist regardless of which songs.db a device happens to be running.
    private fun ensurePlaylistSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlists (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playlist_songs (
                playlist_id INTEGER NOT NULL,
                song_id INTEGER NOT NULL,
                position INTEGER NOT NULL DEFAULT 0,
                added_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                PRIMARY KEY (playlist_id, song_id)
            )
            """.trimIndent()
        )
    }

    // FHz's saved-tone list: a frequency plus a free-text comment (e.g. "relaxing", "claims to
    // be healing") so it can be picked back out on a later visit. App-managed like playlists,
    // so it's created here rather than shipped in the asset.
    private fun ensureSavedFrequenciesSchema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS saved_frequencies (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                frequency_hz REAL NOT NULL,
                comment TEXT NOT NULL DEFAULT '',
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """.trimIndent()
        )
    }

    // Technical audio properties (filled locally from each song's mp3, see
    // TechnicalMetadataExtractor) and descriptive tags (filled via Claude, see
    // DescriptiveTagFetcher) that don't exist in the shipped songs.db asset yet.
    // metadata_fetched_at is null until a descriptive-tag lookup has been attempted for that
    // song (success or not) -- see SongRepository.getSongsNeedingDescriptiveTags -- so repeated
    // enrichment runs make progress across the library instead of repeating the same songs.
    private val SONG_METADATA_COLUMNS = listOf(
        "bitrate_kbps" to "INTEGER",
        "sample_rate_hz" to "INTEGER",
        "channels" to "INTEGER",
        "duration_ms" to "INTEGER",
        "file_size_bytes" to "INTEGER",
        "album" to "TEXT",
        "track_number" to "INTEGER",
        "year" to "INTEGER",
        "genre" to "TEXT",
        "album_artist" to "TEXT",
        "composer" to "TEXT",
        "disc_number" to "INTEGER",
        "metadata_fetched_at" to "TIMESTAMP",
        "tempo_bpm" to "REAL",
        "word_count" to "INTEGER",
        "word_density_wpm" to "REAL",
        // Per-word lyric timings (JSON) written by align_lyrics.py on the PC; see that script.
        "word_timings" to "TEXT"
    )

    // songs.db is a pre-built asset with no version-based migration system, and SQLite has no
    // "ADD COLUMN IF NOT EXISTS" -- so this checks PRAGMA table_info for what's already there
    // and only alters in whatever's missing, idempotently, every time the DB opens.
    private fun ensureSongMetadataColumns(db: SQLiteDatabase) {
        val existing = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info(songs)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) existing.add(cursor.getString(nameIndex))
        }
        SONG_METADATA_COLUMNS.forEach { (name, type) ->
            if (name !in existing) db.execSQL("ALTER TABLE songs ADD COLUMN $name $type")
        }
    }

    /**
     * Flushes the write-ahead log back into songs.db so the single file is self-contained --
     * used by the Admin backup so the copied .db doesn't need its -wal/-shm siblings. Safe to
     * call even if WAL isn't in use; failures (e.g. a concurrent writer) are non-fatal.
     */
    fun checkpoint() {
        try {
            database.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        } catch (_: Exception) {
        }
    }

    /** Resolves songs.db, seeding it from the bundled asset on first run, without opening it. */
    fun ensureDbFile(): File {
        val dbFile = resolveDbFile()
        if (!dbFile.exists()) {
            copyFromAssets(dbFile)
        }
        return dbFile
    }

    // Missing on emulator/CI setups without the ABI-specific jniLibs bundled -- Einstein's
    // vector search just won't work there, but the rest of the app (Simon, Dylan, etc.)
    // shouldn't be taken down by that.
    private fun vectorExtension(): SQLiteCustomExtension? {
        val libFile = File(appContext.applicationInfo.nativeLibraryDir, "libsqlitevec.so")
        if (!libFile.exists()) return null
        return SQLiteCustomExtension(libFile.absolutePath, "sqlite3_vec_init")
    }

    private fun resolveDbFile(): File {
        val externalDir = appContext.getExternalFilesDir(null)
        return File(externalDir ?: appContext.filesDir, DB_NAME)
    }

    private fun copyFromAssets(dbFile: File) {
        dbFile.parentFile?.mkdirs()
        appContext.assets.open(DB_NAME).use { input ->
            FileOutputStream(dbFile).use { output ->
                input.copyTo(output)
            }
        }
    }
}
