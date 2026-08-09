# Pushes the backed-up mp3s to a connected device/emulator's app-specific
# external storage, matching the path Songerizer reads from (see AudioFiles.kt).
# Run this any time after install/reinstall -- no rebuild needed.

$ErrorActionPreference = "Stop"

$sourceDir = Join-Path $PSScriptRoot "backup\MP3 Files"
$remoteDir = "/sdcard/Android/data/com.songerizer/files/audio"

if (-not (Test-Path $sourceDir)) {
    throw "Source folder not found: $sourceDir"
}

adb shell mkdir -p $remoteDir

Get-ChildItem -Path $sourceDir -Filter "*.mp3" | ForEach-Object {
    Write-Host "Pushing $($_.Name)..."
    adb push $_.FullName "$remoteDir/$($_.Name)"
}

Write-Host "Done."
