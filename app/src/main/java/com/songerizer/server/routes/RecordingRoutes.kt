package com.songerizer.server.routes

import android.content.Context
import com.songerizer.boostAudioGain
import com.songerizer.computeNormalizingGain
import com.songerizer.data.local.findGuitarAudioFile
import com.songerizer.data.local.guitarAudioFileFor
import com.songerizer.data.local.recordingSlots
import com.songerizer.data.repository.SongRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * `/api/songs/:id/recordings*` and `/api/songs/:id/guitar-track` -- the web equivalent of
 * Recording Studio's take slots and backing-track recorder. The browser records with
 * MediaRecorder (webm/opus, since that's the one format every browser supports) and uploads the
 * raw bytes; [boostAudioGain]/[computeNormalizingGain] (MainActivity.kt, shared verbatim with the
 * native screen) decode via MediaExtractor -- which sniffs the real container rather than
 * trusting a file extension -- and re-encode to AAC/m4a, so the saved file matches exactly what
 * the native recorder would have produced and lands in the same slot-file convention
 * (recordingSlots) other code already expects.
 */
class RecordingRoutes(
    private val context: Context,
    private val songRepository: SongRepository
) {
    fun slotsStatus(id: Int): JSONObject = runBlocking {
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        val slots = recordingSlots(context, song.title, song.artist)
        JSONObject().put(
            "slots",
            JSONArray(slots.mapIndexed { index, file -> JSONObject().put("slot", index + 1).put("exists", file.exists()) })
        )
    }

    /** Boosts [upload] in place into recording slot [slot] for song [id], then deletes [upload]. */
    fun saveSlot(id: Int, slot: Int, upload: File): JSONObject = runBlocking {
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        val slots = recordingSlots(context, song.title, song.artist)
        val destination = slots.getOrNull(slot - 1) ?: throw IllegalArgumentException("no such slot: $slot")
        destination.parentFile?.mkdirs()
        try {
            boostAudioGain(upload, destination, computeNormalizingGain(upload))
        } catch (_: Exception) {
            upload.copyTo(destination, overwrite = true)
        } finally {
            upload.delete()
        }
        JSONObject().put("ok", true)
    }

    fun saveGuitarTrack(id: Int, upload: File): JSONObject = runBlocking {
        val song = songRepository.getById(id) ?: throw IllegalArgumentException("no such song: $id")
        val destination = guitarAudioFileFor(context, song.title, song.artist)
            ?: throw IllegalStateException("can't resolve a file name for this title")
        destination.parentFile?.mkdirs()
        try {
            boostAudioGain(upload, destination, computeNormalizingGain(upload))
        } catch (_: Exception) {
            upload.copyTo(destination, overwrite = true)
        } finally {
            upload.delete()
        }
        JSONObject().put("ok", true).put("hasGuitarTrack", findGuitarAudioFile(context, song.title, song.artist) != null)
    }

    fun slotFile(id: Int, slot: Int): File? = runBlocking {
        val song = songRepository.getById(id) ?: return@runBlocking null
        recordingSlots(context, song.title, song.artist).getOrNull(slot - 1)?.takeIf { it.exists() }
    }
}
