param([string]$Sdk = $env:ANDROID_HOME)
$ErrorActionPreference='Stop'
if (!$Sdk) { throw 'Pass -Sdk or set ANDROID_HOME' }
$signer = Join-Path $Sdk 'build-tools/36.0.0/apksigner.bat'
Push-Location (Split-Path $PSScriptRoot)
try {
    $src='app/build/outputs/apk/release/app-release-unsigned.apk'
    $id=& "$Sdk/build-tools/36.0.0/aapt.exe" dump badging $src | Select-String "^package: name='app.local.pdf' "
    if (!$id) { throw 'Rebuild with assembleRelease without -PbrevioProduction before signing a test APK.' }
    $dir='app/build/outputs/apk/qa' 
    New-Item -ItemType Directory -Force $dir | Out-Null
    $out="$dir/pdf-reader-arm64-test.apk"
    # Use only the standard local debug key. Do not sign for distribution.
    & $signer sign --ks "$HOME/.android/debug.keystore" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out $out $src
    if ($LASTEXITCODE) { throw 'Test signing failed' }
    & $signer verify --verbose $out
    if ($LASTEXITCODE) { throw 'Test APK signature invalid' }
    & "$PSScriptRoot/verify-apk.ps1" $out $Sdk
    Get-FileHash $out
} finally { Pop-Location }
