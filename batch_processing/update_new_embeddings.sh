
# Updating songs.db

## the Tablet is the source of truth.
python sync_from_tablet.py

# this will copy the songs.db file from the tablet
# updates below are made to the songs.db here:

# /home/ironman/AndroidStudioProjects/Songerizer

## 1. Activate the venv

cd /home/ironman/AndroidStudioProjects/Songerizer/batch_processing
source .venv/bin/activate

python pop_embeddings_all-MiniLM-L6-v2.py

python mp3_scan_to_mysql_and_sqlite.py

# Both scripts write to the repo-root DB at `/home/ironman/AndroidStudioProjects/Songerizer/songs.db`.

## 4. Push the updated DB to where the app reads it

# **Bundled asset** (so a fresh install seeds correctly):

cp songs.db ../app/src/main/assets/songs.db

echo " ** local build updated with tablet data and updated embeddings.  Ready to copy to tablet. *** "
echo " ** manually run these adb commands to update tablet..."
echo "   adb push songs.db /sdcard/Android/data/com.songerizer/files/songs.db"
echo "   adb shell am force-stop com.songerizer"

