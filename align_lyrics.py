"""
Aligns each song's written lyrics (songs.content) to its mp3, giving every lyric word a start/end
time in seconds -- so the lyrics view can highlight the word being sung and scroll to keep it
visible.

How it works:
  1. Tokenize songs.content into lyric words, skipping chords ([G], [Am7]...), tab blocks, and
     section labels (CHORUS:, Verse 2...). Each word keeps its character offsets into content, so
     the app can map a time straight back to a spot in the text it already renders.
  2. Transcribe the mp3 with faster-whisper using word_timestamps=True (what it *heard*, with times).
  3. Align the two word lists with a fuzzy weighted-LCS (dynamic programming): we trust the written
     lyrics for the words and Whisper only for the timing. Lyric words that line up with a heard
     word take its time ("matched"); words in between get times interpolated from the nearest
     matched neighbours.
  4. Save the result as JSON in songs.word_timings (plus a copy in --out-dir). The JSON records a
     fingerprint of the lyrics and the mp3's size, so edited lyrics or replaced audio get
     re-aligned on the next run.

Usage -- tablet plugged in over USB, app open on Admin with "Start server" tapped:
    python align_lyrics.py --watch               # leave running: aligns songs as they change
    python align_lyrics.py                       # one pass over every song that needs it
    python align_lyrics.py --limit 5             # just the next 5, to try it
    python align_lyrics.py --titles "Angie" --report --dry-run   # check one by ear, save nothing
    python align_lyrics.py --titles "Angie" --force --model medium

    The app can now do this itself on the tablet (⏱ "Sync lyrics to audio" in the song editors,
    Admin > Lyric sync) with whisper.cpp, writing the same JSON -- this script remains for bulk
    runs on a faster PC, and for devices/builds without on-device sync. --watch keeps it running:
    editing a song's lyrics, replacing its audio, or tapping ⏱ gets that song re-aligned within a
    minute or so. Add --host <tablet's IP> to do it over Wi-Fi instead of USB.

    Only the word_timings column is written (through the app's SQL endpoint), so it's safe to keep
    using the app while it runs. Ctrl+C anytime; rerunning picks up where it left off.

Against files on this PC instead (e.g. a backup_from_tablet.ps1 folder):
    python align_lyrics.py --local --db backups/<folder>/songs.db --audio-dir backups/<folder>/audio

Setup (one-time): pip install faster-whisper   (same as word_density_batch.py)

Known limits (v1):
  - Alignment is in order. A chorus written once but sung three times matches one of the sung
    copies; the others are skipped.
  - Dense mixes and harmonies lower the match rate. "coverage" in the report is the share of lyric
    words that matched a heard word; below ~40% the timings aren't worth using.
"""

import argparse
import hashlib
import json
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import time
import urllib.parse
import urllib.request
from difflib import SequenceMatcher
from pathlib import Path

CHORD_RE = re.compile(r"\[[^\]]*\]")
SECTION_RE = re.compile(
    r"^\s*[\[(]?\s*(chorus|verse|bridge|intro|outro|solo|pre-?chorus|instrumental|interlude|"
    r"refrain|coda|tag|ending|repeat|riff)\b[^a-z]*([a-z]*\s*\d*)?[\])]?\s*:?\s*$",
    re.IGNORECASE,
)
SECTION_PREFIX_RE = re.compile(r"^\s*(chorus|verse\s*\d*|bridge|refrain|pre-?chorus)\s*:", re.IGNORECASE)
WORD_CHARS = set("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789'’-")
BARE_CHORD_RE = re.compile(r"[A-G][#b]?(m|maj|min|dim|aug|sus|add)?\d*(/[A-G][#b]?)?")
MIN_SIM = 0.7  # word similarity needed to count as a match


# ---------------------------------------------------------------- lyrics tokenizing

def is_tab_line(line: str) -> bool:
    return "---" in line or "|" in line or bool(re.match(r"^\s*[EADGBe]\s*[{|]", line))


