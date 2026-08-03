# -*- coding: utf-8 -*-
"""
One-time setup script: adds full-text search to the existing `songs` table
in both MySQL and SQLite.

MySQL:  adds a native FULLTEXT index on (title, artist, content).
SQLite: creates an external-content FTS5 virtual table (songs_fts) that
		mirrors (title, artist, content), plus triggers so it stays in
		sync automatically whenever songs are inserted/updated/deleted.

Safe to re-run: it checks whether the index / virtual table already exists
before creating it.

Requirements:
	pip install mysql-connector-python python-dotenv
	(sqlite3 is built into Python)

Usage:
	update SQLITE_DB_PATH below (or set the SQLITE_DB_PATH env var)
	python setup_fts_search.py
"""

import os
import sqlite3
import mysql.connector
from dotenv import load_dotenv

load_dotenv()

DB_CONFIG = {
	"host": os.getenv("MYSQL_HOST", "localhost"),
	"user": os.getenv("MYSQL_USER", "root"),
	"password": os.getenv("MYSQL_PASSWORD"),
	"database": os.getenv("MYSQL_DATABASE"),
}

SQLITE_DB_PATH = os.getenv("SQLITE_DB", "songs.db")


def setup_mysql_fts():
	conn = mysql.connector.connect(**DB_CONFIG)
	cur = conn.cursor()

	cur.execute("""
		SELECT COUNT(*) FROM information_schema.STATISTICS
		WHERE table_schema = %s AND table_name = 'songs' AND index_name = 'ft_songs';
	""", (DB_CONFIG["database"],))
	exists = cur.fetchone()[0] > 0

	if exists:
		print("[MySQL] FULLTEXT index 'ft_songs' already exists - skipping.")
	else:
		print("[MySQL] Creating FULLTEXT index 'ft_songs' on (title, artist, content)...")
		cur.execute("ALTER TABLE songs ADD FULLTEXT INDEX ft_songs (title, artist, content);")
		conn.commit()
		print("[MySQL] Done.")

	cur.close()
	conn.close()


def setup_sqlite_fts():
	conn = sqlite3.connect(SQLITE_DB_PATH)
	cur = conn.cursor()

	cur.execute("SELECT name FROM sqlite_master WHERE type='table' AND name='songs_fts';")
	exists = cur.fetchone() is not None

	if exists:
		print("[SQLite] 'songs_fts' virtual table already exists - skipping.")
		conn.close()
		return

	print("[SQLite] Creating FTS5 virtual table 'songs_fts'...")
	cur.execute("""
		CREATE VIRTUAL TABLE songs_fts USING fts5(
			title, artist, content,
			content='songs',
			content_rowid='id'
		);
	""")

	print("[SQLite] Backfilling existing rows...")
	cur.execute("""
		INSERT INTO songs_fts(rowid, title, artist, content)
		SELECT id, title, artist, content FROM songs;
	""")

	print("[SQLite] Creating sync triggers (insert/update/delete)...")
	cur.execute("""
		CREATE TRIGGER songs_ai AFTER INSERT ON songs BEGIN
			INSERT INTO songs_fts(rowid, title, artist, content)
			VALUES (new.id, new.title, new.artist, new.content);
		END;
	""")
	cur.execute("""
		CREATE TRIGGER songs_ad AFTER DELETE ON songs BEGIN
			INSERT INTO songs_fts(songs_fts, rowid, title, artist, content)
			VALUES ('delete', old.id, old.title, old.artist, old.content);
		END;
	""")
	cur.execute("""
		CREATE TRIGGER songs_au AFTER UPDATE ON songs BEGIN
			INSERT INTO songs_fts(songs_fts, rowid, title, artist, content)
			VALUES ('delete', old.id, old.title, old.artist, old.content);
			INSERT INTO songs_fts(rowid, title, artist, content)
			VALUES (new.id, new.title, new.artist, new.content);
		END;
	""")

	conn.commit()
	cur.close()
	conn.close()
	print("[SQLite] Done. songs_fts will now stay in sync automatically.")


if __name__ == "__main__":
	setup_mysql_fts()
	setup_sqlite_fts()
	print("\nFull-text search is set up on both databases.")
