#!/usr/bin/env python3
"""One-off migration: load songerizer.ddl (a MySQL data dump) into a local SQLite file.

songerizer.ddl is a data-only mysqldump -- INSERT statements only, no CREATE
TABLE, no audio blobs -- for the `songs` and `sets` tables. This script parses
those INSERT statements directly (no network/MySQL connection required) and
writes the rows into a SQLite database with a matching schema. The
songs.audio_url/audio_file/audio_data/audio_mime columns are dropped: the app
doesn't read them, and this dump doesn't contain blob data anyway.

Usage:
    python3 scripts/migrate_ddl_to_sqlite.py [--ddl PATH] [--output PATH]
"""

from __future__ import annotations

import argparse
import re
import sqlite3
import sys
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
PROJECT_ROOT = SCRIPT_DIR.parent
DEFAULT_DDL = PROJECT_ROOT / "songerizer.ddl"
DEFAULT_OUTPUT = PROJECT_ROOT / "app" / "src" / "main" / "assets" / "songerizer.db"

# Column order as it appears in the `songs` / `sets` INSERT tuples (source dump order).
SONGS_DUMP_COLUMNS = [
    "id", "title", "artist", "song_key", "capo", "rank", "content", "audio_url",
    "created_at", "updated_at", "sync_status", "youtube_url", "audio_file",
    "audio_data", "audio_mime", "last_viewed",
]
SETS_DUMP_COLUMNS = [
    "id", "name", "song_title", "set_order", "created_at", "sync_status", "song_id",
]

# Columns actually kept in SQLite (drops the audio_* blob/url columns for songs).
SONGS_KEEP_COLUMNS = [
    "id", "title", "artist", "song_key", "capo", "rank", "content",
    "created_at", "updated_at", "sync_status", "youtube_url", "last_viewed",
]

SQLITE_SCHEMA = """
CREATE TABLE songs (
    id INTEGER PRIMARY KEY,
    title TEXT NOT NULL UNIQUE,
    artist TEXT,
    song_key TEXT,
    capo TEXT,
    rank TEXT,
    content TEXT,
    created_at TEXT,
    updated_at TEXT,
    sync_status TEXT,
    youtube_url TEXT,
    last_viewed TEXT
);

CREATE TABLE sets (
    id INTEGER PRIMARY KEY,
    name TEXT NOT NULL,
    song_title TEXT,
    set_order INTEGER,
    created_at TEXT,
    sync_status TEXT,
    song_id INTEGER
);
"""

INSERT_LINE_RE = re.compile(r"^INSERT INTO `(\w+)` VALUES\s*(.*);\s*$")

_UNESCAPE_MAP = {
    "0": "\0", "'": "'", '"': '"', "b": "\b", "n": "\n",
    "r": "\r", "t": "\t", "Z": "\x1a", "\\": "\\",
}


def split_top_level(s: str, sep: str = ",") -> list[str]:
    """Split on `sep` at paren-depth 0, respecting '...' strings with backslash escapes."""
    parts: list[str] = []
    current: list[str] = []
    depth = 0
    in_string = False
    esc = False
    for ch in s:
        if esc:
            current.append(ch)
            esc = False
        elif in_string:
            current.append(ch)
            if ch == "\\":
                esc = True
            elif ch == "'":
                in_string = False
        else:
            if ch == "'":
                in_string = True
                current.append(ch)
            elif ch == "(":
                depth += 1
                current.append(ch)
            elif ch == ")":
                depth -= 1
                current.append(ch)
            elif ch == sep and depth == 0:
                parts.append("".join(current))
                current = []
            else:
                current.append(ch)
    parts.append("".join(current))
    return parts


def unescape_string(literal: str) -> str:
    body = literal[1:-1]  # strip surrounding quotes
    out: list[str] = []
    i = 0
    while i < len(body):
        ch = body[i]
        if ch == "\\" and i + 1 < len(body):
            out.append(_UNESCAPE_MAP.get(body[i + 1], body[i + 1]))
            i += 2
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def parse_value(token: str):
    token = token.strip()
    if token == "NULL":
        return None
    if token.startswith("'"):
        return unescape_string(token)
    if re.fullmatch(r"-?\d+", token):
        return int(token)
    return token


def parse_row_tuples(values_str: str, expected_len: int) -> list[list]:
    """values_str is everything after VALUES, e.g. "(1,'a'),(2,'b')" -- one or more rows."""
    rows = []
    for tuple_str in split_top_level(values_str.strip()):
        tuple_str = tuple_str.strip()
        if tuple_str.startswith("("):
            tuple_str = tuple_str[1:]
        if tuple_str.endswith(")"):
            tuple_str = tuple_str[:-1]
        values = [parse_value(v) for v in split_top_level(tuple_str)]
        if len(values) != expected_len:
            raise ValueError(f"expected {expected_len} values, got {len(values)}: {values}")
        rows.append(values)
    return rows


def load_rows(ddl_path: Path) -> dict[str, list[list]]:
    rows: dict[str, list[list]] = {"songs": [], "sets": []}
    expected_len = {"songs": len(SONGS_DUMP_COLUMNS), "sets": len(SETS_DUMP_COLUMNS)}
    with ddl_path.open("r", encoding="utf-8", errors="replace") as f:
        for line_num, line in enumerate(f, start=1):
            match = INSERT_LINE_RE.match(line.strip())
            if not match:
                continue
            table, values_str = match.group(1), match.group(2)
            if table not in rows:
                continue
            try:
                rows[table].extend(parse_row_tuples(values_str, expected_len[table]))
            except Exception as e:
                raise ValueError(f"Failed to parse {table} row at line {line_num}: {e}") from e
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ddl", type=Path, default=DEFAULT_DDL, help=f"Path to the dump file (default: {DEFAULT_DDL})")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help=f"Path to write the SQLite file (default: {DEFAULT_OUTPUT})")
    args = parser.parse_args()

    rows = load_rows(args.ddl)

    args.output.parent.mkdir(parents=True, exist_ok=True)
    if args.output.exists():
        args.output.unlink()

    conn = sqlite3.connect(args.output)
    conn.executescript(SQLITE_SCHEMA)

    keep_indices = [SONGS_DUMP_COLUMNS.index(c) for c in SONGS_KEEP_COLUMNS]
    songs_values = [[row[i] for i in keep_indices] for row in rows["songs"]]
    conn.executemany(
        f"INSERT INTO songs ({', '.join(SONGS_KEEP_COLUMNS)}) "
        f"VALUES ({', '.join('?' for _ in SONGS_KEEP_COLUMNS)})",
        songs_values,
    )
    conn.executemany(
        f"INSERT INTO sets ({', '.join(SETS_DUMP_COLUMNS)}) "
        f"VALUES ({', '.join('?' for _ in SETS_DUMP_COLUMNS)})",
        rows["sets"],
    )

    conn.commit()
    conn.close()

    print(f"Migrated {len(rows['songs'])} songs and {len(rows['sets'])} sets -> {args.output}")


if __name__ == "__main__":
    sys.exit(main())
