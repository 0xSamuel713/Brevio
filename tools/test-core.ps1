$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot
$bin=Join-Path $root 'vendor/pdfium/win-x64/bin'
if ((Get-FileHash "$bin/pdfium.dll").Hash -ne '1E87882FD4E480FC1CED12D6FB5C1B39F0D920F00A228832422CC8BBC128CB8F') {throw 'PDFium checksum mismatch'}
$prev=$env:Path
try {
    $env:Path="$bin;$HOME\.cargo\bin;$prev"
    cargo test --manifest-path "$root/core/Cargo.toml" --locked -- --test-threads=1
    if($LASTEXITCODE){throw 'Rust test failed'}
} finally {$env:Path=$prev}
