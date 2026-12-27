package com.songerizer.admin

import android.database.Cursor
import io.requery.android.database.sqlite.SQLiteDatabase

/** Result of running one statement in the Admin SQL console. */
sealed interface SqlOutcome {
    /** A SELECT / WITH / PRAGMA / EXPLAIN result: [columns] header plus up to [SqlConsole.MAX_ROWS] rows. */
    data class Rows(
        val columns: List<String>,
        val rows: List<List<String?>>,
        val truncated: Boolean
    ) : SqlOutcome

    /** A non-read statement that ran without error. */
    data class Message(val text: String) : SqlOutcome

    /** The statement failed to parse or execute. */
    data class Failure(val text: String) : SqlOutcome
}

/**
 * Runs a single SQL statement against songs.db for the on-device Admin screen. SELECT / WITH /
 * PRAGMA / EXPLAIN come back as a result grid; anything else is executed and reported as a
 * message. Same read/write split as the HTTP server's `/api/query` endpoint (see
 * com.songerizer.server.routes.AdminRoutes) -- this is just the in-process path so the phone
 * can query without a browser attached.
 */
object SqlConsole {
    const val MAX_ROWS = 2000
    private val READ_ONLY_STATEMENTS = setOf("select", "with", "pragma", "explain")

    fun run(db: SQLiteDatabase, sql: String): SqlOutcome {
        val statement = sql.trim().trimEnd(';').trim()
        if (statement.isEmpty()) return SqlOutcome.Failure("Enter a query.")
        return try {
            val head = statement.trimStart('(', ' ', '\n', '\r', '\t').takeWhile { !it.isWhitespace() }.lowercase()
            if (head in READ_ONLY_STATEMENTS) {
                select(db, statement)
            } else {
                db.execSQL(statement)
                SqlOutcome.Message("Statement executed.")
            }
        } catch (e: Exception) {
            SqlOutcome.Failure(e.message ?: "query failed")
        }
    }

    private fun select(db: SQLiteDatabase, sql: String): SqlOutcome {
        db.rawQuery(sql, null).use { c ->
            val columns = (0 until c.columnCount).map { c.getColumnName(it) }
            val rows = ArrayList<List<String?>>()
            var truncated = false
            while (c.moveToNext()) {
                if (rows.size >= MAX_ROWS) {
                    truncated = true
                    break
                }
                rows.add(
                    (0 until c.columnCount).map { i ->
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_BLOB -> "<blob ${c.getBlob(i).size} bytes>"
                            else -> c.getString(i)
                        }
                    }
                )
            }
            return SqlOutcome.Rows(columns, rows, truncated)
        }
    }
}
