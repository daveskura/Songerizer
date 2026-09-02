# -*- coding: utf-8 -*-
"""
Improved version of the MiniLM embedding script.

Changes vs. the original:
  1. Strips inline chord notation (e.g. "[C]", "[G7]", "[Am]") before
     embedding - MiniLM wasn't trained on chord markup, so it's just noise
     that dilutes the semantic signal.
  2. Chunks long lyrics into overlapping ~150-word windows instead of
     relying on MiniLM's ~256-token truncation, which silently drops
     everything past the opening lines of longer songs.
  3. Prepends "Title / Artist / Key / Capo" context to every chunk, then
     mean-pools (averages) the chunk embeddings into a single 384-dim
     vector per song, re-normalized to unit length.
  4. Also prepends Genre / Album / Year / Composer / Album artist / Length
     when a song has them (populated via the app's Admin > "Enrich song
     metadata" passes) -- these carry real semantic signal for search. The
     other technical audio properties (bitrate, sample rate, channels, file
     size) and catalog-position fields (track/disc number) are deliberately
     left out of the embedded text; they're not descriptive of a song's
     content.

Storage format is unchanged - still one 384-float vector per song in
song_vectors - so this is a drop-in replacement, just re-run with --force
to replace the existing embeddings with improved ones.

Requirements:
    pip install sentence-transformers sqlite-vec python-dotenv numpy

Usage:
    python pop_embeddings_all-MiniLM-L6-v2.py --force
"""

import os
import re
import sys
import sqlite3
import numpy as np
import sqlite_vec
from sentence_transformers import SentenceTransformer
from dotenv import load_dotenv, find_dotenv

# Resolved explicitly (rather than relying on cwd) so SQLITE_DB below resolves
# next to the .env file no matter what directory this script is run from.
_dotenv_path = find_dotenv()
load_dotenv(_dotenv_path)

_sqlite_db_raw = os.getenv("SQLITE_DB", "songs.db")
if os.path.isabs(_sqlite_db_raw) or not _dotenv_path:
    SQLITE_DB_PATH = _sqlite_db_raw
else:
    SQLITE_DB_PATH = os.path.join(os.path.dirname(_dotenv_path), _sqlite_db_raw)
MODEL_NAME = "all-MiniLM-L6-v2"
EMBED_DIM = 384
CHUNK_SIZE_WORDS = 150
CHUNK_OVERLAP_WORDS = 30

CHORD_PATTERN = re.compile(r"\[[^\]]*\]")  # matches [C], [G7], [Am7], etc.


def strip_chords(text):
    """Remove inline chord markup like [C] [G7] [Am] from lyrics/chord sheets."""
    cleaned = CHORD_PATTERN.sub("", text)
    cleaned = re.sub(r"[ \t]{2,}", " ", cleaned)      # collapse leftover gaps
    cleaned = re.sub(r"\n{3,}", "\n\n", cleaned)      # collapse excess blank lines
    return cleaned.strip()


def chunk_words(text, chunk_size=CHUNK_SIZE_WORDS, overlap=CHUNK_OVERLAP_WORDS):
    """Split text into overlapping word-count windows so long lyrics aren't truncated."""
    words = text.split()
    if len(words) <= chunk_size:
        return [text] if text else []

    chunks = []
    start = 0
    while start < len(words):
        end = start + chunk_size
        chunks.append(" ".join(words[start:end]))
        if end >= len(words):
            break
        start = end - overlap
    return chunks


def format_duration(duration_ms):
    total_seconds = int(duration_ms) // 1000
    return f"{total_seconds // 60}:{total_seconds % 60:02d}"


def build_header(song):
    # Keep this in lockstep with MiniLmEmbedder.buildSongHeader (same fields, same order) in
    # app/src/main/java/com/songerizer/ml/MiniLmEmbedder.kt, so on-device and offline-batch
    # embeddings land in the same vector space.
    lines = [f"Title: {song['title']}"]
    if song["artist"]:
        lines.append(f"Artist: {song['artist']}")
    if song["song_key"]:
        lines.append(f"Key: {song['song_key']}")
    if song["capo"]:
        lines.append(f"Capo: {song['capo']}")
    if song["genre"]:
        lines.append(f"Genre: {song['genre']}")
    if song["album"]:
        lines.append(f"Album: {song['album']}")
    if song["year"]:
        lines.append(f"Year: {song['year']}")
    if song["composer"]:
        lines.append(f"Composer: {song['composer']}")
    if song["album_artist"] and song["album_artist"].lower() != (song["artist"] or "").lower():
        lines.append(f"Album artist: {song['album_artist']}")
    if song["duration_ms"]:
        lines.append(f"Length: {format_duration(song['duration_ms'])}")
    return "\n".join(lines)


