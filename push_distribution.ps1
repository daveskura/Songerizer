
# Builds the "distribution" variant (no personal songs/playlists, no personal API keys -- see
# the `distribution` build type in app/build.gradle.kts) and pushes it straight into the
# connected device's own app-specific external storage, where the *personal* app's web server
# (SongerizerServer's /api/distribution routes) reads it from to offer as a download from
# about.html. Run this any time after making changes you want to re-share -- no browser upload
# needed, same "adb push, no reinstall" pattern as push_audio.ps1.

$ErrorActionPreference = "Stop"

Write-Host "Building distribution variant..."
& "$PSScriptRoot\gradlew.bat" assembleDistribution
if ($LASTEXITCODE -ne 0) { throw "assembleDistribution failed" }

$apk = Join-Path $PSScriptRoot "app\build\outputs\apk\distribution\app-distribution.apk"
if (-not (Test-Path $apk)) {
    throw "Built APK not found: $apk"
}

$remoteDir = "/sdcard/Android/data/com.songerizer/files/distribute"
$remotePath = "$remoteDir/songerizer-public.apk"

adb shell mkdir -p $remoteDir
adb push $apk $remotePath
if ($LASTEXITCODE -ne 0) { throw "adb push failed" }

Write-Host "Done -- pushed to $remotePath. It's now available at /distribution/download from the running app's web server."
