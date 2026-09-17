# Copies the tablet's Songerizer data into a fresh timestamped folder on this PC:
#
#   backups\songerizer-<yyyyMMdd-HHmmss>\
#       songs.db            (+ -wal / -shm / -journal if the app left any)
#       audio\...
#       recordings\...
#       manifest.json
#
# Unlike the Admin page's "Download backup .zip", this builds nothing on the tablet -- it's
# a straight `adb pull` of each file, so the device never has to write a second copy of
# every MP3 to its own storage first (that's what makes the zip route slow on a big
# library). Every run is a full, independent copy.
#
# Needs the tablet connected via USB with USB debugging enabled (same setup as
# push_audio.ps1 / sync_from_tablet.py). Nothing needs to be running in the app.
#
# Usage:
#   .\backup_from_tablet.ps1
#   .\backup_from_tablet.ps1 -OutRoot D:\SongerizerBackups
#   .\backup_from_tablet.ps1 -DeviceSerial 015d2bc289181615

param(
    [string]$OutRoot = (Join-Path $PSScriptRoot "backups"),
    [string]$DeviceSerial
)

$ErrorActionPreference = "Stop"

$pkg = "com.songerizer"
$remoteFiles = "/sdcard/Android/data/$pkg/files"

$serialArgs = @()
if ($DeviceSerial) { $serialArgs = @("-s", $DeviceSerial) }

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)] [string[]] $AdbArgs)
    & adb @serialArgs @AdbArgs
    if ($LASTEXITCODE -ne 0) { throw "adb $($AdbArgs -join ' ') failed (exit $LASTEXITCODE)" }
}

# --- find a device -------------------------------------------------------
$deviceLines = (& adb devices) | Select-Object -Skip 1 | Where-Object { $_ -match "\S" }
$authorized = @($deviceLines | Where-Object { $_ -match "\bdevice\b" })
if ($authorized.Count -eq 0) {
    throw "No authorized device. Connect the tablet via USB, unlock it, and enable USB debugging."
}
if (-not $DeviceSerial -and $authorized.Count -gt 1) {
    throw "More than one device connected. Pass -DeviceSerial (see 'adb devices -l')."
}

# --- destination folder ------------------------------------------------
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$dest = Join-Path $OutRoot "songerizer-$stamp"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
Write-Host "Backing up to $dest"

# --- songs.db (+ sidecars) -------------------------------------------
Write-Host "Pulling songs.db..."
Invoke-Adb pull "$remoteFiles/songs.db" (Join-Path $dest "songs.db")

# The -wal/-shm/-journal sidecars and recordings\ may not exist; pull them best-effort
# without letting adb's "does not exist" stderr abort the script.
$prevEAP = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
foreach ($sidecar in "songs.db-wal", "songs.db-shm", "songs.db-journal") {
    & adb @serialArgs pull "$remoteFiles/$sidecar" (Join-Path $dest $sidecar) *> $null
}

# --- audio\ and recordings\ ------------------------------------------
# `adb pull <remoteDir> <localParent>` drops the folder itself under <localParent>.
$ErrorActionPreference = $prevEAP
Write-Host "Pulling audio\ ..."
Invoke-Adb pull "$remoteFiles/audio" $dest
Write-Host "Pulling recordings\ ..."
$ErrorActionPreference = 'Continue'
& adb @serialArgs pull "$remoteFiles/recordings" $dest *> $null  # may not exist yet
$ErrorActionPreference = $prevEAP

# --- manifest --------------------------------------------------------
$audioFiles = @(Get-ChildItem (Join-Path $dest "audio") -File -ErrorAction SilentlyContinue)
$recordingFiles = @(Get-ChildItem (Join-Path $dest "recordings") -File -ErrorAction SilentlyContinue)
$dbBytes = (Get-Item (Join-Path $dest "songs.db")).Length
$audioBytes = ($audioFiles | Measure-Object -Property Length -Sum).Sum
$recordingBytes = ($recordingFiles | Measure-Object -Property Length -Sum).Sum

$manifest = [ordered]@{
    app            = "songerizer"
    createdAt      = $stamp
    source         = "adb pull from $pkg"
    dbBytes        = $dbBytes
    audioCount     = $audioFiles.Count
    audioBytes     = [long]$audioBytes
    recordingCount = $recordingFiles.Count
    recordingBytes = [long]$recordingBytes
    totalBytes     = [long]($dbBytes + $audioBytes + $recordingBytes)
}
$manifest | ConvertTo-Json | Out-File (Join-Path $dest "manifest.json") -Encoding utf8

$totalMB = [math]::Round($manifest.totalBytes / 1MB, 1)
Write-Host ""
Write-Host "Done -- $($audioFiles.Count) audio + $($recordingFiles.Count) recordings + songs.db ($totalMB MB)"
Write-Host "  $dest"
