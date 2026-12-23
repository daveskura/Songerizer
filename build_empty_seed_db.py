#!/usr/bin/env python3
"""
Builds app/src/distribution/assets/songs.db -- an empty, schema-correct
songs.db for the "distribution" build variant (see app/build.gradle.kts),
the version of the app meant to be shared with other people with none of
this library's songs, playlists, or embeddings in it.

Starts from a copy of the real repo-root songs.db (never touched itself)
so the songs/songs_fts/song_vectors schema is byte-exact with what the app
actually ships today, then deletes all the data and drops the app-managed
tables LocalDatabase.kt recreates on its own (see its ensurePlaylistSchema/
ensureSavedFrequenciesSchema).

Usage: python build_empty_seed_db.py
"""
import shutil
import sqlite3
import sqlite_vec

SOURCE = "songs.db"
DEST = "app/src/distribution/assets/songs.db"

shutil.copyfile(SOURCE, DEST)

conn = sqlite3.connect(DEST)
conn.enable_load_extension(True)
sqlite_vec.load(conn)
conn.enable_load_extension(False)

conn.executescript("""
    DELETE FROM songs;          -- cascades to songs_fts via the songs_ad trigger
    -- Deleting rows leaves their words behind in the search index; rebuild it from the now-empty table.
    INSERT INTO songs_fts(songs_fts) VALUES('rebuild');
    DELETE FROM song_vectors;
    DROP TABLE IF EXISTS mp3_files;       -- legacy scan table, unused by the app
    DROP TABLE IF EXISTS playlist_songs;  -- app-managed; LocalDatabase recreates on open
    DROP TABLE IF EXISTS playlists;
    DELETE FROM sqlite_sequence;
    VACUUM;
""")

song_count = conn.execute("SELECT COUNT(*) FROM songs").fetchone()[0]
vector_count = conn.execute("SELECT COUNT(*) FROM song_vectors").fetchone()[0]
# An empty FTS5 index is exactly two bookkeeping rows; more means leftover song/lyric text.
fts_rows = conn.execute("SELECT COUNT(*) FROM songs_fts_data").fetchone()[0]
tables = {row[0] for row in conn.execute(
    "SELECT name FROM sqlite_master WHERE type IN ('table', 'trigger')"
)}
conn.close()

required = {"songs", "songs_fts", "songs_ai", "songs_ad", "songs_au", "song_vectors"}
missing = required - tables
if missing:
    raise SystemExit(f"missing expected schema objects after cleanup: {missing}")

if song_count or vector_count or fts_rows > 2:
    raise SystemExit(f"not empty: {song_count} songs, {vector_count} vectors, {fts_rows} search index rows")

print(f"Wrote {DEST}: {song_count} songs, {vector_count} vectors, tables={sorted(tables)}")
