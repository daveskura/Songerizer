package com.songerizer.data.repository

import com.songerizer.data.local.LocalDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class StatsRepository(private val localDatabase: LocalDatabase) {

    suspend fun getSongCount(): Int = withContext(Dispatchers.IO) {
        localDatabase.database.rawQuery("SELECT COUNT(*) FROM songs", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }
}
