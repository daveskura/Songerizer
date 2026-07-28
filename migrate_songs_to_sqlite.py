#!/usr/bin/env python3
"""
Migrate songs table from MySQL to SQLite
"""
import sqlite3
import os
import mysql.connector
from mysql.connector import Error as MySQLError
from dotenv import load_dotenv

# Load environment variables from .env file
load_dotenv()

# MySQL connection config from environment
MYSQL_CONFIG = {
    "host": os.getenv("MYSQL_HOST", "localhost"),
    "user": os.getenv("MYSQL_USER", "root"),
    "password": os.getenv("MYSQL_PASSWORD"),
    "database": os.getenv("MYSQL_DATABASE"),
}

SQLITE_DB = os.getenv("SQLITE_DB", "songs.db")


def create_sqlite_table(cursor):
    """Create songs table in SQLite"""
    cursor.execute("""
        CREATE TABLE IF NOT EXISTS songs (
            id INTEGER PRIMARY KEY,
            title TEXT NOT NULL UNIQUE,
            artist TEXT,
            song_key TEXT,
            capo TEXT,
            rank TEXT,
            content TEXT,
            audio_url TEXT,
            created_at TIMESTAMP,
            updated_at TIMESTAMP,
            sync_status TEXT DEFAULT 'synced',
            youtube_url TEXT,
            last_viewed TIMESTAMP
        )
    """)


def migrate_data():
    """Migrate songs from MySQL to SQLite"""
    try:
        # Connect to MySQL
        mysql_conn = mysql.connector.connect(**MYSQL_CONFIG)
        mysql_cursor = mysql_conn.cursor(dictionary=True)

        # Connect to SQLite
        sqlite_conn = sqlite3.connect(SQLITE_DB)
        sqlite_cursor = sqlite_conn.cursor()

        # Create table in SQLite
        create_sqlite_table(sqlite_cursor)

        # Fetch all rows from MySQL
        mysql_cursor.execute("SELECT * FROM songs")
        rows = mysql_cursor.fetchall()
        print(f"Found {len(rows)} rows to migrate")

        # Insert into SQLite
        for i, row in enumerate(rows, 1):
            sqlite_cursor.execute("""
                INSERT INTO songs (
                    id, title, artist, song_key, capo, rank, content,
                    audio_url, created_at, updated_at, sync_status,
                    youtube_url, last_viewed
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, (
                row['id'],
                row['title'],
                row['artist'],
                row['song_key'],
                row['capo'],
                row['rank'],
                row['content'],
                row['audio_url'],
                row['created_at'],
                row['updated_at'],
                row['sync_status'],
                row['youtube_url'],
                row['last_viewed'],
            ))

            if i % 100 == 0:
                print(f"Inserted {i} rows...")

        # Commit and close
        sqlite_conn.commit()
        print(f"\nSuccessfully migrated {len(rows)} rows!")

        mysql_cursor.close()
        mysql_conn.close()
        sqlite_cursor.close()
        sqlite_conn.close()

    except MySQLError as err:
        if err.errno == 2003:
            print("Error: Can't connect to MySQL server. Check your host/credentials.")
        elif err.errno == 1045:
            print("Error: Access denied. Check your MySQL username/password.")
        else:
            print(f"MySQL Error: {err}")
    except sqlite3.Error as err:
        print(f"SQLite Error: {err}")
    except Exception as err:
        print(f"Error: {err}")


if __name__ == "__main__":
    migrate_data()
