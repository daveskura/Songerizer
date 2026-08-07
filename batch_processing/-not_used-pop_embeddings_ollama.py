# -*- coding: utf-8 -*-
"""
Generate embeddings for every song in songs.db using a local Ollama model
(nomic-embed-text) and store them in a sqlite-vec virtual table alongside
the song, for use in your Android app's semantic/vector search.

For each song this builds a text block like:

    Title: Wagon Wheel
    Artist: Old Crow Medicine Show
    Key: A
    Capo: 2
    Lyrics:
    Heading down south...

...sends it to Ollama for embedding, and stores the resulting vector in a
`song_vectors` virtual table (vec0), keyed by song id.

Safe to re-run: only songs missing from song_vectors get embedded.

Requirements:
    pip install sqlite-vec requests
    ollama pull nomic-embed-text   (already done)
    ollama must be running locally (ollama serve, or the desktop app)

Usage:
    update SQLITE_DB_PATH below (or set the SQLITE_DB_PATH env var)
    python populate_song_embeddings.py

    # Force re-embedding of every song, e.g. after changing the text
    # template or switching embedding models:
    python populate_song_embeddings.py --force
"""

import os
import sys
import sqlite3
import requests
import sqlite_vec
from dotenv import load_dotenv

load_dotenv()

SQLITE_DB_PATH = os.getenv("SQLITE_DB", "songs.db")

OLLAMA_URL = os.getenv("OLLAMA_URL", "http://localhost:11434/api/embeddings")
EMBED_MODEL = "nomic-embed-text"
EMBED_DIM = 768  # nomic-embed-text output size


def build_document_text(song):
    """Build the text block that gets embedded, from whatever fields exist."""
    lines = [f"Title: {song['title']}"]
    if song["artist"]:
        lines.append(f"Artist: {song['artist']}")
    if song["song_key"]:
        lines.append(f"Key: {song['song_key']}")
    if song["capo"]:
        lines.append(f"Capo: {song['capo']}")
    if song["content"]:
        lines.append(f"Lyrics:\n{song['content']}")
    # nomic-embed-text expects a task prefix - "search_document" for stored text
    return "search_document: " + "\n".join(lines)


def get_embedding(text):
    """Call the local Ollama API to embed a piece of text."""
    resp = requests.post(OLLAMA_URL, json={"model": EMBED_MODEL, "prompt": text}, timeout=60)
    resp.raise_for_status()
    data = resp.json()
    embedding = data.get("embedding")
    if not embedding:
        raise ValueError(f"No embedding returned: {data}")
    if len(embedding) != EMBED_DIM:
        raise ValueError(f"Expected {EMBED_DIM}-dim embedding, got {len(embedding)}")
    return embedding


def connect_with_vec(db_path):
    conn = sqlite3.connect(db_path)
    conn.row_factory = sqlite3.Row
    conn.enable_load_extension(True)
    sqlite_vec.load(conn)
    conn.enable_load_extension(False)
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

    conn = connect_with_vec(SQLITE_DB_PATH)
    ensure_vector_table(conn)

    already_embedded = set() if force else get_already_embedded_ids(conn)
    if not force:
        print(f"{len(already_embedded)} song(s) already have embeddings - these will be skipped.")

    songs = conn.execute("SELECT id, title, artist, song_key, capo, content FROM songs;").fetchall()
    to_embed = [s for s in songs if force or s["id"] not in already_embedded]

    print(f"Found {len(songs)} song(s) total; {len(to_embed)} to embed.")

    embedded = 0
    for i, song in enumerate(to_embed, 1):
        print(f"[{i}/{len(to_embed)}] Embedding: {song['title']}")
        try:
            text = build_document_text(song)
            vector = get_embedding(text)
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
