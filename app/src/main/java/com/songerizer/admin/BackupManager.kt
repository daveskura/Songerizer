package com.songerizer.admin

import android.content.Context
import com.songerizer.data.local.LocalDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.IOException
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

    // Where a folder-style restore drops uploaded files before they're swapped into place:
    // restore.staging/songs.db, restore.staging/audio/*, restore.staging/recordings/*.
    private val restoreStagingDir get() = File(filesDir, "restore.staging")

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

    /**
     * Every file a backup includes, as an ordered map of backup-relative path -> on-disk
     * file: `songs.db`, then `audio/<name>`, then `recordings/<name>`. Used by the
     * folder-style backup (see /api/backup-manifest and /backup/file): the client pulls
     * these one at a time into a timestamped folder rather than downloading a single zip
     * the device has to build (and store a second copy of) first.
     */
    fun backupFiles(): LinkedHashMap<String, File> {
        val map = LinkedHashMap<String, File>()
        map["songs.db"] = dbFile()
        audioDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.forEach {
            map["audio/${it.name}"] = it
        }
        recordingsDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }?.forEach {
            map["recordings/${it.name}"] = it
        }
        return map
    }

    /** The manifest a folder backup starts from: a stamp plus every file and its size. */
    fun backupManifest(): JSONObject {
        localDatabase.checkpoint() // flush the WAL so the songs.db the client pulls is current
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val files = JSONArray()
        backupFiles().forEach { (path, file) ->
            files.put(JSONObject().put("path", path).put("bytes", file.length()))
        }
        return JSONObject()
            .put("app", "songerizer")
            .put("createdAt", stamp)
            .put("files", files)
    }

    /**
     * Resolves one backup-relative path (as listed by [backupManifest]) to its file, or
     * null if that path isn't part of a backup. Only exact keys from [backupFiles] match,
     * so `../`-style paths can't escape.
     */
    fun backupFile(path: String): File? = backupFiles()[path]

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
            replace(audioDir, stagedAudio)
        } else {
            stagedAudio.deleteRecursively()
        }
        if (sawRecordings) {
            replace(recordingsDir, stagedRecordings)
        } else {
            stagedRecordings.deleteRecursively()
        }

        // Replace the db file. The app's open connection keeps the old inode until the
        // process is killed (which the caller does right after this returns); deleting the
        // stale -wal/-shm here stops the next launch replaying them onto the new file.
        val db = dbFile()
        replace(db, newDb)
        File(filesDir, "songs.db-wal").delete()
        File(filesDir, "songs.db-shm").delete()

        return buildString {
            append("Restored songs.db")
            if (sawAudio) append(" + audio")
            if (sawRecordings) append(" + recordings")
            append(". Prior state saved as ").append(snapshotName).append(".")
        }
    }

    /** Swaps [staged] in for [current], putting [current] back if the swap fails. */
    private fun replace(current: File, staged: File) {
        val old = File(current.parentFile, "${current.name}.old").apply { deleteRecursively() }
        if (current.exists() && !current.renameTo(old)) {
            throw IOException("couldn't move the current ${current.name} aside")
        }
        if (!staged.renameTo(current)) {
            old.renameTo(current)
            throw IOException("couldn't put the restored ${current.name} in place")
        }
        old.deleteRecursively()
    }

    // --- folder-style restore (files pushed one at a time, no zip) --------------

    /** Wipes any half-finished staging and starts a fresh folder restore. */
    fun beginFolderRestore() {
        restoreStagingDir.deleteRecursively()
        restoreStagingDir.mkdirs()
    }

    /**
     * The validated on-disk destination for one staged restore file. [path] must be exactly
     * `songs.db`, `audio/<name>` or `recordings/<name>` -- the same keys [backupFiles] emits;
     * nested subdirs and `../` escapes are rejected. Parent dirs are created. The caller
     * streams the request body into the returned file, then calls [commitFolderRestore].
     */
    fun restoreStagingTarget(path: String): File {
        val ok = path == "songs.db" ||
            ((path.startsWith("audio/") || path.startsWith("recordings/")) &&
                path.count { it == '/' } == 1 && !path.endsWith("/"))
        require(ok) { "not a restorable path: $path" }

        val root = restoreStagingDir.canonicalFile
        val target = File(root, path).canonicalFile
        require(target.path.startsWith(root.path + File.separator)) { "bad restore path: $path" }
        target.parentFile?.mkdirs()
        return target
    }

    /**
     * Finishes a folder restore staged via [restoreStagingTarget]: swaps in the staged
     * songs.db (required) plus the staged audio/ and recordings/ folders (only if any files
     * were staged for them). The caller ends the process right after.
     *
     * Unlike [restoreFromZip], this does *not* snapshot the current library first: a folder
     * restore is fed from a copy that already lives on the PC, and zipping the whole audio
     * set to cache just to throw it away would defeat the point of the file-at-a-time route.
     */
    fun commitFolderRestore(): String {
        val stagedDb = File(restoreStagingDir, "songs.db")
        require(stagedDb.exists() && stagedDb.length() > 0L) {
            "no songs.db was uploaded -- nothing to restore"
        }
        val stagedAudio = File(restoreStagingDir, "audio")
        val stagedRecordings = File(restoreStagingDir, "recordings")
        val sawAudio = stagedAudio.isDirectory && stagedAudio.listFiles()?.any { it.isFile } == true
        val sawRecordings = stagedRecordings.isDirectory && stagedRecordings.listFiles()?.any { it.isFile } == true

        if (sawAudio) replace(audioDir, stagedAudio)
        if (sawRecordings) replace(recordingsDir, stagedRecordings)

        val db = dbFile()
        replace(db, stagedDb)
        File(filesDir, "songs.db-wal").delete()
        File(filesDir, "songs.db-shm").delete()

        restoreStagingDir.deleteRecursively()

        return buildString {
            append("Restored songs.db")
            if (sawAudio) append(" + audio")
            if (sawRecordings) append(" + recordings")
            append(".")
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
