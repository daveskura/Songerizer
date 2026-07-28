package com.songerizer.data.repository

import com.songerizer.data.remote.MySqlService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class StatsRepository(private val mySqlService: MySqlService) {

    suspend fun getSongCount(): Int = withContext(Dispatchers.IO) {
        val connection = mySqlService.getConnection() ?: return@withContext 0
        var count = 0
        
        try {
            val statement = connection.createStatement()
            val resultSet = statement.executeQuery("SELECT COUNT(*) FROM songs")
            
            if (resultSet.next()) {
                count = resultSet.getInt(1)
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        } finally {
            try {
                connection.close()
            } catch (e: Throwable) {
                e.printStackTrace()
            }
        }
        
        count
    }
}
