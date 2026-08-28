# Songerizer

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
