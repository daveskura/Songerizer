package com.songerizer.data.remote

import com.songerizer.data.MySqlConfig
import java.sql.Connection
import java.sql.DriverManager

class MySqlService {
    fun getConnection(): Connection? {
        return try {
            // Explicitly load the MariaDB driver for Android compatibility
            Class.forName("org.mariadb.jdbc.Driver")
            DriverManager.getConnection(
                MySqlConfig.url,
                MySqlConfig.USER,
                MySqlConfig.PASSWORD
            )
        } catch (e: Throwable) {
            // Using Throwable to catch NoClassDefFoundError and other fatal driver issues
            e.printStackTrace()
            null
        }
    }
}
