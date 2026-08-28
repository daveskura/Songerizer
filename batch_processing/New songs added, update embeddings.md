# Updating songs.db

## the Tablet is the source of truth.
### run python sync_from_tablet.py 
this will copy the songs.db file from the tablet 
updates below are made to the songs.db here:

/home/ironman/AndroidStudioProjects/Songerizer

## 1. Activate the venv

```bash
cd /home/ironman/AndroidStudioProjects/Songerizer/batch_processing
source .venv/bin/activate
```

## 2. Scan new MP3s into MySQL + SQLite

Only picks up files not already in the DB. Pass `--force` to re-scan everything
(e.g. to re-run tempo detection).

```bash
python mp3_scan_to_mysql_and_sqlite.py
```

## 3. Generate embeddings for any new songs

Same skip-existing behavior; `--force` re-embeds everything.

```bash
python pop_embeddings_all-MiniLM-L6-v2.py
```

Both scripts write to the repo-root DB at
`/home/ironman/AndroidStudioProjects/Songerizer/songs.db`.

## 4. Push the updated DB to where the app reads it

The scripts write only the repo-root `songs.db`. To get it onto a device:

```bash
adb push songs.db /sdcard/Android/data/com.songerizer/files/songs.db
adb shell am force-stop com.songerizer
```

Then relaunch the app. (Or use the app's Admin screen to restore it over USB.)

Fresh installs are handled automatically — the build copies the repo-root
`songs.db` into the APK's assets (`syncSeedDatabase` in `app/build.gradle.kts`),
so there's no separate `app/src/main/assets/songs.db` to update by hand.
