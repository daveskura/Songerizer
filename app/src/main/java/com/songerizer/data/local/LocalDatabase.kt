package com.songerizer.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream

private const val DB_NAME = "songs.db"

/**
 * Opens songs.db from app-specific external storage
 * (/sdcard/Android/data/com.songerizer/files/songs.db), seeding it from the
 * bundled asset on first run. Updating the data on a deployed device is then
 * just `adb push songs.db` to that path followed by relaunching the app --
 * no reinstall needed.
 */
class LocalDatabase(context: Context) {

    private val appContext = context.applicationContext

    val database: SQLiteDatabase by lazy {
        val dbFile = resolveDbFile()
        if (!dbFile.exists()) {
            copyFromAssets(dbFile)
        }
        SQLiteDatabase.openOrCreateDatabase(dbFile, null)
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
