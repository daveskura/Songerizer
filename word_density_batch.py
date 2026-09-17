"""
Fills in songs.db's word_count/word_density_wpm for every song with a local mp3, using
faster-whisper instead of the app's on-device SpeechRecognizer pass.

Why this exists: the on-device pass (WordDensityDetector.kt) has to feed audio to Android's
SpeechRecognizer at real-time pace (it's built for a live mic, not a file), so it can never go
faster than ~1x realtime, and it's a short-command recognizer, not built for singing over music.
This script has neither constraint -- faster-whisper on a CPU still transcribes several times
faster than realtime, transcribes the *whole* song instead of sampling a few windows, and is a
real ASR model, so it's both faster and more accurate.

Usage:
    python word_density_batch.py --db songs_device.db --audio-dir audio
    python word_density_batch.py --db songs_device.db --limit 5      # try a few first
    python word_density_batch.py --db songs_device.db --model base   # faster, less accurate

Setup (one-time):
    pip install faster-whisper

After a run, push the updated db back to the device:
    adb push songs_device.db /sdcard/Android/data/com.songerizer/files/songs.db
(then reopen the app so it reloads it -- see README's "Backups" section for the general pattern)

Safe to interrupt and rerun: each song is committed to the db as soon as it's transcribed, and
the next run only picks up songs still missing a word_density_wpm.
"""

import argparse
import sqlite3
import sys
import time
from pathlib import Path

from faster_whisper import WhisperModel


def sanitize_title_for_filename(title: str) -> str:
    """Matches AudioFiles.kt's sanitizeTitleForFilename: letters and digits only, case preserved."""
    return "".join(c for c in title if c.isalnum())


def find_audio_file(audio_dir: Path, title: str) -> Path | None:
    sanitized = sanitize_title_for_filename(title)
    if not sanitized:
        return None
    exact = audio_dir / f"{sanitized}.mp3"
    if exact.exists():
        return exact
    # Case-insensitive fallback, same reasoning as AudioFiles.kt's resolveAudioFile: hand-copied
    # files sometimes don't match the sanitized casing exactly.
    target = f"{sanitized}.mp3".lower()
    for candidate in audio_dir.glob("*.mp3"):
        if candidate.name.lower() == target:
            return candidate
    return None


def transcribe_word_count(model: WhisperModel, audio_file: Path) -> tuple[int, float]:
    """Returns (word_count, duration_seconds). vad_filter=True keeps Whisper from hallucinating
    a stray word or two on purely instrumental audio (confirmed via a Classical Gas test: 1
    hallucinated word without the filter, 0 with it)."""
    segments, info = model.transcribe(str(audio_file), beam_size=1, vad_filter=True)
    word_count = sum(len(segment.text.split()) for segment in segments)
    return word_count, info.duration


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--db", type=Path, default=Path("songs_device.db"), help="songs.db to update")
    parser.add_argument("--audio-dir", type=Path, default=Path("audio"), help="folder of song mp3s")
    parser.add_argument("--model", default="small", help="faster-whisper model size (tiny/base/small/medium/...)")
    parser.add_argument("--compute-type", default="int8", help="ctranslate2 compute type (int8 is fastest on CPU)")
    parser.add_argument("--limit", type=int, default=None, help="only process this many songs (for a quick test)")
    args = parser.parse_args()

    sys.stdout.reconfigure(encoding="utf-8")

    if not args.db.exists():
        sys.exit(f"{args.db} not found")
    if not args.audio_dir.is_dir():
        sys.exit(f"{args.audio_dir} not found")

    con = sqlite3.connect(args.db)
    con.row_factory = sqlite3.Row
    cur = con.cursor()
    cur.execute("SELECT id, title FROM songs WHERE word_density_wpm IS NULL ORDER BY title COLLATE NOCASE")
    songs = cur.fetchall()
    if args.limit:
        songs = songs[: args.limit]
    print(f"{len(songs)} song(s) to process (model={args.model}, compute_type={args.compute_type})", flush=True)

    print("Loading model...", flush=True)
    model = WhisperModel(args.model, device="cpu", compute_type=args.compute_type)

    updated = missing_audio = failed = 0
    started = time.time()
    for i, song in enumerate(songs, 1):
        audio_file = find_audio_file(args.audio_dir, song["title"])
        if audio_file is None:
            missing_audio += 1
            print(f"[{i}/{len(songs)}] {song['title']}: no local audio file, skipping", flush=True)
            continue
        try:
            t0 = time.time()
            word_count, duration_seconds = transcribe_word_count(model, audio_file)
            minutes = duration_seconds / 60.0
            wpm = word_count / minutes if minutes > 0 else 0.0
            cur.execute(
                "UPDATE songs SET word_count = ?, word_density_wpm = ? WHERE id = ?",
                (word_count, wpm, song["id"]),
            )
            con.commit()
            updated += 1
            elapsed = time.time() - t0
            print(
                f"[{i}/{len(songs)}] {song['title']}: {word_count} words, {wpm:.1f} wpm "
                f"({elapsed:.1f}s for {duration_seconds:.0f}s audio)",
                flush=True,
            )
        except KeyboardInterrupt:
            print("\nInterrupted -- progress so far is already committed to the db.", flush=True)
            break
        except Exception as e:
            failed += 1
            print(f"[{i}/{len(songs)}] {song['title']}: FAILED ({e})", flush=True)

    total_elapsed = time.time() - started
    print(
        f"\nDone in {total_elapsed / 60:.1f} min. Updated {updated}, "
        f"missing audio {missing_audio}, failed {failed}.",
        flush=True,
    )


if __name__ == "__main__":
    main()
