param(
    [Parameter(Mandatory)][string]$Apk,
    [string]$Sdk = $env:ANDROID_HOME
)
$ErrorActionPreference = 'Stop'
if (!$Sdk) { throw 'Pass -Sdk or set ANDROID_HOME' }
$Apk = (Resolve-Path -LiteralPath $Apk).Path
$bt = Join-Path $Sdk 'build-tools/36.0.0'
$readelf = Join-Path $Sdk 'ndk/30.0.16248370/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-readelf.exe'
$info = (& "$bt/aapt.exe" dump badging $Apk) -join [Environment]::NewLine
if ($LASTEXITCODE -or $info -notmatch "sdkVersion:'36'" -or $info -notmatch "targetSdkVersion:'36'" -or $info -notmatch "compileSdkVersion='36'") { throw 'SDK mismatch' }
if ($info -match 'android.permission.(MANAGE_EXTERNAL_STORAGE|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE)') { throw 'Unexpected permission' }
foreach ($permission in 'INTERNET','POST_NOTIFICATIONS','REQUEST_INSTALL_PACKAGES') {
    if (!$info.Contains("android.permission.$permission")) { throw "Missing P2P permission: $permission" }
}
if ($info -match 'android.permission.(ACCESS_FINE_LOCATION|ACCESS_BACKGROUND_LOCATION|READ_CONTACTS|INSTALL_PACKAGES|QUERY_ALL_PACKAGES)') { throw 'Unexpected sensitive permission' }
& "$bt/zipalign.exe" -c -P 16 4 $Apk
if ($LASTEXITCODE) { throw 'ZIP alignment failed' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($Apk)
$temp = [IO.Path]::GetTempFileName()
try {
    $libs = @($zip.Entries | Where-Object { $_.FullName -like '*.so' })
    if ($libs.FullName -notcontains 'lib/arm64-v8a/libreader.so') { throw 'Rust library missing' }
    if ($libs.FullName -notcontains 'lib/arm64-v8a/libpdfium.so') { throw 'PDFium missing' }
    if (!$zip.GetEntry('assets/pdfium/licenses/pdfium.txt')) { throw 'Missing PDFium notices' }
    foreach ($lib in $libs) {
        if ($lib.FullName -notmatch '^lib/arm64-v8a/[^/]+\.so$' -or $lib.Length -ne $lib.CompressedLength) { throw "Invalid ABI/path or compression: $lib" }
        [IO.Compression.ZipFileExtensions]::ExtractToFile($lib, $temp, $true)
        $elf = & $readelf -h -l -W $temp
        if ($LASTEXITCODE -or !($elf -match 'Machine:\s+AArch64') -or !($elf -match 'Class:\s+ELF64')) { throw "Invalid ELF: $lib" }
        $loads = @($elf | Where-Object { $_ -match '^\s*LOAD\s' })
        if (!$loads.Count) { throw "Missing LOAD: $lib" }
        foreach ($line in $loads) {
            if ([Convert]::ToInt64(($line.Trim() -split '\s+')[-1],16) -lt 16384) { throw "Invalid alignment: $line" }
        }
        if ($lib.Name -eq 'libreader.so') {
            $exports = & $readelf --dyn-syms -W $temp
            foreach ($entry in 'open','size','render','close','navigation','attachment','search','export','allowForms','text','printable','structure') {
                if (!($exports -match "Java_app_local_pdf_NativeReader_$entry$")) { throw "Missing JNI entry $entry" }
            }
            $dynamic = & $readelf -d $temp
            if (!($dynamic -match 'NEEDED.*libpdfium\.so')) { throw 'Rust not linked to PDFium' }
            if (!($dynamic -match 'NEEDED.*libjnigraphics\.so')) { throw 'Android bitmap API missing' }
        }
        if ($lib.Name -eq 'libpdfium.so') {
            $engineSymbols = & $readelf --dyn-syms -W $temp
            foreach ($entry in 'FPDF_RenderPageBitmap','FPDF_LoadCustomDocument','FPDF_InitLibrary') {
                if (!($engineSymbols -match " $entry$")) { throw "Missing PDFium export $entry" }
            }
        }
        Write-Output "PASS $lib ELF64 AArch64 16KiB"
    }
    $required = @($exports | ForEach-Object { if ($_ -match '\bUND\s+(FPDF\w+)\s*$') { $Matches[1] } })
    if ($required.Count -eq 0) { throw 'No PDFium imports found' }
    $available = @($engineSymbols | ForEach-Object { if ($_ -match '\b\d+\s+(FPDF\w+)\s*$') { $Matches[1] } })
    foreach ($symbol in $required) {
        if ($available -cnotcontains $symbol) { throw "Unresolved PDFium import $symbol" }
    }
    Write-Output "PASS $($required.Count) PDFium imports resolved"
} finally {
    $zip.Dispose()
    Remove-Item -LiteralPath $temp
}
Write-Output "PASS SDK 36 / ZIP 16KiB / $((Get-Item $Apk).Length) bytes"