def tokenize_lyrics(content: str) -> list[dict]:
    """Returns [{w, s, e, line}] -- the word as written (chords removed), its [s, e) character
    offsets in content, and its 0-based line number. A chord inside a word ("satis[G]fied") is
    skipped over and the word continues."""
    # Offsets are in UTF-16 code units, like the Kotlin and JavaScript strings the app indexes with
    # them (and LyricAlignment.kt produces) -- they differ from Python's code points after an emoji.
    u16 = [0]
    for ch in content:
        u16.append(u16[-1] + (2 if ord(ch) > 0xFFFF else 1))
    words = []
    offset = 0
    for line_no, line in enumerate(content.split("\n")):
        line_start = offset
        offset += len(line) + 1
        if is_tab_line(line) or SECTION_RE.match(CHORD_RE.sub("", line)):
            continue
        skip_to = 0
        m = SECTION_PREFIX_RE.match(line)
        if m:
            skip_to = m.end()
        # Walk the line, treating [...] as invisible.
        line_words = []
        i = skip_to
        cur, cur_start, cur_end = [], None, None
        while i <= len(line):
            ch = line[i] if i < len(line) else " "
            if ch == "[":
                close = line.find("]", i)
                if close != -1:
                    i = close + 1
                    continue
            if ch in WORD_CHARS:
                if cur_start is None:
                    cur_start = i
                cur.append(ch)
                cur_end = i + 1
            elif cur:
                text = "".join(cur).strip("'’-")
                if any(c.isalpha() for c in text) and not re.fullmatch(r"x\d+", text, re.I):
                    line_words.append({"w": text, "s": u16[line_start + cur_start], "e": u16[line_start + cur_end],
                                       "line": line_no})
                cur, cur_start, cur_end = [], None, None
            i += 1
        # Drop chord-only lines written without brackets ("D7   Am7   G"), and chord tokens with a
        # digit, sharp or slash elsewhere ("D7", "G/B") -- those are never sung words.
        chordish = [w for w in line_words if BARE_CHORD_RE.fullmatch(w["w"])]
        if line_words and len(chordish) * 2 >= len(line_words):
            continue
        words.extend(w for w in line_words
                     if not (BARE_CHORD_RE.fullmatch(w["w"]) and re.search(r"[\d#/]", w["w"])))
    return words


def norm(word: str) -> str:
    return re.sub(r"[^a-z0-9]", "", word.lower())


# ---------------------------------------------------------------- transcription

def transcribe_words(model, audio_file: Path) -> tuple[list[dict], float]:
    segments, info = model.transcribe(
        # No vad_filter: its speech detector discards singing over a band as "not speech" (Brown
        # Eyed Girl went from 0 heard words to 238 without it). Any words Whisper hallucinates in
        # instrumental parts simply fail to match the lyrics, so they do no harm here.
        str(audio_file), beam_size=5, vad_filter=False, word_timestamps=True,
        condition_on_previous_text=False, language="en",
    )
    heard = []
    for seg in segments:
        for w in seg.words or []:
            # Whisper sometimes glues words ("gonna-be"); split so each piece can match.
            for piece in re.split(r"[\s-]+", w.word.strip()):
                if norm(piece):
                    heard.append({"w": piece, "t": round(w.start, 2), "te": round(w.end, 2)})
    return heard, info.duration


# ---------------------------------------------------------------- alignment

def align(lyric_norm: list[str], heard_norm: list[str]) -> list[int | None]:
    """Weighted LCS: picks the in-order pairing of lyric and heard words that maximizes total
    similarity, counting only pairs with similarity >= MIN_SIM. Unpaired words on either side cost
    nothing (unsung written words, sung unwritten repeats, misheard words). Returns, for each lyric
    word, the index of its heard word or None."""
    n, m = len(lyric_norm), len(heard_norm)
    sim_cache: dict[tuple[str, str], float] = {}

    def sim(a: str, b: str) -> float:
        if a == b:
            return 1.0
        key = (a, b)
        if key not in sim_cache:
            sim_cache[key] = SequenceMatcher(None, a, b).ratio()
        return sim_cache[key]

    score = [[0.0] * (m + 1) for _ in range(n + 1)]
    for i in range(1, n + 1):
        a = lyric_norm[i - 1]
        row, prev = score[i], score[i - 1]
        for j in range(1, m + 1):
            best = prev[j] if prev[j] >= row[j - 1] else row[j - 1]
            s = sim(a, heard_norm[j - 1])
            if s >= MIN_SIM and prev[j - 1] + s > best:
                best = prev[j - 1] + s
            row[j] = best

    match: list[int | None] = [None] * n
    i, j = n, m
    while i > 0 and j > 0:
        s = sim(lyric_norm[i - 1], heard_norm[j - 1])
        if s >= MIN_SIM and abs(score[i][j] - (score[i - 1][j - 1] + s)) < 1e-9:
            match[i - 1] = j - 1
            i, j = i - 1, j - 1
        elif score[i][j] == score[i - 1][j]:
            i -= 1
        else:
            j -= 1
    return match