def build_chunks_for_song(song):
    """Return a list of text chunks to embed for this song (always at least 1)."""
    header = build_header(song)
    lyrics_clean = strip_chords(song["content"] or "")

    if not lyrics_clean:
        return [header]

    lyric_chunks = chunk_words(lyrics_clean)
    return [f"{header}\nLyrics excerpt:\n{c}" for c in lyric_chunks]


def embed_song(model, song):
    """Embed all chunks for a song and mean-pool into one normalized vector."""
    chunks = build_chunks_for_song(song)
    chunk_vectors = model.encode(chunks, normalize_embeddings=True)

    mean_vector = np.mean(chunk_vectors, axis=0)
    norm = np.linalg.norm(mean_vector)
    if norm > 0:
        mean_vector = mean_vector / norm

    return mean_vector.tolist()


def connect_with_vec(db_path):
    if not os.path.exists(db_path):
        print(f"ERROR: no database file found at '{db_path}'.")
        print("Set the SQLITE_DB_PATH env var (or .env entry) to your real songs.db path.")
        sys.exit(1)

    conn = sqlite3.connect(db_path)
    conn.row_factory = sqlite3.Row
    conn.enable_load_extension(True)
    sqlite_vec.load(conn)
    conn.enable_load_extension(False)

    table_check = conn.execute(
        "SELECT name FROM sqlite_master WHERE type='table' AND name='songs';"
    ).fetchone()
    if table_check is None:
        print(f"ERROR: '{db_path}' does not contain a 'songs' table.")
        sys.exit(1)

    return conn


def ensure_vector_table(conn):
    conn.execute(f"""
        CREATE VIRTUAL TABLE IF NOT EXISTS song_vectors USING vec0(
            song_id INTEGER PRIMARY KEY,
            embedding FLOAT[{EMBED_DIM}]
        );
    """)
    conn.commit()


def get_already_embedded_ids(conn):
    rows = conn.execute("SELECT song_id FROM song_vectors;").fetchall()
    return {row["song_id"] for row in rows}


def main():
    force = "--force" in sys.argv

    print(f"Loading model '{MODEL_NAME}'...")
    model = SentenceTransformer(MODEL_NAME)

    conn = connect_with_vec(SQLITE_DB_PATH)
    ensure_vector_table(conn)

    already_embedded = set() if force else get_already_embedded_ids(conn)
    if not force:
        print(f"{len(already_embedded)} song(s) already have embeddings - these will be skipped.")
        print("(Pass --force to re-embed everything with the improved chunking/chord-stripping.)")

    songs = conn.execute(
        "SELECT id, title, artist, song_key, capo, content, genre, album, year, composer, "
        "album_artist, duration_ms FROM songs;"
    ).fetchall()
    to_embed = [s for s in songs if force or s["id"] not in already_embedded]

    print(f"Found {len(songs)} song(s) total; {len(to_embed)} to embed.")

    embedded = 0
    for i, song in enumerate(to_embed, 1):
        print(f"[{i}/{len(to_embed)}] Embedding: {song['title']}")
        try:
            vector = embed_song(model, song)
            vector_bytes = sqlite_vec.serialize_float32(vector)

            if force:
                conn.execute("DELETE FROM song_vectors WHERE song_id = ?;", (song["id"],))
            conn.execute(
                "INSERT INTO song_vectors (song_id, embedding) VALUES (?, ?);",
                (song["id"], vector_bytes),
            )
            conn.commit()
            embedded += 1
        except Exception as e:
            print(f"    ERROR embedding '{song['title']}': {e}")

    conn.close()
    print(f"Done. Embedded {embedded} song(s); skipped {len(songs) - len(to_embed)} already done.")


if __name__ == "__main__":
    main()
