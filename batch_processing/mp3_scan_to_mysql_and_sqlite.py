# -*- coding: utf-8 -*-
"""
Scan a folder of MP3 files, extract metadata, and store it in both a MySQL
table and a matching SQLite database (songs.db), so the two stay in sync.

Safe to re-run any time new files are added: it checks which filepaths are
already in the MySQL table first and only scans/inserts files it hasn't seen
before. Existing rows are left untouched (no re-scan, no tempo re-detection).
New rows are written to MySQL and SQLite in the same pass.

Requirements:
	pip install mutagen mysql-connector-python
	# Optional, only needed if you want tempo/BPM detection:
	pip install librosa soundfile

Usage:
	update FOLDER_TO_SCAN = /dave/git/Songerizer/audio
	update SQLITE_DB_PATH to point at your songs.db (or set SQLITE_DB_PATH env var)
	python mp3_scan_to_mysql_and_sqlite.py

	# To force re-scanning of ALL files (e.g. re-run tempo detection on
	# everything), pass --force:
	python mp3_scan_to_mysql_and_sqlite.py --force
"""

import os
import sys
import sqlite3
import mysql.connector
from mutagen.mp3 import MP3
from mutagen.id3 import ID3, ID3NoHeaderError
from dotenv import load_dotenv, find_dotenv

# ---- Set this to True if you want BPM/tempo detection (slower, requires librosa) ----
DETECT_TEMPO = True
FOLDER_TO_SCAN = '/dave/Guitarzan/static/audio'

# Load environment variables from .env file. Resolved explicitly (rather than
# relying on cwd) so SQLITE_DB below resolves next to the .env file no matter
# what directory this script is run from.
_dotenv_path = find_dotenv()
load_dotenv(_dotenv_path)

# MySQL connection config from environment
DB_CONFIG = {
	"host": os.getenv("MYSQL_HOST", "localhost"),
	"user": os.getenv("MYSQL_USER", "root"),
	"password": os.getenv("MYSQL_PASSWORD"),
	"database": os.getenv("MYSQL_DATABASE"),
}

# Path to the SQLite database that should mirror the MySQL table. SQLITE_DB in
# .env is a relative filename, so resolve it against the .env file's directory
# rather than the current working directory.
_sqlite_db_raw = os.getenv("SQLITE_DB", "songs.db")
if os.path.isabs(_sqlite_db_raw) or not _dotenv_path:
	SQLITE_DB_PATH = _sqlite_db_raw
else:
	SQLITE_DB_PATH = os.path.join(os.path.dirname(_dotenv_path), _sqlite_db_raw)


CREATE_TABLE_SQL = """
CREATE TABLE IF NOT EXISTS mp3_files (
	id INT AUTO_INCREMENT PRIMARY KEY,
	filename VARCHAR(500) NOT NULL,
	filepath VARCHAR(1000) NOT NULL,
	title VARCHAR(255),
	artist VARCHAR(255),
	album VARCHAR(255),
	genre VARCHAR(100),
	year VARCHAR(10),
	track_number VARCHAR(10),
	duration_seconds FLOAT,
	bitrate_kbps INT,
	sample_rate_hz INT,
	channels INT,
	file_size_bytes BIGINT,
	tempo_bpm FLOAT,
	scanned_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
	UNIQUE KEY unique_filepath (filepath(500))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
"""

INSERT_SQL = """
INSERT INTO mp3_files
	(filename, filepath, title, artist, album, genre, year, track_number,
	 duration_seconds, bitrate_kbps, sample_rate_hz, channels, file_size_bytes, tempo_bpm)
VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
ON DUPLICATE KEY UPDATE
	title=VALUES(title), artist=VALUES(artist), album=VALUES(album),
	genre=VALUES(genre), year=VALUES(year), track_number=VALUES(track_number),
	duration_seconds=VALUES(duration_seconds), bitrate_kbps=VALUES(bitrate_kbps),
	sample_rate_hz=VALUES(sample_rate_hz), channels=VALUES(channels),
	file_size_bytes=VALUES(file_size_bytes), tempo_bpm=VALUES(tempo_bpm);
"""

# ---- SQLite equivalents (kept in sync with the MySQL schema/query above) ----

CREATE_TABLE_SQL_SQLITE = """
CREATE TABLE IF NOT EXISTS mp3_files (
	id INTEGER PRIMARY KEY AUTOINCREMENT,
	filename TEXT NOT NULL,
	filepath TEXT NOT NULL,
	title TEXT,
	artist TEXT,
	album TEXT,
	genre TEXT,
	year TEXT,
	track_number TEXT,
	duration_seconds REAL,
	bitrate_kbps INTEGER,
	sample_rate_hz INTEGER,
	channels INTEGER,
	file_size_bytes INTEGER,
	tempo_bpm REAL,
	scanned_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
	UNIQUE (filepath)
);
"""

