# Songerizer

## Building and installing

Build and install the debug APK on a connected device/emulator:

```powershell
.\gradlew.bat installDebug
```

`songs.db` is bundled as an asset (`app/src/main/assets/songs.db`) and gets
seeded to the device automatically on first run — see
`LocalDatabase.kt`. To ship a newer `songs.db`, copy it over
`app/src/main/assets/songs.db` before building.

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

1. Put the mp3 files in `backup\MP3 Files\` (already gitignored).
2. Connect the device via USB with USB debugging enabled, and confirm it's
   visible:
   ```powershell
   adb devices
   ```
3. Run the push script from the repo root:
   ```powershell
   .\push_audio.ps1
   ```

This pushes every mp3 in `backup\MP3 Files\` to the device's audio folder.
It doesn't require a reinstall — rerun it any time the mp3 collection
changes.

### Typical workflow after a build

```powershell
.\gradlew.bat installDebug
.\push_audio.ps1
```
