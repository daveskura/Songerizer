# Pushes the working mp3 set to a connected device/emulator's app-specific external
# storage, matching the path Songerizer reads from (see AudioFiles.kt).
# Run this any time after install/reinstall -- no rebuild needed.
#
# Source is the repo's audio\ folder (the fuller, current set -- includes the
# *_guitar.mp3 backing tracks). The old backup\MP3 Files\ snapshot is no longer used.

$ErrorActionPreference = "Stop"

$sourceDir = Join-Path $PSScriptRoot "audio"
$remoteDir = "/sdcard/Android/data/com.songerizer/files/audio"

if (-not (Test-Path $sourceDir)) {
    throw "Source folder not found: $sourceDir"
}

adb shell mkdir -p $remoteDir

$files = Get-ChildItem -Path $sourceDir -Filter "*.mp3"
foreach ($file in $files) {
    Write-Host "Pushing $($file.Name)..."
    adb push $file.FullName "$remoteDir/$($file.Name)"
}

Write-Host "Done -- pushed $($files.Count) file(s)."
