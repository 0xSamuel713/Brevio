param([string]$Sdk = $env:ANDROID_HOME, [switch]$Device, [switch]$Sparse, [switch]$Production)
$ErrorActionPreference = 'Stop'
if (!$Sdk) { throw 'Pass -Sdk or set ANDROID_HOME' }
$env:ANDROID_HOME = $Sdk
$env:Path = "$HOME\.cargo\bin;$env:Path"
Push-Location (Split-Path $PSScriptRoot)
try {
    $ids = @(Get-Content docs/FEATURES.md -Encoding UTF8 | ForEach-Object {
        if ($_ -match '^- \[.\] F(\d{3})') { [int]$Matches[1] }
    })
    if (($ids -join ',') -ne ((1..129) -join ',')) { throw 'Feature ID regression' }
    if ($Sparse) { $env:READER_SPARSE_TEST = '1' }
    & "$PSScriptRoot/test-core.ps1"
    cargo fmt --manifest-path core/Cargo.toml --check
    if ($LASTEXITCODE) { throw 'Formatting failed' }
    cargo clippy --locked --manifest-path core/Cargo.toml --tests -- -D warnings
    if ($LASTEXITCODE) { throw 'Host Clippy failed' }
    cargo clippy --locked --manifest-path core/Cargo.toml --target aarch64-linux-android -- -D warnings
    if ($LASTEXITCODE) { throw 'Android Clippy failed' }
    if ($Production) {
        if ($Device) { throw 'Use -Device in a separate QA build' }
        .\gradlew.bat -PbrevioProduction=true assembleRelease lintRelease
    } else {
        .\gradlew.bat assembleDebug assembleRelease assembleDebugAndroidTest lintDebug
    }
    if ($LASTEXITCODE) { throw 'Android build or lint failed' }

    & "$PSScriptRoot/verify-apk.ps1" app/build/outputs/apk/release/app-release-unsigned.apk $Sdk
    if ($Production) {
        & "$PSScriptRoot/check-coverage.ps1"
        return
    }
    & "$PSScriptRoot/verify-apk.ps1" app/build/outputs/apk/debug/app-debug.apk $Sdk
    & "$Sdk/build-tools/36.0.0/apksigner.bat" verify app/build/outputs/apk/debug/app-debug.apk
    if ($LASTEXITCODE) { throw 'Debug APK signature verification failed' }
    if ($Device) {
        $adb = "$Sdk/platform-tools/adb.exe"
        if ((& $adb shell getprop ro.build.version.sdk) -ne '36' -or
            (& $adb shell getprop ro.product.cpu.abilist) -notmatch 'arm64-v8a') {
            throw 'Connect one API 36 ARM64 device'
        }
        & $adb shell getconf PAGE_SIZE
        .\gradlew.bat connectedDebugAndroidTest
        if ($LASTEXITCODE) { throw 'Instrumentation failed' }
    } else {
        Write-Output 'No device tests requested. Use -Device on an Android 16 ARM64 test device.'
    }
} finally { Pop-Location }
