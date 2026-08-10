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

The scripts alone don't update the app - do one or both of these:

- **Bundled asset** (so a fresh install seeds correctly):

  ```bash
  cp songs.db ../app/src/main/assets/songs.db
  ```

- **Connected tablet** (no reinstall needed):

  ```bash
  adb push songs.db /sdcard/Android/data/com.songerizer/files/songs.db
  adb shell am force-stop com.songerizer
  ```

  Then relaunch the app.
