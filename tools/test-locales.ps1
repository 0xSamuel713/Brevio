param([Parameter(Mandatory)][string]$Serial,[string]$Sdk=$env:ANDROID_HOME)
$ErrorActionPreference='Stop'
$adb=Join-Path $Sdk 'platform-tools/adb.exe'
function Invoke-ReaderShell([string[]]$Command) {
    $result=& $adb -s $Serial shell @Command
    if($LASTEXITCODE){ throw "adb failed" }
    return $result
}
$package='app.local.pdf'
$old=Invoke-ReaderShell @('cmd','locale','get-app-locales',$package)
if($old -notmatch '\[([^\]]*)\]'){throw 'Cannot read current app language'}
$previous=$Matches[1]
try {
    foreach ($tag in 'en','zh-CN','zh-TW','ms','ja'){
        Invoke-ReaderShell @('am','force-stop',$package)
        Invoke-ReaderShell @('cmd','locale','set-app-locales',$package,'--locales',$tag)
        $actual=Invoke-ReaderShell @('cmd','locale','get-app-locales',$package)
        Write-Output $actual
        if ($actual -notlike "*$tag*"){ throw 'Locale mismatch' }
        $report=Invoke-ReaderShell @('am','instrument','-w','-e','class','app.local.pdf.InteractionTest#localeDialogs','app.local.pdf.test/androidx.test.runner.AndroidJUnitRunner')
        Write-Output $report
        if(!($report -match 'OK \(1 test\)')){ throw "Dialog test failed for $tag" }
    }
} finally {
    $restore=@('cmd','locale','set-app-locales',$package)
    if($previous){ $restore+=@('--locales',$previous) }
    Invoke-ReaderShell $restore
}