MAX_LINE_SPREAD = 10.0  # seconds a matched word may sit from its line's median before it's dropped
MAX_INTERP_STEP = 1.5   # seconds per word; wider gaps aren't spread evenly (see below)
PACE = 0.4              # assumed seconds per word when placing words next to an anchor


def drop_outliers(lyrics: list[dict], match: list[int | None], heard: list[dict]) -> None:
    """A line is sung within a few seconds, so a matched word far from the median time of its
    line's other matches is almost always a common word ("I", "the") paired with a stray heard
    word elsewhere in the song. Unmatch it."""
    by_line: dict[int, list[int]] = {}
    for k, j in enumerate(match):
        if j is not None:
            by_line.setdefault(lyrics[k]["line"], []).append(k)
    for ks in by_line.values():
        if len(ks) < 3:
            continue
        times = sorted(heard[match[k]]["t"] for k in ks)
        median = times[len(times) // 2]
        for k in ks:
            if abs(heard[match[k]]["t"] - median) > MAX_LINE_SPREAD:
                match[k] = None


def assign_times(lyrics: list[dict], heard: list[dict], match: list[int | None]) -> None:
    """Fills t/te/m on each lyric word: heard times where matched (m=1), otherwise estimated from
    the matched neighbours (m=0). Words before the first or after the last match get no time."""
    for word, j in zip(lyrics, match):
        if j is not None:
            word.update(t=heard[j]["t"], te=heard[j]["te"], m=1)
        else:
            word.update(t=None, te=None, m=0)

    anchors = [k for k, w in enumerate(lyrics) if w["m"]]
    if not anchors:
        return
    # Unmatched words before the first match lead into it; those after the last match follow it.
    first, last = anchors[0], anchors[-1]
    for n, k in enumerate(range(first - 1, -1, -1), 1):
        t = max(0.0, lyrics[first]["t"] - PACE * n)
        lyrics[k].update(t=round(t, 2), te=round(t + PACE, 2))
    for n, k in enumerate(range(last + 1, len(lyrics))):
        t = lyrics[last]["te"] + PACE * n
        lyrics[k].update(t=round(t, 2), te=round(t + PACE, 2))

    for a, b in zip(anchors, anchors[1:]):
        gap = b - a - 1
        if gap == 0:
            continue
        start, end = lyrics[a]["te"], lyrics[b]["t"]
        if end < start:
            end = start
        step = (end - start) / gap
        if step <= MAX_INTERP_STEP:
            for k in range(1, gap + 1):
                t = start + step * (k - 1)
                lyrics[a + k].update(t=round(t, 2), te=round(t + step, 2))
            continue
        # A long gap (instrumental break, or a stretch Whisper missed): spreading words evenly
        # would crawl the highlight through it. Words still on the earlier anchor's line follow it
        # at a normal pace; the rest lead into the later anchor.
        after = [k for k in range(a + 1, b) if lyrics[k]["line"] == lyrics[a]["line"]]
        before = [k for k in range(a + 1, b) if k not in after]
        for n, k in enumerate(after):
            t = start + PACE * n
            lyrics[k].update(t=round(t, 2), te=round(t + PACE, 2))
        for n, k in enumerate(reversed(before), 1):
            t = end - PACE * n
            lyrics[k].update(t=round(t, 2), te=round(t + PACE, 2))


# ---------------------------------------------------------------- reporting

def fmt_time(t: float | None) -> str:
    if t is None:
        return "  --:--.-"
    return f"{int(t // 60):4d}:{t % 60:04.1f}"


def print_report(lyrics: list[dict]) -> None:
    """One line per lyric line: the time of its first timed word, then the words, with unmatched
    (interpolated) words in lowercase brackets so problem spots stand out."""
    by_line: dict[int, list[dict]] = {}
    for w in lyrics:
        by_line.setdefault(w["line"], []).append(w)
    for line_no in sorted(by_line):
        ws = by_line[line_no]
        first_t = next((w["t"] for w in ws if w["t"] is not None), None)
        text = " ".join(w["w"] if w["m"] else f"[{w['w'].lower()}]" for w in ws)
        print(f"  {fmt_time(first_t)}  {text}")


# ---------------------------------------------------------------- song sources

def lyrics_sha(content: str) -> str:
    return hashlib.sha1(content.encode("utf-8")).hexdigest()[:12]


def audio_bases(title: str, artist: str | None) -> list[str]:
    """Same lookup order as AudioFiles.kt's lookupBases: Title_Artist first, then Title."""
    t = "".join(c for c in title if c.isalnum())
    a = "".join(c for c in (artist or "") if c.isalnum())
    bases = [f"{t}_{a}" if a else t, t]
    return [b for i, b in enumerate(bases) if b and b not in bases[:i]]


class SourceUnavailable(Exception):
    """The tablet (or its server) can't be reached right now."""


# The app's "Re-sync lyrics to audio" button adds "resync": true to the song's word_timings JSON
# (SongRepository.requestLyricResync). Matched as text so it works without SQLite's JSON functions.
RESYNC_SQL = "(word_timings LIKE '%\"resync\":true%')"


class LocalSource:
    """A songs.db file plus an audio folder on this PC (e.g. a backup_from_tablet.ps1 folder)."""

    def __init__(self, db: Path, audio_dir: Path):
        if not db.exists():
            sys.exit(f"{db} not found")
        self.con = sqlite3.connect(db)
        self.con.row_factory = sqlite3.Row
        self.audio_dir = audio_dir

    def ensure_column(self) -> None:
        cols = {r["name"] for r in self.con.execute("PRAGMA table_info(songs)")}
        if "word_timings" not in cols:
            self.con.execute("ALTER TABLE songs ADD COLUMN word_timings TEXT")
            self.con.commit()

    def songs(self) -> list[dict]:
        audio_names = {p.name.lower(): p for p in self.audio_dir.glob("*.mp3")} if self.audio_dir.is_dir() else {}
        cols = {r["name"] for r in self.con.execute("PRAGMA table_info(songs)")}
        if "word_timings" in cols:
            extra = (f"json_extract(word_timings, '$.lyrics_sha') AS stored_sha, "
                     f"json_extract(word_timings, '$.audio_bytes') AS stored_audio_bytes, {RESYNC_SQL} AS resync")
        else:
            extra = "NULL AS stored_sha, NULL AS stored_audio_bytes, 0 AS resync"
        rows = self.con.execute(f"SELECT id, title, artist, content, {extra} FROM songs ORDER BY title COLLATE NOCASE")
        songs = [dict(r) for r in rows]
        for s in songs:
            s["audio"] = None
            for base in audio_bases(s["title"], s["artist"]):
                if (hit := audio_names.get(f"{base}.mp3".lower())) is not None:
                    s["audio"] = (hit, hit.stat().st_size)
                    break
        return songs

    def fetch_audio(self, song: dict) -> Path:
        return song["audio"][0]

    def release_audio(self, path: Path) -> None:
        pass

    def save(self, song: dict, result_json: str) -> None:
        self.con.execute("UPDATE songs SET word_timings = ? WHERE id = ?", (result_json, song["id"]))
        self.con.commit()


class TabletSource:
    """The live songs.db and audio on the tablet, through the app's Admin HTTP server -- over USB
    (adb forward) by default, or over Wi-Fi with --host. Reads with SELECTs, downloads each mp3 to
    a temp file, and writes back only the word_timings column -- so it never overwrites anything
    else changed on the tablet."""

    def __init__(self, port: int, host: str | None):
        self.port, self.host = port, host
        self.base = f"http://{host or '127.0.0.1'}:{port}"
        self.json1: bool | None = None

    def _connect(self) -> None:
        if not self.host:
            try:
                subprocess.run(["adb", "forward", f"tcp:{self.port}", f"tcp:{self.port}"], check=True,
                               capture_output=True)
            except (OSError, subprocess.CalledProcessError) as e:
                raise SourceUnavailable(f"adb forward failed ({e}). Is the tablet plugged in with USB debugging on?")
        try:
            manifest = self._get_json("/api/backup-manifest")
        except OSError:
            raise SourceUnavailable(
                f"Couldn't reach the app at {self.base}. Open the app, go to Admin, tap 'Start server'.")
        # name (lowercased) -> (server path, size in bytes); refreshed every pass so replaced audio is seen.
        self.audio_files = {f["path"].split("/", 1)[1].lower(): (f["path"], f["bytes"])
                            for f in manifest["files"] if f["path"].startswith("audio/")}
        if self.json1 is None:
            self.json1 = "error" not in self.query("SELECT json_extract('{\"a\":1}', '$.a')")

    def _get_json(self, path: str) -> dict:
        with urllib.request.urlopen(self.base + path, timeout=60) as r:
            return json.load(r)

    def query(self, sql: str) -> dict:
        req = urllib.request.Request(self.base + "/api/query", data=sql.encode("utf-8"), method="POST",
                                     headers={"Content-Type": "text/plain; charset=utf-8"})
        with urllib.request.urlopen(req, timeout=120) as r:
            return json.load(r)

    def ensure_column(self) -> None:
        self._connect()
        cols = [row[1] for row in self.query("PRAGMA table_info(songs)")["rows"]]
        if "word_timings" not in cols:
            self._check(self.query("ALTER TABLE songs ADD COLUMN word_timings TEXT"))

    def songs(self) -> list[dict]:
        self._connect()
        try:
            cols = [row[1] for row in self.query("PRAGMA table_info(songs)")["rows"]]
            if "word_timings" not in cols:
                extra = "NULL AS stored_sha, NULL AS stored_audio_bytes, 0 AS resync"
            elif self.json1:
                extra = (f"json_extract(word_timings, '$.lyrics_sha') AS stored_sha, "
                         f"json_extract(word_timings, '$.audio_bytes') AS stored_audio_bytes, {RESYNC_SQL} AS resync")
            else:
                extra = f"NULL AS stored_sha, NULL AS stored_audio_bytes, {RESYNC_SQL} AS resync"
            res = self.query(f"SELECT id, title, artist, content, {extra} FROM songs ORDER BY title COLLATE NOCASE")
            self._check(res)
            if res.get("truncated"):
                sys.exit("Song list was truncated by the server -- too many songs for one query.")
            songs = [dict(zip(res["columns"], row)) for row in res["rows"]]
            if self.json1 is False and "word_timings" in cols:
                # No JSON functions on this device's SQLite: only "already has timings" is knowable,
                # so edited lyrics won't be noticed (use --force, or the app's re-sync button).
                have = {row[0] for row in self.query("SELECT id FROM songs WHERE word_timings IS NOT NULL")["rows"]}
                for s in songs:
                    s["stored_sha"] = lyrics_sha(s["content"] or "") if s["id"] in have else None
        except OSError as e:
            raise SourceUnavailable(f"Lost the connection to the app ({e}).")
        for s in songs:
            s["audio"] = None
            for base in audio_bases(s["title"], s["artist"]):
                if (hit := self.audio_files.get(f"{base}.mp3".lower())) is not None:
                    s["audio"] = hit
                    break
        return songs

    def fetch_audio(self, song: dict) -> Path:
        remote = song["audio"][0]
        fd, tmp = tempfile.mkstemp(suffix=".mp3")
        with os.fdopen(fd, "wb") as out, urllib.request.urlopen(
                f"{self.base}/backup/file?path={urllib.parse.quote(remote)}", timeout=300) as r:
            shutil.copyfileobj(r, out)
        return Path(tmp)

    def release_audio(self, path: Path) -> None:
        path.unlink(missing_ok=True)

    def save(self, song: dict, result_json: str) -> None:
        escaped = result_json.replace("'", "''")
        self._check(self.query(f"UPDATE songs SET word_timings = '{escaped}' WHERE id = {int(song['id'])}"))

    @staticmethod
    def _check(res: dict) -> None:
        if "error" in res:
            raise RuntimeError(f"tablet query failed: {res['error']}")


# ---------------------------------------------------------------- main

def out_of_date_reason(song: dict) -> str | None:
    """Why this song's stored timings need redoing, or None if they're current."""
    if song["resync"]:
        return "re-sync requested"
    if song["stored_sha"] != song["sha"]:
        return "new" if song["stored_sha"] is None else "lyrics edited"
    stored_bytes = song.get("stored_audio_bytes")
    if stored_bytes is not None and int(stored_bytes) != song["audio"][1]:
        return "audio replaced"
    return None


class Aligner:
    """Loads the Whisper model on first use and keeps it, so --watch only pays that once."""

    def __init__(self, args):
        self.args = args
        self.model = None

    def align_song(self, source, song: dict) -> float:
        if self.model is None:
            from faster_whisper import WhisperModel
            print(f"Loading model {self.args.model}...", flush=True)
            self.model = WhisperModel(self.args.model, device="cpu", compute_type=self.args.compute_type)
            self.args.out_dir.mkdir(exist_ok=True)
        audio_file = source.fetch_audio(song)
        try:
            lyrics = song["lyrics"]
            heard, duration = transcribe_words(self.model, audio_file)
        finally:
            source.release_audio(audio_file)
        match = align([norm(w["w"]) for w in lyrics], [norm(h["w"]) for h in heard])
        drop_outliers(lyrics, match, heard)
        assign_times(lyrics, heard, match)
        coverage = sum(w["m"] for w in lyrics) / len(lyrics)
        result_json = json.dumps({
            "version": 1,
            "lyrics_sha": song["sha"],
            "audio_bytes": song["audio"][1],
            "model": self.args.model,
            "duration": round(duration, 2),
            "coverage": round(coverage, 3),
            "words": lyrics,
        }, ensure_ascii=False, separators=(",", ":"))
        out_name = "".join(c for c in song["title"] if c.isalnum()) or f"song{song['id']}"
        (self.args.out_dir / f"{out_name}.json").write_text(result_json, encoding="utf-8")
        if not self.args.dry_run:
            source.save(song, result_json)
        return coverage


def run_pass(source, aligner: Aligner, args, skip: set, quiet: bool) -> int:
    """Aligns every song that needs it once. Returns how many it aligned. [skip] holds
    (song id, lyrics sha, audio bytes) keys that failed before, so --watch doesn't retry the same
    broken song every poll -- editing its lyrics or audio changes the key and lets it try again."""
    all_songs = source.songs()
    if args.titles:
        wanted = {t.lower() for t in args.titles}
        songs = [s for s in all_songs if s["title"].lower() in wanted]
        for t in wanted - {s["title"].lower() for s in songs}:
            print(f"{t}: no such song, skipping")
    else:
        songs = all_songs
    todo = []
    no_lyrics = no_audio = 0
    for s in songs:
        s["lyrics"] = tokenize_lyrics(s["content"] or "")
        s["sha"] = lyrics_sha(s["content"] or "")
        if not s["lyrics"]:
            no_lyrics += 1
            continue
        if s["audio"] is None:
            no_audio += 1
            continue
        reason = "forced" if (args.force or args.titles) else out_of_date_reason(s)
        if reason and (s["id"], s["sha"], s["audio"][1]) not in skip:
            s["reason"] = reason
            todo.append(s)
    if args.limit:
        todo = todo[: args.limit]
    if not todo:
        if not quiet:
            print(f"{len(all_songs)} songs: all up to date ({no_lyrics} without lyrics, {no_audio} without audio)",
                  flush=True)
        return 0
    print(f"{time.strftime('%H:%M:%S')}  {len(todo)} song(s) to align "
          f"({no_lyrics} without lyrics, {no_audio} without audio)", flush=True)

    done = failed = 0
    started = time.time()
    for idx, song in enumerate(todo, 1):
        label = f"[{idx}/{len(todo)}] {song['title']} ({song['reason']})"
        try:
            t0 = time.time()
            coverage = aligner.align_song(source, song)
            done += 1
            eta = (time.time() - started) / idx * (len(todo) - idx)
            print(f"{label}: {coverage:.0%} of {len(song['lyrics'])} words matched, {time.time() - t0:.0f}s"
                  + (f" (~{eta / 60:.0f} min left)" if idx < len(todo) else ""), flush=True)
            if args.report:
                print_report(song["lyrics"])
        except (SourceUnavailable, KeyboardInterrupt):
            raise
        except Exception as e:
            failed += 1
            skip.add((song["id"], song["sha"], song["audio"][1]))
            print(f"{label}: FAILED ({e})", flush=True)
    print(f"Done in {(time.time() - started) / 60:.1f} min. Aligned {done}, failed {failed}.", flush=True)
    return done


def main() -> None:
    sys.stdout.reconfigure(encoding="utf-8")  # before argparse: --help includes non-ASCII
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    src = parser.add_argument_group("where songs come from (default: the tablet over USB)")
    src.add_argument("--local", action="store_true", help="use --db/--audio-dir on this PC instead of the tablet")
    src.add_argument("--db", type=Path, default=Path("songs_device.db"), help="(--local) songs db")
    src.add_argument("--audio-dir", type=Path, default=Path("audio"), help="(--local) folder of song mp3s")
    src.add_argument("--port", type=int, default=8080, help="(tablet) Admin server port")
    src.add_argument("--host", help="(tablet) reach the app over Wi-Fi at this address instead of USB/adb, "
                                    "e.g. 192.168.1.50")
    which = parser.add_argument_group("which songs (default: every song that's new, has edited lyrics or "
                                      "replaced audio, or was marked with the app's re-sync button)")
    which.add_argument("--titles", nargs="+", help="only these titles")
    which.add_argument("--force", action="store_true", help="redo songs even if their timings are up to date")
    which.add_argument("--limit", type=int, help="stop after this many songs")
    parser.add_argument("--watch", nargs="?", type=int, const=30, metavar="SECONDS",
                        help="keep running, checking for songs to align every SECONDS (default 30)")
    parser.add_argument("--dry-run", action="store_true", help="don't save to the db; just write --out-dir JSON and report")
    parser.add_argument("--out-dir", type=Path, default=Path("alignments"), help="where to write per-song JSON copies")
    parser.add_argument("--model", default="small", help="faster-whisper model (tiny/base/small/medium/large-v3)")
    parser.add_argument("--compute-type", default="int8", help="ctranslate2 compute type (int8 is fastest on CPU)")
    parser.add_argument("--report", action="store_true", help="print the per-line timing report for each song")
    args = parser.parse_args()
    if args.watch is not None and (args.titles or args.force or args.dry_run or args.limit):
        parser.error("--watch can't be combined with --titles, --force, --dry-run or --limit")

    source = LocalSource(args.db, args.audio_dir) if args.local else TabletSource(args.port, args.host)
    aligner = Aligner(args)
    skip: set = set()

    if args.watch is None:
        try:
            if not args.dry_run:
                source.ensure_column()
            run_pass(source, aligner, args, skip, quiet=False)
        except SourceUnavailable as e:
            sys.exit(str(e))
        except KeyboardInterrupt:
            print("\nInterrupted -- songs finished so far are saved; rerun to continue.", flush=True)
        return

    print(f"Watching for songs to align every {args.watch}s. Leave this window open; Ctrl+C to stop.", flush=True)
    first, was_down = True, False
    while True:
        try:
            if first:
                source.ensure_column()
            run_pass(source, aligner, args, skip, quiet=not first)
            if was_down:
                print(f"{time.strftime('%H:%M:%S')}  Connected again.", flush=True)
            first, was_down = False, False
            time.sleep(args.watch)
        except SourceUnavailable as e:
            if not was_down:
                print(f"{time.strftime('%H:%M:%S')}  {e} Will keep trying...", flush=True)
            was_down = True
            try:
                time.sleep(args.watch)
            except KeyboardInterrupt:
                break
        except KeyboardInterrupt:
            break
    print("\nStopped watching.", flush=True)


if __name__ == "__main__":
    main()
