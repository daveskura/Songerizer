package com.songerizer.admin

import android.content.Context
import com.songerizer.data.local.LocalDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Builds and applies backups of everything Songerizer keeps in app-specific external storage:
 * songs.db plus the audio/ and recordings/ folders. A backup is a single zip; restoring one
 * snapshots the current state first (to backups/pre-restore-*.zip) and then swaps the files
 * into place. The caller is expected to end the process right after a restore so the next
 * launch opens the replaced database cleanly.
 */
class BackupManager(
    private val context: Context,
    private val localDatabase: LocalDatabase
) {

    // songs.db, audio/ and recordings/ all live in app-specific *external* storage. If that
    // volume isn't available we fail loudly rather than silently backing up an empty internal
    // dir (which would produce a database-only zip that looks fine).
    private val filesDir: File
        get() = context.getExternalFilesDir(null)
            ?: throw IllegalStateException("External storage is unavailable — can't reach songs.db, audio/ or recordings/.")

    private val audioDir get() = File(filesDir, "audio")
    private val recordingsDir get() = File(filesDir, "recordings")
    private val backupsDir get() = File(filesDir, "backups")

    // Temp zips can be hundreds of MB (all the mp3s) -- keep them on the same, roomier
    // external volume as the audio rather than the small internal cache.
    private val workDir: File
        get() = (context.externalCacheDir ?: context.cacheDir)

    private fun dbFile(): File = localDatabase.ensureDbFile()

    /** File counts, sizes and locations a backup would include -- shown on the console. */
    fun info(): JSONObject {
        val audio = audioDir.listFiles()?.filter { it.isFile }.orEmpty().sortedBy { it.name }
        val recordings = recordingsDir.listFiles()?.filter { it.isFile }.orEmpty()
        val db = dbFile().length()
        val audioBytes = audio.sumOf { it.length() }
        val recordingBytes = recordings.sumOf { it.length() }
        return JSONObject()
            .put("dbBytes", db)
            .put("audioDir", audioDir.absolutePath)
            .put("audioCount", audio.size)
            .put("audioBytes", audioBytes)
            .put("audioSamples", JSONArray(audio.take(6).map { it.name }))
            .put("recordingCount", recordings.size)
            .put("recordingBytes", recordingBytes)
            .put("totalBytes", db + audioBytes + recordingBytes)
    }

    /** Writes a fresh backup zip to the cache dir and returns it. Caller deletes when done. */
    fun buildBackupZip(): File {
        localDatabase.checkpoint()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(workDir, "songerizer-backup-$stamp.zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            zip.setLevel(0) // stored: mp3/m4a/sqlite gain little from deflate and cost CPU

            addFile(zip, dbFile(), "songs.db")
            audioDir.listFiles()?.sortedBy { it.name }?.forEach {
                if (it.isFile) addFile(zip, it, "audio/${it.name}")
            }
            recordingsDir.listFiles()?.sortedBy { it.name }?.forEach {
                if (it.isFile) addFile(zip, it, "recordings/${it.name}")
            }

            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(
                JSONObject()
                    .put("app", "songerizer")
                    .put("createdAt", stamp)
                    .put("info", info())
                    .toString(2)
                    .toByteArray()
            )
            zip.closeEntry()
        }
        return out
    }

    private fun addFile(zip: ZipOutputStream, file: File, entryName: String) {
        zip.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { it.copyTo(zip, 64 * 1024) }
        zip.closeEntry()
    }

    /**
     * Snapshots the current state, then replaces songs.db (always) and the audio/ and
     * recordings/ folders (only those present in [zipFile]) from the zip. Returns a summary
     * string. Throws if the zip isn't a Songerizer backup.
     */
    fun restoreFromZip(zipFile: File): String {
        require(zipFile.exists() && zipFile.length() > 0L) { "empty upload" }
        require(entryNames(zipFile).contains("songs.db")) {
            "this zip has no songs.db at its root -- not a Songerizer backup"
        }

        val snapshot = buildBackupZip()
        backupsDir.mkdirs()
        val snapshotName = "pre-restore-" + snapshot.name.removePrefix("songerizer-backup-")
        snapshot.copyTo(File(backupsDir, snapshotName), overwrite = true)
        snapshot.delete()

        val newDb = File(filesDir, "songs.db.new")
        val stagedAudio = File(filesDir, "audio.restore").apply { deleteRecursively(); mkdirs() }
        val stagedRecordings = File(filesDir, "recordings.restore").apply { deleteRecursively(); mkdirs() }
        var sawAudio = false
        var sawRecordings = false

        ZipInputStream(zipFile.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                val name = entry.name
                when {
                    name == "songs.db" ->
                        newDb.outputStream().use { zin.copyTo(it, 64 * 1024) }

                    name.startsWith("audio/") && !entry.isDirectory -> {
                        sawAudio = true
                        copyEntryInto(zin, stagedAudio, name.removePrefix("audio/"))
                    }

                    name.startsWith("recordings/") && !entry.isDirectory -> {
                        sawRecordings = true
                        copyEntryInto(zin, stagedRecordings, name.removePrefix("recordings/"))
                    }
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }

        if (sawAudio) {
            audioDir.deleteRecursively()
            stagedAudio.renameTo(audioDir)
        } else {
            stagedAudio.deleteRecursively()
        }
        if (sawRecordings) {
            recordingsDir.deleteRecursively()
            stagedRecordings.renameTo(recordingsDir)
        } else {
            stagedRecordings.deleteRecursively()
        }

        // Replace the db file. The app's open connection keeps the old inode until the
        // process is killed (which the caller does right after this returns); deleting the
        // stale -wal/-shm here stops the next launch replaying them onto the new file.
        val db = dbFile()
        if (db.exists()) db.delete()
        newDb.renameTo(db)
        File(filesDir, "songs.db-wal").delete()
        File(filesDir, "songs.db-shm").delete()

        return buildString {
            append("Restored songs.db")
            if (sawAudio) append(" + audio")
            if (sawRecordings) append(" + recordings")
            append(". Prior state saved as ").append(snapshotName).append(".")
        }
    }

    private fun copyEntryInto(zin: ZipInputStream, dir: File, relativePath: String) {
        // Guard against zip-slip even though these are our own backups.
        val target = File(dir, relativePath).canonicalFile
        require(target.path.startsWith(dir.canonicalFile.path + File.separator)) { "bad entry path: $relativePath" }
        target.parentFile?.mkdirs()
        target.outputStream().use { zin.copyTo(it, 64 * 1024) }
    }

    private fun entryNames(zipFile: File): Set<String> {
        val names = mutableSetOf<String>()
        ZipInputStream(zipFile.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                names.add(entry.name)
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
        return names
    }
}
