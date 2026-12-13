# The Music I Love

## Building and installing

Build and install the debug APK on a connected device/emulator:

```powershell
.\gradlew.bat installDebug
```

On-device lyric sync (below) needs the whisper.cpp source, a git submodule. After a
fresh clone, fetch it once:

```powershell
git submodule update --init
```

The first build then downloads the Android NDK and compiles whisper.cpp (several
minutes; later builds reuse it). Without the submodule the app still builds, just
without on-device sync: the ⏱ button then says it isn't available, and
`align_lyrics.py` on the PC does the job instead.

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

## Lyric timing

Karaoke, The Gig, the Songbook song view and the Recording Studio can follow
the singing while a song's mp3 plays: the line being sung stays on screen, and
in Karaoke the current word is highlighted and the chord box changes as each
chord comes up. That needs per-word timings for each song: Whisper speech
recognition transcribes the mp3 with word timestamps, those are lined up with the
written lyrics in `songs.content`, and the result is stored as JSON in
`songs.word_timings`. The tablet can do this itself, or the PC can with
`align_lyrics.py` — both produce the same JSON.

### On the tablet (⏱)

After fixing a song's lyrics or audio, tap **⏱ Sync lyrics to audio** — in the
song editor in the app, or on the song page of the website. Then leave the
tablet alone for a few minutes: a song takes roughly 1–1.5× its length. The
status line under the button and a "Syncing lyrics" notification show progress;
the screen can sleep meanwhile.

- The first sync downloads the speech model (Whisper `small.en`, ~190 MB) into the
  app's storage — on Wi-Fi, once.
- Saving edited lyrics, or downloading new audio, queues that song by itself
  once the model is there; ⏱ also re-syncs a song that's already up to date.
- **Admin -> Lyric sync -> "Sync all out-of-date songs"** works through every
  song with no timings or with lyrics/audio changed since. It's slow (hours for a
  big library), so it's best left overnight; Cancel stops it.
- A re-sync of a song whose lyrics and audio haven't changed only replaces its
  timings if it heard at least as many words — tablet timings never overwrite
  better PC ones.
- How it works (`app/src/main/java/com/songerizer/lyricsync/`): the mp3 is decoded
  to 16 kHz, whisper.cpp (`app/src/main/cpp/songwhisper.cpp`) transcribes it with
  word timing from cross-attention (DTW), and `LyricAlignment.kt` — a port of
  `align_lyrics.py`, checked against it by `LyricAlignmentTest` — matches words to
  the lyrics. Stretches where lyrics went unheard (e.g. a chorus right after an
  instrumental intro, which Whisper can write off as "[MUSIC]") get a second
  listen, starting a few seconds later if need be; those words' timing is a
  little looser.

### On the PC (`align_lyrics.py`)

Faster on a good PC, and better for the whole library in one go. One-time setup:
`pip install faster-whisper`.

With the tablet plugged in over USB and the app open on Admin with **Start
server** tapped:

```powershell
python align_lyrics.py --watch        # leave running: re-aligns songs as they change or get ⏱
python align_lyrics.py                # every song that's new or has edited lyrics/audio
python align_lyrics.py --limit 5      # just the next 5
python align_lyrics.py --titles "Angie" --report --dry-run   # check one by ear, save nothing
python align_lyrics.py --titles "Angie" --force --model medium   # redo one, more accurate
```

- It talks to the app's server, so it reads songs and mp3s straight off the
  tablet and writes back **only** `word_timings` — safe to keep using the app
  while it runs. Ctrl+C any time; rerunning carries on where it stopped.
- **New songs:** just rerun it. Each result records a fingerprint of the lyrics
  and the size of the audio it was made from, so a run only picks up songs with
  no timings or with lyrics/audio changed since (or ⏱ tapped). The app checks the
  same fingerprint and ignores stale timings.
- `--host <tablet's IP>` works over Wi-Fi instead of USB.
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
The `model` field says where timings came from (`small` = PC,
`whisper.cpp small.en-q5_1` = tablet).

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

## Button help

Many buttons are icons only. In the app, **long-press** any icon button to see
what it does, or tap the **?** at the end of a toolbar for a list of that
screen's buttons. On the website, long-press (or hover) a button, or tap the
**?** in the top-right corner for a legend of the page's icon buttons.

## Songbook lists

The buttons under the Songbook list (in the app, and on the website's Songbook
page) pick which songs show and in what order:

| Button | Shows |
|---|---|
| A→Z | All songs, by title |
| NEW | Never-viewed songs first |
| RCT | Most recently viewed first |
| 25 | The last 25 songs viewed |
| ★ 1 / ★ 10 | Songs ranked 1 / ranked 10 |
| ★ ? | Unranked songs |

On the website the search box narrows whichever list is selected (e.g. RCT plus
"rain"). Ticking **Semantic search** searches by meaning instead.

## Lyrics and chords

- **✨ Get lyrics** (song editor in the app; song page on the website) fills an
  empty lyrics box with the song's plain lyrics, no chords, from
  [LRCLIB](https://lrclib.net), a free lyrics database. It needs no key.
- **🎸 Find chords** (song editors in the app) finds the chords on the chord
  sites. It runs one Claude web search for the title and artist across the
  chord sites (Ultimate Guitar, Cifra Club, Banana Cifras, Chordie, Ukutabs,
  BigChords, AZChords, GuitarSongs.club, Guitartabs.cc, Tabs.vn), then shows a
  tab for each site that has the song, opened on that song's page. Pick the
  version you trust and tap **Use these chords**. The app converts the sheet's
  chords-above-the-words layout to its inline `[G]` format and replaces the
  editor's contents. Nothing is saved until you tap 💾. If the sheet isn't
  picked up, select it on the page (long-press and drag) and tap again.
  - Each search uses your Claude API key (Admin settings): one request plus
    up to three web searches.
  - Only pages you open are read. The app never downloads chord sites in the
    background, and sites that block apps stay blocked.
  - The site list and the converter are in `data/model/ChordSheets.kt`; the
    screen is `ui/ChordFinder.kt`.
- **Editing only chords keeps lyric sync.** If a save changes chords, section
  labels or spacing but not the sung words, the word timings are kept and moved
  to match, so no re-sync is needed.
- **Renaming a song saves it in place.** Saving under a new title or artist on
  Search YouTube updates that song and renames its files, rather than adding a
  second copy.
