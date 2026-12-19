#requires -Version 7.2
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Status','Acquire','Renew','Install','Check','RunTests','Record','Release')][string]$Action,
    [Parameter(Mandatory)][ValidatePattern('^[\w.:\-]+$')][string]$Serial,
    [ValidatePattern('^[\w.-]{1,60}$')][string]$Owner,
    [string]$Token,
    [ValidateRange(1,240)][int]$Minutes = 30,
    [ValidatePattern('^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$')][string]$Package = 'cn.choconote.jinchi.debug',
    [string]$Apk,
    [string]$TestApk,
    [ValidatePattern('^[\w.-]{1,80}$')][string]$Case,
    [ValidateSet('Passed','Failed','Blocked','Untested')][string]$Result,
    [ValidateSet('Manual','Instrumentation','SystemNotification','ServiceReplay')][string]$Method
)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/device-common.ps1"
$root = Split-Path -Parent $PSScriptRoot
$dir = Get-DeviceDirectory $Serial
$stream = $null
$guard = [IO.File]::Open("$dir/session.lock",'OpenOrCreate','ReadWrite','None')
try {
    $lease = Get-DeviceLease $dir
    $path = "$dir/lease.json"
    $expiry = [DateTimeOffset]::UtcNow.AddMinutes($Minutes).ToUnixTimeSeconds()
    if ($Action -eq 'Status') {
        return [pscustomobject]@{
            occupied = [bool]$lease
            owner = $lease.owner
            checkout = $lease.checkout
            expires = if ($lease) { [DateTimeOffset]::FromUnixTimeSeconds($lease.expires).LocalDateTime }
            package = $lease.package
            sha256 = $lease.sha256
            lastReport = (Get-ChildItem -LiteralPath $dir -Filter 'report-*.json' | Sort-Object Name -Descending | Select-Object -First 1).FullName
        }
    }
    if ($Action -eq 'Acquire') {
        if (!$Owner) { throw 'Specify -Owner (task ID)' }
        if ($lease) { throw "Device occupied by $($lease.owner) at $($lease.checkout)" }
        $lease = [pscustomobject]@{
            owner=$Owner; checkout=$root; package=$Package; token=[guid]::NewGuid().ToString('N')
            expires=$expiry; sha256=$null; build=$null
        }
        Save-DeviceRecord $lease $path
        return $lease
    }
    if (!$lease -or $Token -cne $lease.token -or $root -ne $lease.checkout -or $Package -cne $lease.package) {
        throw 'Missing, expired or foreign lease'
    }
    if ($Action -eq 'Release') { [IO.File]::Delete($path); return }
    if ($Action -eq 'Renew') {
        $lease.expires = $expiry
        Save-DeviceRecord $lease $path
        return
    }

    $expected = $lease.sha256
    if ($Action -eq 'Install' -or ($Action -eq 'Check' -and !$expected)) {
        if (!$Apk) { throw 'Supply -Apk to establish the candidate' }
    }
    if ($Apk) {
        $file = Get-Item -LiteralPath $Apk
        if ($file.Extension -ne '.apk') { throw 'Expected an APK' }
        $hash = (Get-FileHash -LiteralPath $file.FullName).Hash.ToLowerInvariant()
        if ($expected -and $hash -ne $expected) { throw 'Candidate changed. Start another session.' }
        $expected = $hash
    }
    if (!$expected) { throw 'Run Check -Apk before recording' }
    if ($Action -eq 'RunTests' -and (!$TestApk -or $Package -cne 'cn.choconote.jinchi.debug')) {
        throw 'RunTests requires -TestApk and the debug package'
    }
    if ($Action -in 'Install','RunTests') {
        $installPackage = $Package
        if ($Action -eq 'RunTests') {
            $installPackage += '.test'
            $file = Get-Item -LiteralPath $TestApk
        }
        # Keep the inspected bytes stable while aapt2 and adb open the file on Windows.
        $stream = [IO.File]::OpenRead($file.FullName)
        $installHash = (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($Action -eq 'Install' -and $expected -ne $installHash) { throw 'APK changed before install' }
        if ($Action -eq 'RunTests' -and (Get-InstalledIdentity $Package).sha256 -ne $expected) {
            throw 'Target APK changed before tests'
        }
        if ($Package -cne 'cn.choconote.jinchi.debug') { throw 'Only debug install is supported' }
        $badging = @(Get-ApkBadging $file)
        if (!$badging.Count -or $badging[0] -cnotlike "package: name='$installPackage' *" -or
            ($Action -eq 'Install' -and $badging -notcontains 'application-debuggable')) {
            throw 'Unexpected APK identity'
        }
        $output = if ($Action -eq 'Install') { Invoke-DeviceAdb install -r $file.FullName }
            else { Invoke-DeviceAdb install -r -t $file.FullName }
        if ($output -notcontains 'Success') { throw 'Installation failed' }
        if ($Action -eq 'RunTests') {
            if ((Get-InstalledIdentity $installPackage).sha256 -ne $installHash) { throw 'Unexpected test APK' }
            $Case = 'ReleaseFeedbackDeviceTest'
            $Method = 'Instrumentation'
            $lines = @(Invoke-DeviceAdb shell am instrument -w -r -e class "com.campuseats.$Case" "$installPackage/androidx.test.runner.AndroidJUnitRunner")
            $passed = @($lines -match '^OK \([1-9]\d* tests?\)\s*$')
            $Result = if ($passed.Count -eq 1 -and ($lines -match '^INSTRUMENTATION_CODE: -1\s*$') -and
                !($lines -match '^INSTRUMENTATION_STATUS_CODE: -[1234]|^FAILURES!!!')) { 'Passed' } else { 'Failed' }
        }
    }
    $identity = Get-InstalledIdentity $Package
    if (!$identity -or $identity.sha256 -ne $expected) { throw 'Installed APK absent or different. Evidence refused.' }
    if (!(Get-DeviceLease $dir)) { throw 'Lease expired during ADB operation' }
    if (!$lease.sha256) {
        $lease.sha256 = $expected
        $build = Join-Path (Get-BuildDirectory $root) "apk-$expected.json"
        if (Test-Path -LiteralPath $build) { $lease.build = Get-Content -Raw -LiteralPath $build | ConvertFrom-Json }
        Save-DeviceRecord $lease $path
    }
    if ($Action -notin 'Record','RunTests') { return $identity }
    if (!$Case -or !$Method -or !$Result) { throw 'Provide -Case, -Method and -Result' }
    $report = [ordered]@{
        utc=[DateTimeOffset]::UtcNow.ToString('o'); owner=$lease.owner; package=$Package
        device=(Split-Path -Leaf $dir).Substring(0,12); model=(Invoke-DeviceAdb shell 'getprop ro.product.model')
        apk=$identity; build=$lease.build; checkoutHead=(git -C $root rev-parse HEAD)
        dirty=[bool](git -C $root status --porcelain); scenario=$Case; method=$Method; reportedResult=$Result
    }
    if ($Action -eq 'RunTests') {
        $report.testApk = $installHash
        $report.summary = $passed -join ' '
    }
    $dest = "$dir/report-$(Get-Date -Format yyyyMMdd-HHmmssfff)-$([guid]::NewGuid().ToString('N')).json"
    Save-DeviceRecord $report $dest
    Write-Output $dest
    if ($Action -eq 'RunTests' -and $Result -ne 'Passed') { throw "Device suite incomplete or failed. See $dest" }
} finally {
    if ($stream) { $stream.Dispose() }
    $guard.Dispose()
}
