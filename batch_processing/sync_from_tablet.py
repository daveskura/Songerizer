# -*- coding: utf-8 -*-
"""
Sync the tablet's Songerizer data (songs.db + MP3s) down into the server:
the MySQL database identified in .env, and Guitarzan's static/audio folder.

The tablet is treated as the source of truth. Every song on the tablet
overwrites the matching row in MySQL (matched by title, which is UNIQUE in
both databases); rows that only exist in MySQL are left untouched (not
deleted) and just reported at the end. Every MP3 the tablet has overwrites
the matching file in static/audio.

How it finds the tablet:
    Uses adb (Android Debug Bridge) rather than a USB file-transfer (MTP)
    mount - MTP's on-device index can lag behind the real filesystem (a file
    just downloaded in the app may not show up over MTP for a while), while
    adb reads the device's filesystem directly.

    One-time setup on the tablet: Settings -> About tablet -> tap "Build
    number" 7 times to unlock Developer options, then Settings -> Developer
    options -> enable "USB debugging". On first connect you'll get an
    on-device prompt to authorize this computer - check "Always allow" and
    tap Allow.

    This script looks for adb on PATH, then under the Android SDK
    (ANDROID_HOME / ANDROID_SDK_ROOT / ~/Android/Sdk). Override with
    --adb-path if needed. If more than one device is connected, pass
    --device-serial to pick one (see `adb devices -l`).

Requirements:
    pip install mysql-connector-python python-dotenv
    ffmpeg (system package, e.g. `apt install ffmpeg`) - the tablet's
    "Download From Internet" feature saves NewPipe's raw YouTube audio
    stream (usually WebM/Opus) under a .mp3 filename with no re-encoding.
    That plays fine on the tablet (Android's player sniffs real content),
    but browsers trust Guitarzan's declared audio/mpeg Content-Type and
    fail to decode it, so this script transcodes anything that isn't
    really MP3 to a real one before copying it to static/audio.

Usage:
    python batch_processing/sync_from_tablet.py              # sync (asks to confirm)
    python batch_processing/sync_from_tablet.py --dry-run    # preview only, no writes
    python batch_processing/sync_from_tablet.py --yes        # skip confirmation prompt
    python batch_processing/sync_from_tablet.py --device-serial 015d2bc289181615
"""

import argparse
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile

import mysql.connector
from dotenv import load_dotenv

# Make sure progress shows up immediately even when stdout isn't a real
# terminal (e.g. piped, or run inside another tool) - without this, output
# can sit buffered for a long time on the slow steps below and the script
# looks hung.
sys.stdout.reconfigure(line_buffering=True)

APP_PACKAGE = "com.songerizer"
REMOTE_FILES_DIR = f"/sdcard/Android/data/{APP_PACKAGE}/files"
REMOTE_AUDIO_DIR = f"{REMOTE_FILES_DIR}/audio"
AUDIO_DEST_DIR = "/dave/Guitarzan/static/audio"

load_dotenv()

DB_CONFIG = {
    "host": os.getenv("MYSQL_HOST", "localhost"),
    "user": os.getenv("MYSQL_USER", "root"),
    "password": os.getenv("MYSQL_PASSWORD"),
    "database": os.getenv("MYSQL_DATABASE"),
}


def sanitize_filename(title):
    """Mirror Guitarzan's app.py sanitize_filename() so names line up with
    what the Flask app (and the tablet app) expect on disk."""
    safe = re.sub(r"[\s']", "", title or "")
    safe = re.sub(r"[^a-zA-Z0-9]", "", safe)
    if len(safe) > 100:
        safe = safe[:100]
    return safe or "unknown"


def find_ffmpeg():
    path = shutil.which("ffmpeg")
    if not path:
        sys.exit(
            "ERROR: ffmpeg not found. Install it (e.g. `apt install ffmpeg`) - "
            "needed to fix up audio the tablet's 'Download From Internet' feature "
            "saves as raw WebM/Opus with a .mp3 extension."
        )
    return path


def is_real_mp3(path):
    result = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=format_name",
         "-of", "default=noprint_wrappers=1:nokey=1", path],
        capture_output=True, text=True,
    )
    return result.returncode == 0 and result.stdout.strip().startswith("mp3")


def transcode_to_mp3(ffmpeg_path, path):
    """The tablet's YouTube-download feature saves NewPipe's raw extracted
    audio stream as-is (usually WebM/Opus) under a .mp3 filename, with no
    re-encoding. Android's player sniffs the real content and plays it fine,
    but Guitarzan serves it with Content-Type: audio/mpeg, which browsers
    trust over the actual bytes and refuse to decode. Re-encode to a real
    MP3 so it plays everywhere."""
    tmp_path = path + ".transcoding"
    result = subprocess.run(
        [ffmpeg_path, "-y", "-v", "error", "-i", path,
         "-codec:a", "libmp3lame", "-q:a", "2", "-f", "mp3", tmp_path],
        capture_output=True, text=True,
    )
    if result.returncode != 0:
        if os.path.exists(tmp_path):
            os.remove(tmp_path)
        print(f"\n  WARNING: couldn't transcode {os.path.basename(path)}: {result.stderr.strip()}")
        return False
    os.replace(tmp_path, path)
    return True


