# Interactive, local only. Pick a new file on offline storage, outside the repository.
param([Parameter(Mandatory)][string]$Destination)
$ErrorActionPreference='Stop'
$dir=Join-Path $env:LOCALAPPDATA 'Brevio/Signing'
$target=[IO.Path]::GetFullPath($Destination)
$repo=[IO.Path]::GetFullPath((Split-Path $PSScriptRoot))+'\'
if ($target.StartsWith($repo,[StringComparison]::OrdinalIgnoreCase) -or
    $target.StartsWith('\\') -or [IO.Path]::GetExtension($target) -ne '.p12' -or
    (Test-Path -LiteralPath $target)) {throw 'Choose a new local .p12 outside the project'}
$secret=Get-Content -Raw -LiteralPath "$dir/password.dpapi" | ConvertTo-SecureString
$one=Read-Host 'New offline backup password (at least 16 characters)' -AsSecureString
$two=Read-Host 'Confirm backup password' -AsSecureString
if ($one.Length -lt 16 -or ([pscredential]::new('local',$one)).GetNetworkCredential().Password -cne ([pscredential]::new('local',$two)).GetNetworkCredential().Password) {throw 'Passwords do not match or too short'}
$cert=[IO.Path]::GetTempFileName()
try {
    $env:BREVIO_SOURCE_PASS=([pscredential]::new('local',$secret)).GetNetworkCredential().Password
    $env:BREVIO_BACKUP_PASS=([pscredential]::new('local',$one)).GetNetworkCredential().Password
    & keytool.exe -importkeystore -srckeystore "$dir/brevio-release.p12" -srcstoretype PKCS12 -srcstorepass:env BREVIO_SOURCE_PASS -srcalias brevio -destkeystore $target -deststoretype PKCS12 -deststorepass:env BREVIO_BACKUP_PASS -destkeypass:env BREVIO_BACKUP_PASS -destalias brevio -noprompt
    if ($LASTEXITCODE) {throw 'Backup failed'}
    & keytool.exe -exportcert -alias brevio -keystore $target -storepass:env BREVIO_BACKUP_PASS -file $cert
    if ($LASTEXITCODE -or (Get-FileHash $cert).Hash -ne (Get-Content "$PSScriptRoot/release-cert.sha256" -Raw).Trim()) {throw 'Backup identity mismatch'}
    Write-Output 'Backup certificate verified'
} finally {
    Remove-Item Env:BREVIO_SOURCE_PASS,Env:BREVIO_BACKUP_PASS -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $cert
}
