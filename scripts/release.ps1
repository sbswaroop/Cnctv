param(
    [Parameter(Mandatory = $true)]
    [string]$Tag,
    [string]$Title = "cnc tv $Tag",
    [string]$Notes = "Release $Tag",
    [switch]$ReleaseApk
)

$ErrorActionPreference = "Stop"

Write-Host "Running unit tests..." -ForegroundColor Cyan
& .\gradlew.bat testDebugUnitTest
if ($LASTEXITCODE -ne 0) { throw "Unit tests failed" }

if ($ReleaseApk) {
    Write-Host "Building release APK..." -ForegroundColor Cyan
    & .\gradlew.bat assembleRelease
    if ($LASTEXITCODE -ne 0) { throw "Release build failed" }
    $apk = Get-ChildItem -Path "app\build\outputs\apk\release" -Filter "*.apk" | Select-Object -First 1
} else {
    Write-Host "Building debug APK..." -ForegroundColor Cyan
    & .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Debug build failed" }
    $apk = Get-ChildItem -Path "app\build\outputs\apk\debug" -Filter "*.apk" | Select-Object -First 1
}

if (-not $apk) { throw "APK output not found" }

Write-Host "Uploading $($apk.FullName) to GitHub Release $Tag..." -ForegroundColor Cyan
& gh release create $Tag $apk.FullName --title $Title --notes $Notes
if ($LASTEXITCODE -ne 0) { throw "gh release create failed" }

Write-Host "Release $Tag published!" -ForegroundColor Green