def find_adb(override=None):
    if override:
        if os.path.isfile(override):
            return override
        sys.exit(f"ERROR: no adb found at {override}")

    on_path = shutil.which("adb")
    if on_path:
        return on_path

    for env_var in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root = os.environ.get(env_var)
        if sdk_root:
            candidate = os.path.join(sdk_root, "platform-tools", "adb")
            if os.path.isfile(candidate):
                return candidate

    default_sdk = os.path.expanduser("~/Android/Sdk/platform-tools/adb")
    if os.path.isfile(default_sdk):
        return default_sdk

    sys.exit(
        "ERROR: couldn't find adb. Install Android SDK platform-tools, or "
        "pass --adb-path pointing at the adb binary."
    )


def adb(adb_path, serial, *args, check=True):
    cmd = [adb_path]
    if serial:
        cmd += ["-s", serial]
    cmd += list(args)
    return subprocess.run(cmd, capture_output=True, text=True, check=check)


def find_device(adb_path, serial_override=None):
    result = adb(adb_path, None, "devices", "-l")
    lines = [l for l in result.stdout.splitlines()[1:] if l.strip()]
    devices = [(l.split()[0], l.split()[1]) for l in lines]

    if serial_override:
        match = next((s for s, state in devices if s == serial_override), None)
        if not match:
            sys.exit(f"ERROR: device {serial_override!r} not found in `adb devices`.")
        state = dict(devices)[serial_override]
        if state != "device":
            sys.exit(f"ERROR: device {serial_override!r} is '{state}', not authorized. "
                      f"Check the tablet screen for an authorization prompt.")
        return serial_override

    authorized = [s for s, state in devices if state == "device"]
    unauthorized = [s for s, state in devices if state != "device"]

    if not authorized and unauthorized:
        sys.exit(
            f"ERROR: device(s) connected but not authorized ({', '.join(unauthorized)}).\n"
            "Check the tablet screen for a 'Allow USB debugging?' prompt."
        )
    if not authorized:
        sys.exit(
            "ERROR: no device found. Make sure the tablet is connected via USB, "
            "unlocked, and has USB debugging enabled (Settings -> Developer options)."
        )
    if len(authorized) > 1:
        sys.exit(
            f"ERROR: multiple authorized devices found ({', '.join(authorized)}). "
            "Pass --device-serial to pick one."
        )
    return authorized[0]


def copy_songs_db_locally(adb_path, serial):
    """Pull songs.db (+ -journal, if present) to a local tmp dir."""
    tmp_dir = tempfile.mkdtemp(prefix="songerizer_sync_")
    dst_db = os.path.join(tmp_dir, "songs.db")

    result = adb(adb_path, serial, "pull", f"{REMOTE_FILES_DIR}/songs.db", dst_db, check=False)
    if result.returncode != 0 or not os.path.isfile(dst_db):
        sys.exit(f"ERROR: couldn't pull songs.db from the tablet:\n{result.stderr}")

    adb(adb_path, serial, "pull", f"{REMOTE_FILES_DIR}/songs.db-journal",
        dst_db + "-journal", check=False)  # optional, ignore failure if it doesn't exist

    return dst_db


def load_tablet_songs(local_db_path):
    conn = sqlite3.connect(f"file:{local_db_path}?mode=ro", uri=True)
    conn.row_factory = sqlite3.Row
    cur = conn.cursor()
    cur.execute("""
        SELECT title, artist, song_key, capo, rank, content, youtube_url, last_viewed
        FROM songs
        ORDER BY title
    """)
    rows = [dict(r) for r in cur.fetchall()]
    conn.close()
    return rows


def list_remote_audio_files(adb_path, serial):
    """One round trip to see every filename in the tablet's audio folder."""
    result = adb(adb_path, serial, "shell", f"ls {REMOTE_AUDIO_DIR}")
    return {line.strip() for line in result.stdout.splitlines() if line.strip()}


def sync_audio_files(adb_path, serial, ffmpeg_path, songs, dry_run):
    """Pull every MP3 the tablet has for these songs into AUDIO_DEST_DIR.
    Returns {title: filename} for songs that have audio after this step."""
    remote_files = list_remote_audio_files(adb_path, serial)
    os.makedirs(AUDIO_DEST_DIR, exist_ok=True)

    total = len(songs)
    has_audio = {}
    transcoded = 0
    for i, song in enumerate(songs, 1):
        print(f"\r  pulling tablet audio ({i}/{total})...", end="", flush=True)

        filename = sanitize_filename(song["title"]) + ".mp3"
        if filename not in remote_files:
            continue

        if dry_run:
            print(f"\r  [dry-run] would copy {filename}" + " " * 20)
        else:
            dest_path = os.path.join(AUDIO_DEST_DIR, filename)
            adb(adb_path, serial, "pull", f"{REMOTE_AUDIO_DIR}/{filename}", dest_path)
            if not is_real_mp3(dest_path):
                print(f"\r  transcoding {filename} (not really MP3)..." + " " * 10, end="", flush=True)
                if transcode_to_mp3(ffmpeg_path, dest_path):
                    transcoded += 1
        has_audio[song["title"]] = filename

    print("\r" + " " * 40 + "\r", end="")  # clear the progress line
    print(f"Audio: {len(has_audio)} MP3 file(s) on the tablet "
          f"{'would be ' if dry_run else ''}copied to {AUDIO_DEST_DIR}")
    if transcoded:
        print(f"  ({transcoded} of those were WebM/Opus saved as .mp3 - re-encoded to real MP3)")
    return has_audio


