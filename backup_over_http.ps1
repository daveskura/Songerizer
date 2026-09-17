# Folder backup via the in-app Admin HTTP server instead of `adb pull`.
#
# Same result as backup_from_tablet.ps1 -- a fresh backups\songerizer-<timestamp>\ folder
# with songs.db, audio\, recordings\ and manifest.json -- but it goes through the Admin
# server (the app must be running with "Start server" tapped). Still USB-only: the server
# is bound to 127.0.0.1 on the device and reached over `adb forward`.
#
# Use this when you'd rather not grant raw adb filesystem access, or when the app is
# already open on the Admin screen anyway. Otherwise backup_from_tablet.ps1 is simpler.
#
# Usage:
#   .\backup_over_http.ps1
#   .\backup_over_http.ps1 -OutRoot D:\SongerizerBackups

param(
    [string]$OutRoot = (Join-Path $PSScriptRoot "backups"),
    [int]$Port = 8080
)

$ErrorActionPreference = "Stop"

& adb forward "tcp:$Port" "tcp:$Port" | Out-Null
$base = "http://127.0.0.1:$Port"

Write-Host "Reading backup manifest from $base ..."
try {
    $manifest = Invoke-RestMethod "$base/api/backup-manifest"
} catch {
    throw "Couldn't reach the Admin server at $base. Open the app, go to Admin, tap 'Start server', then retry."
}

$dest = Join-Path $OutRoot "songerizer-$($manifest.createdAt)"
New-Item -ItemType Directory -Force -Path $dest | Out-Null
Write-Host "Backing up to $dest"

$total = $manifest.files.Count
$totalBytes = ($manifest.files | Measure-Object -Property bytes -Sum).Sum
$n = 0
$doneBytes = 0L
foreach ($f in $manifest.files) {
    $n++
    $doneBytes += [long]$f.bytes
    $target = Join-Path $dest ($f.path -replace '/', '\')
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $target) | Out-Null
    $pct = if ($totalBytes -gt 0) { [math]::Round(100 * $doneBytes / $totalBytes) } else { 0 }
    Write-Host ("[{0,3}%] {1}/{2}  {3}" -f $pct, $n, $total, $f.path)
    $url = "$base/backup/file?path=" + [uri]::EscapeDataString($f.path)
    Invoke-WebRequest -Uri $url -OutFile $target -UseBasicParsing
}

($manifest | ConvertTo-Json -Depth 6) | Out-File (Join-Path $dest "manifest.json") -Encoding utf8

$totalMB = [math]::Round($totalBytes / 1MB, 1)
Write-Host ""
Write-Host "Done -- $total files ($totalMB MB)"
Write-Host "  $dest"
