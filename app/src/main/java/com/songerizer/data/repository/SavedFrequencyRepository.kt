package com.songerizer.data.repository

import com.songerizer.data.local.LocalDatabase
import com.songerizer.data.model.SavedFrequency
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * CRUD over the saved_frequencies table (see LocalDatabase.ensureSavedFrequenciesSchema) --
 * FHz's "save this tone with a comment" list, so a frequency tried today (e.g. "417 Hz --
 * relaxing") can be picked back out of the list on a later visit instead of re-typed from memory.
 */
class SavedFrequencyRepository(private val localDatabase: LocalDatabase) {

    suspend fun getAll(): List<SavedFrequency> = withContext(Dispatchers.IO) {
        val results = mutableListOf<SavedFrequency>()
        localDatabase.database.rawQuery(
            "SELECT id, frequency_hz, comment FROM saved_frequencies ORDER BY frequency_hz ASC, id ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                results.add(
                    SavedFrequency(
                        id = cursor.getInt(cursor.getColumnIndexOrThrow("id")),
                        frequencyHz = cursor.getDouble(cursor.getColumnIndexOrThrow("frequency_hz")),
                        comment = cursor.getString(cursor.getColumnIndexOrThrow("comment")) ?: ""
                    )
                )
            }
        }
        results
    }

    suspend fun save(frequencyHz: Double, comment: String) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL(
            "INSERT INTO saved_frequencies (frequency_hz, comment, created_at) VALUES (?, ?, CURRENT_TIMESTAMP)",
            arrayOf(frequencyHz, comment)
        )
    }

    suspend fun delete(id: Int) = withContext(Dispatchers.IO) {
        localDatabase.database.execSQL("DELETE FROM saved_frequencies WHERE id = ?", arrayOf(id))
    }
}
