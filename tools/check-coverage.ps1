param([string]$Root = (Split-Path $PSScriptRoot))
$ErrorActionPreference='Stop'
$features=@(Get-Content -Encoding utf8 (Join-Path $Root 'docs/FEATURES.md') | Where-Object {$_ -match '^- \[.\] F\d{3}　'})
$rows=@(Get-Content -Encoding utf8 (Join-Path $Root 'docs/CHECKLIST.md') | Where-Object {$_ -match '^\|F\d{3}\|'})
if ($features.Count -ne 129 -or $rows.Count -ne 129){throw 'Expected 129 features and 129 evidence rows'}
$statuses=for ($i=0;$i -lt 129;$i++){
    $id='F{0:000}' -f ($i+1)
    $cells=$rows[$i].Split('|')
    if ($cells.Count -ne 9 -or $cells[1] -cne $id -or !$cells[2] -or !$cells[4] -or !$cells[5] -or !$cells[6] -or !$cells[7]){throw "Missing evidence or sequence mismatch at $id"}
    $expected="$id　$($cells[2])（$($cells[4])）"
    if ($features[$i].Substring(6) -cne $expected){throw "Feature mismatch at $id"}
    $cells[4]
}
$statuses | Group-Object | ForEach-Object { Write-Output "$($_.Name) $($_.Count)" }
$keys=$null
foreach ($file in Get-ChildItem (Join-Path $Root 'app/src/main/res/values*/strings.xml')){
    $names=@(([xml](Get-Content -Encoding utf8 -Raw $file.FullName)).resources.string | ForEach-Object {$_.GetAttribute('name')} | Sort-Object)
    if ($null -eq $keys){$keys=$names}
    if (($names -join '|') -cne ($keys -join '|') -or ($names | Select-Object -Unique).Count -ne $names.Count){throw "String resource mismatch in $file"}
    Write-Output "$($file.Directory.Name) $($names.Count)"
}
if(!$keys){throw 'No string resources found'}