INSERT_SQL_SQLITE = """
INSERT INTO mp3_files
	(filename, filepath, title, artist, album, genre, year, track_number,
	 duration_seconds, bitrate_kbps, sample_rate_hz, channels, file_size_bytes, tempo_bpm)
VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
ON CONFLICT(filepath) DO UPDATE SET
	title=excluded.title, artist=excluded.artist, album=excluded.album,
	genre=excluded.genre, year=excluded.year, track_number=excluded.track_number,
	duration_seconds=excluded.duration_seconds, bitrate_kbps=excluded.bitrate_kbps,
	sample_rate_hz=excluded.sample_rate_hz, channels=excluded.channels,
	file_size_bytes=excluded.file_size_bytes, tempo_bpm=excluded.tempo_bpm;
"""


def get_tag(id3, key, default=None):
	"""Safely pull a text frame value out of an ID3 tag object."""
	try:
		frame = id3.get(key)
		if frame is None:
			return default
		return str(frame.text[0]) if hasattr(frame, "text") else str(frame)
	except Exception:
		return default


def detect_tempo(filepath):
	"""Estimate BPM using librosa. Returns None if librosa isn't installed or fails."""
	try:
		import librosa
		import numpy as np
		y, sr = librosa.load(filepath, sr=None, mono=True, duration=60)  # sample first 60s for speed
		tempo, _ = librosa.beat.beat_track(y=y, sr=sr)
		tempo = np.atleast_1d(tempo)  # newer librosa can return a 1-element array instead of a scalar
		return float(tempo[0])
	except ImportError:
		return None
	except Exception as e:
		print(f"	tempo detection failed: {e}")
		return None


def scan_file(filepath):
	audio = MP3(filepath)
	try:
		id3 = ID3(filepath)
	except ID3NoHeaderError:
		id3 = {}

	info = audio.info
	data = {
		"filename": os.path.basename(filepath),
		"filepath": os.path.abspath(filepath),
		"title": get_tag(id3, "TIT2"),
		"artist": get_tag(id3, "TPE1"),
		"album": get_tag(id3, "TALB"),
		"genre": get_tag(id3, "TCON"),
		"year": get_tag(id3, "TDRC"),
		"track_number": get_tag(id3, "TRCK"),
		"duration_seconds": round(info.length, 2),
		"bitrate_kbps": int(info.bitrate / 1000),
		"sample_rate_hz": info.sample_rate,
		"channels": info.channels,
		"file_size_bytes": os.path.getsize(filepath),
		"tempo_bpm": None,
	}

	if DETECT_TEMPO:
		data["tempo_bpm"] = detect_tempo(filepath)

	return data


def get_existing_filepaths(cur):
	"""Return the set of filepaths already stored in the table."""
	cur.execute("SELECT filepath FROM mp3_files;")
	return {row[0] for row in cur.fetchall()}


def main():
	force = "--force" in sys.argv

	# --- MySQL ---
	conn = mysql.connector.connect(**DB_CONFIG)
	cur = conn.cursor()
	cur.execute(CREATE_TABLE_SQL)
	conn.commit()

	# --- SQLite ---
	sqlite_conn = sqlite3.connect(SQLITE_DB_PATH)
	sqlite_cur = sqlite_conn.cursor()
	sqlite_cur.execute(CREATE_TABLE_SQL_SQLITE)
	sqlite_conn.commit()

	# MySQL is treated as the source of truth for "have we scanned this file before"
	existing = set() if force else get_existing_filepaths(cur)
	if not force:
		print(f"{len(existing)} file(s) already in the database - these will be skipped.")

	all_mp3_files = [f for f in os.listdir(FOLDER_TO_SCAN) if f.lower().endswith(".mp3")]

	# Filter down to files not already scanned (unless --force was passed)
	to_scan = []
	for fname in all_mp3_files:
		filepath = os.path.abspath(os.path.join(FOLDER_TO_SCAN, fname))
		if force or filepath not in existing:
			to_scan.append(fname)

	print(f"Found {len(all_mp3_files)} MP3 file(s) in {FOLDER_TO_SCAN}; "
		  f"{len(to_scan)} new file(s) to scan.")

	scanned = 0
	for i, fname in enumerate(to_scan, 1):
		filepath = os.path.join(FOLDER_TO_SCAN, fname)
		print(f"[{i}/{len(to_scan)}] Scanning: {fname}")
		try:
			data = scan_file(filepath)
			row = (
				data["filename"], data["filepath"], data["title"], data["artist"],
				data["album"], data["genre"], data["year"], data["track_number"],
				data["duration_seconds"], data["bitrate_kbps"], data["sample_rate_hz"],
				data["channels"], data["file_size_bytes"], data["tempo_bpm"],
			)

			cur.execute(INSERT_SQL, row)
			conn.commit()

			sqlite_cur.execute(INSERT_SQL_SQLITE, row)
			sqlite_conn.commit()

			scanned += 1
		except Exception as e:
			print(f"	ERROR scanning {fname}: {e}")

	cur.close()
	conn.close()
	sqlite_cur.close()
	sqlite_conn.close()
	print(f"Done. Scanned {scanned} new file(s); skipped {len(all_mp3_files) - len(to_scan)} already in DB.")
	print(f"MySQL database and SQLite database ({SQLITE_DB_PATH}) are now in sync.")


if __name__ == "__main__":
	main()