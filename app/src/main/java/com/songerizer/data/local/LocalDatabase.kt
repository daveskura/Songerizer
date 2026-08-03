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
