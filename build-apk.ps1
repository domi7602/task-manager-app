# Build-Skript für CoreTask (reines Android/Kotlin — kein Rust nötig)
param(
    [switch]$Install,
    [switch]$Release
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$task = if ($Release) { "assembleRelease" } else { "assembleDebug" }
Write-Host "Baue CoreTask ($task)..." -ForegroundColor Cyan
& .\gradlew.bat $task
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$apk = if ($Release) {
    "app\build\outputs\apk\release\app-release-unsigned.apk"
} else {
    "app\build\outputs\apk\debug\app-debug.apk"
}
if (Test-Path $apk) {
    $sizeMb = [math]::Round((Get-Item $apk).Length / 1MB, 2)
    Write-Host "APK erstellt: $apk ($sizeMb MB)" -ForegroundColor Green
}

if ($Install) {
    $adb = if (Get-Command adb -ErrorAction SilentlyContinue) { "adb" } else { "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" }
    Write-Host "Installiere auf verbundenem Gerät..." -ForegroundColor Cyan
    & $adb install -r $apk
}