INSERT_SQL = """
INSERT INTO songs
    (title, artist, song_key, capo, `rank`, content, youtube_url, sync_status,
     last_viewed, audio_file)
VALUES (%s, %s, %s, %s, %s, %s, %s, 'synced', %s, %s)
"""

UPDATE_SQL = """
UPDATE songs
SET artist=%s, song_key=%s, capo=%s, `rank`=%s, content=%s, youtube_url=%s,
    sync_status='synced', last_viewed=%s, audio_file=%s, updated_at=CURRENT_TIMESTAMP
WHERE id=%s
"""


def sync_mysql(songs, has_audio, dry_run):
    conn = mysql.connector.connect(**DB_CONFIG)
    cur = conn.cursor()

    cur.execute("SELECT title FROM songs")
    mysql_titles = {row[0] for row in cur.fetchall()}
    tablet_titles = {s["title"] for s in songs}

    total = len(songs)
    inserted, updated = 0, 0
    for i, song in enumerate(songs, 1):
        title = song["title"]
        if not dry_run:
            print(f"\r  syncing MySQL ({i}/{total})...", end="", flush=True)
        filename = has_audio.get(title)
        values = (
            song["artist"], song["song_key"], song["capo"], song["rank"],
            song["content"], song["youtube_url"], song["last_viewed"], filename,
        )

        cur.execute("SELECT id FROM songs WHERE title=%s", (title,))
        row = cur.fetchone()

        if dry_run:
            print(f"  [dry-run] would {'update' if row else 'insert'}: {title}")
            continue

        if row:
            song_id = row[0]
            cur.execute(UPDATE_SQL, values + (song_id,))
            updated += 1
        else:
            cur.execute(INSERT_SQL, (title,) + values)
            song_id = cur.lastrowid
            inserted += 1

        audio_url = f"/api/audio/{song_id}" if filename else None
        cur.execute("UPDATE songs SET audio_url=%s WHERE id=%s", (audio_url, song_id))

    if not dry_run:
        conn.commit()
        print("\r" + " " * 40 + "\r", end="")  # clear the progress line

    missing_from_tablet = sorted(mysql_titles - tablet_titles)

    cur.close()
    conn.close()
    return inserted, updated, missing_from_tablet


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--adb-path", help="Path to the adb binary, if auto-detect fails")
    parser.add_argument("--device-serial", help="Which device to use if more than one is connected (see `adb devices -l`)")
    parser.add_argument("--dry-run", action="store_true", help="Preview what would change without writing anything")
    parser.add_argument("--yes", action="store_true", help="Skip the confirmation prompt")
    args = parser.parse_args()

    adb_path = find_adb(args.adb_path)
    ffmpeg_path = find_ffmpeg()

    print("Looking for the tablet...")
    serial = find_device(adb_path, args.device_serial)
    print(f"Found tablet: {serial}")

    print("Pulling songs.db...")
    local_db_path = copy_songs_db_locally(adb_path, serial)

    songs = load_tablet_songs(local_db_path)
    print(f"Tablet has {len(songs)} song(s).")

    if not args.dry_run and not args.yes:
        answer = input(
            f"\nThis will overwrite matching rows in MySQL database "
            f"'{DB_CONFIG['database']}' on {DB_CONFIG['host']}, and overwrite "
            f"matching MP3s in {AUDIO_DEST_DIR}, using the tablet as the source "
            f"of truth. Continue? [y/N] "
        )
        if answer.strip().lower() not in ("y", "yes"):
            print("Aborted.")
            sys.exit(0)

    has_audio = sync_audio_files(adb_path, serial, ffmpeg_path, songs, args.dry_run)
    inserted, updated, missing_from_tablet = sync_mysql(songs, has_audio, args.dry_run)

    shutil.rmtree(os.path.dirname(local_db_path), ignore_errors=True)

    print("\n" + "=" * 50)
    if args.dry_run:
        print("Dry run complete - no changes were made.")
    else:
        print(f"Sync complete. Inserted {inserted}, updated {updated} song(s) in MySQL.")

    if missing_from_tablet:
        print(f"\n{len(missing_from_tablet)} song(s) exist in MySQL but not on the "
              f"tablet (left untouched, not deleted):")
        for title in missing_from_tablet:
            print(f"    {title}")


if __name__ == "__main__":
    main()
