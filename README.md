# The Music I Love

## Building and installing

Build and install the debug APK on a connected device/emulator:

```powershell
.\gradlew.bat installDebug
```

There is one `songs.db`: the copy at the repo root. The build stamps it into
the APK's assets automatically (`syncSeedDatabase` in `app/build.gradle.kts`),
and it's seeded to the device on first run — see `LocalDatabase.kt`.
`app/src/main/assets/songs.db` is generated and gitignored; don't edit or
commit it. To ship a newer database, just update the repo-root `songs.db` and
build. To update a device without reinstalling, `adb push songs.db` to
`/sdcard/Android/data/com.songerizer/files/songs.db` (or use the Admin screen).

## Pushing mp3 files to a device

Song audio is **not** bundled into the APK (it's too large — hundreds of MB
of mp3s would blow up the app size and the git repo). Instead, the app looks
for each song's mp3 in its app-specific external storage at:

```
/sdcard/Android/data/com.songerizer/files/audio/<SanitizedTitle>.mp3
```

(see `AudioFiles.kt` — the filename is the song title with everything
except letters and digits stripped, e.g. "All The Faces" -> `AllTheFaces.mp3`).

To push the mp3s after building/installing:

1. Keep the mp3 files in `audio\` (gitignored — this is the working set,
   including the `*_guitar.mp3` backing tracks).
2. Connect the device via USB with USB debugging enabled, and confirm it's
   visible:
   ```powershell
   adb devices
   ```
3. Run the push script from the repo root:
   ```powershell
   .\push_audio.ps1
   ```

This pushes every mp3 in `audio\` to the device's audio folder. It doesn't
require a reinstall — rerun it any time the mp3 collection changes. (The Admin
screen's backup/restore does the same over USB without a script.)

### Typical workflow after a build

```powershell
.\gradlew.bat installDebug
.\push_audio.ps1
```

### Backups (device -> PC)

The tablet is the source of truth for songs and downloaded audio. To pull a full
copy down:

```powershell
.\backup_from_tablet.ps1
```

This writes `backups\songerizer-<timestamp>\` (gitignored) containing `songs.db`,
`audio\`, `recordings\` and a `manifest.json`. It's a plain `adb pull` of each
file — nothing is zipped on the device first, so it stays fast on a large
library. Every run is a full, independent copy.

Alternatives:

- **Admin screen -> "Download backup to a folder…"** — same folder layout, done
  from the browser (Chrome/Edge) over the in-app HTTP server. `backup_over_http.ps1`
  is the script form.
- **Admin screen -> "Download backup .zip"** — a single zip. Slower for big
  libraries because the device builds the whole zip on its own storage first.

### Restoring (PC -> device)

From the Admin screen, with the server running:

- **"Restore from a folder…"** — pick a `songerizer-<timestamp>` folder (from
  either backup route above). Each file is uploaded on its own; nothing is zipped,
  so it stays fast on a big library. No pre-restore snapshot is kept — the folder
  you're restoring from is already the safety copy.
- **"Upload & restore .zip"** — the same, from a "Download backup .zip" file.
  This one snapshots the current library to `backups/pre-restore-*.zip` on the
  device first (it can't assume you have a copy elsewhere).

Either way, `songs.db` (and `audio/` / `recordings/` if the backup has them) are
swapped in and the app exits. Reopen it, tap Start server, reload the page.

Backups and restores carry everything in `songs.db`, including the lyric word
timings below (they live in its `songs.word_timings` column).

## Lyric timing (`align_lyrics.py`)

Karaoke, The Gig, the Songbook song view and the Recording Studio can follow
the singing while a song's mp3 plays: the line being sung stays on screen, and
in Karaoke the current word is highlighted and the chord box changes as each
chord comes up. That needs per-word timings for each song, which `align_lyrics.py` makes on
the PC with faster-whisper: it transcribes the mp3 with word timestamps, lines
those up with the written lyrics in `songs.content`, and stores the result as
JSON in `songs.word_timings`.

One-time setup: `pip install faster-whisper`.

With the tablet plugged in over USB and the app open on Admin with **Start
server** tapped:

```powershell
python align_lyrics.py                # every song that's new or has edited lyrics
python align_lyrics.py --limit 5      # just the next 5
python align_lyrics.py --titles "Angie" --report --dry-run   # check one by ear, save nothing
python align_lyrics.py --titles "Angie" --force --model medium   # redo one, more accurate
```

- It talks to the app's server, so it reads songs and mp3s straight off the
  tablet and writes back **only** `word_timings` — safe to keep using the app
  while it runs. Ctrl+C any time; rerunning carries on where it stopped.
- **New songs:** just rerun it. Each result records a fingerprint of the lyrics
  it was made from, so a run only picks up songs with no timings or with lyrics
  edited since. The app checks the same fingerprint and ignores stale timings.
- Roughly 1–3 min per song on a CPU with the default `small` model; the whole
  library is an overnight job.
- `--local --db <songs.db> --audio-dir <folder>` runs against files on the PC
  instead (e.g. a `backups\songerizer-*` folder).
- Copies of each result also go to `alignments\` (gitignored).

Checking results — in the Admin SQL console:

```sql
SELECT title, json_extract(word_timings, '$.coverage') AS coverage
FROM songs WHERE word_timings IS NOT NULL ORDER BY coverage;
```

`coverage` is the share of lyric words actually heard in the audio. Below 0.4
the app ignores the timings and falls back to its old fixed-pace scrolling;
around 0.4–0.5 is worth a listen, or a rerun with `--force --model medium`.

### The Gig

The Gig (Android and `gig.html`) lays the chords and lyrics out like Karaoke:
there's a faint reading line about a third of the way down, and the song is
padded so its first line starts on that line and its last line can reach it.
The **▶** button plays the song's audio, using the same lookup as Karaoke: the
local mp3, or a YouTube download if there isn't one. On the Guitar Backing
Tracks playlist it plays the `_guitar` track. While the audio plays:

- **With word timings:** the line being sung sits on the reading line, glides
  to the next line as it starts, and its lyrics turn blue.
- **Without word timings, or on a `_guitar` track:** the lyrics scroll in step
  with how far through the track you are.

Pausing holds the lyrics where they are, and dragging nudges them ahead or
behind for the rest of the song. Unlike Karaoke, nothing plays until you press
▶, and songs don't advance on their own. Changing songs or opening Edit stops
the audio. With no audio playing, the tap-to-start auto-scroll works as before.

Limits: alignment is in lyric order, so a chorus written once but sung three
times only times one of them; "la la la" passages and dense mixes match poorly.
Following only applies to a song's own mp3 — the `_guitar` backing tracks are
different recordings, timed differently.
