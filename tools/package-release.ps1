param([switch]$Initialize,[string]$Sdk=$env:ANDROID_HOME)
$ErrorActionPreference="Stop"
$dir=Join-Path $env:LOCALAPPDATA 'Brevio/Signing'
$store=Join-Path $dir 'brevio-release.p12'
$pass=Join-Path $dir 'password.dpapi'
$alias='brevio'
$root=Split-Path $PSScriptRoot
$bt=Join-Path $Sdk 'build-tools/36.0.0'
if ($Initialize) {
    if (Test-Path -LiteralPath $dir) {throw 'Key directory already exists. Never replace it.'}
    $folder=New-Item -ItemType Directory -Path $dir -Force
    $acl=Get-Acl $dir
    $acl.SetAccessRuleProtection($true,$false)
    $sid=[Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new($sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow'))
    Set-Acl -Path $dir -AclObject $acl
    $bytes=[byte[]]::new(36)
    [Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
    $secure=ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
    [Array]::Clear($bytes,0,$bytes.Length)
    $secure|ConvertFrom-SecureString|Set-Content -LiteralPath $pass -NoNewline
}
if (!(Test-Path -LiteralPath $pass)) {throw 'Missing local key protection file'}
$secret=Get-Content -Raw -LiteralPath $pass|ConvertTo-SecureString
function Invoke-BrevioKeyCommand([scriptblock]$Command) {
    try {
        $env:BREVIO_SIGNING_SECRET=([pscredential]::new('local',$secret)).GetNetworkCredential().Password
        & $Command
        if ($LASTEXITCODE) {throw 'Signing tool failed'}
    } finally {Remove-Item Env:BREVIO_SIGNING_SECRET -ErrorAction SilentlyContinue}
}
if ($Initialize) {
    Invoke-BrevioKeyCommand {
        & keytool.exe -genkeypair -storetype PKCS12 -keystore $store -storepass:env BREVIO_SIGNING_SECRET -alias $alias -keyalg RSA -keysize 4096 -validity 15000 -dname 'CN=Brevio Android Release' -noprompt
    }
    Invoke-BrevioKeyCommand {
        & keytool.exe -exportcert -keystore $store -storepass:env BREVIO_SIGNING_SECRET -alias $alias -file "$dir/certificate.der"
    }
    (Get-FileHash "$dir/certificate.der").Hash | Set-Content "$PSScriptRoot/release-cert.sha256"
    return
}
$pin=(Get-Content "$PSScriptRoot/release-cert.sha256" -Raw).Trim()
if ($pin -notmatch '^[0-9a-f]{64}$' -or (Get-FileHash "$dir/certificate.der").Hash -ne $pin) {throw 'Unexpected signing identity'}
Push-Location $root
try {
    $src='app/build/outputs/apk/release/app-release-unsigned.apk'
    $info=(& "$bt/aapt.exe" dump badging $src) -join "`n"
    if ($LASTEXITCODE -or $info -notmatch "package: name='app.brevio.reader' versionCode='(\d+)' versionName='([\d.]+)'" -or $info.Contains('application-debuggable')) {throw 'Expected production release build'}
    $version=$Matches[2]
    & "$PSScriptRoot/verify-apk.ps1" $src $Sdk
    $dest="dist/$version"
    New-Item -ItemType Directory -Force -Path $dest|Out-Null
    $output="$dest/Brevio-$version-arm64.apk"
    $signer="$bt/apksigner.bat"
    $temp="app/build/outputs/apk/release/Brevio-signed.apk"
    Invoke-BrevioKeyCommand {
        & $signer sign --ks $store --ks-key-alias $alias --ks-pass env:BREVIO_SIGNING_SECRET --v4-signing-enabled false --out $temp $src
    }
    $report=& $signer verify --verbose --print-certs $temp
    if ($LASTEXITCODE -or !($report -match "Signer #1 certificate SHA-256 digest: $pin") -or !($report -match 'Number of signers: 1$')) {throw 'Signature verification failed'}
    $report
    & "$PSScriptRoot/verify-apk.ps1" $temp $Sdk
    Copy-Item -LiteralPath $temp -Destination $output
    Get-FileHash $output
} finally { Pop-Location }

