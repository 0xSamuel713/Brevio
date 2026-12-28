$ErrorActionPreference='Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $meta = cargo metadata --offline --format-version 1 --locked --manifest-path core/Cargo.toml --filter-platform aarch64-linux-android | ConvertFrom-Json
    if ($LASTEXITCODE) { throw "cargo metadata failed" }
    $out = [System.Text.StringBuilder]::new()
    foreach ($p in ($meta.packages | Sort-Object name,version)) {
        if (!$p.source) {continue}
        $null=$out.AppendLine("==== $($p.name) $($p.version)  $($p.license)  $($p.repository) ====")
        $root=Split-Path $p.manifest_path
        $licenses=@(Get-ChildItem $root -File | Where-Object Name -Match '^(LICEN[CS]E|NOTICE|COPYING|COPYRIGHT|UNLICENSE)')
        if (!$licenses.Count) {Write-Output "Review $($p.name) $($p.license)"}
        foreach ($file in $licenses) {
            $null=$out.AppendLine($file.Name).AppendLine([IO.File]::ReadAllText($file.FullName))
        }
    }
    $out.ToString()|Set-Content -Encoding UTF8 app/src/main/assets/notices/rust-third-party.txt
} finally {Pop-Location}
