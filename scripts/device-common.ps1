#requires -Version 7.2
. "$PSScriptRoot/build-lock.ps1"

function Get-DeviceDirectory([string]$Serial) {
    $dir = Get-BuildDirectory (Split-Path -Parent $PSScriptRoot)
    $hash = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($Serial)))
    [IO.Directory]::CreateDirectory((Join-Path $dir "devices/$hash")).FullName
}

function Invoke-DeviceAdb {
    $command = Get-Command adb -ErrorAction SilentlyContinue
    $adb = if ($command) { $command.Source }
        elseif (Test-Path 'D:\dev\platform-tools\platform-tools\adb.exe') { 'D:\dev\platform-tools\platform-tools\adb.exe' }
        elseif ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe' }
        else { throw 'adb not found' }
    $output = & $adb -s $Serial @args
    if ($LASTEXITCODE) { throw "ADB failed ($($args[0]), exit $LASTEXITCODE)" }
    $output
}

function Get-InstalledIdentity([string]$Package) {
    $paths = @(Invoke-DeviceAdb shell "pm path $Package")
    if (!$paths.Count) { return $null }
    if ($paths.Count -ne 1 -or $paths[0] -notmatch '^package:(/[-A-Za-z0-9._~+=/]+\.apk)$') {
        throw 'Expected one standalone APK'
    }
    $digest = Invoke-DeviceAdb shell "sha256sum $($Matches[1])"
    if ($digest -notmatch '^([a-fA-F0-9]{64})\s') { throw 'Cannot verify installed APK hash' }
    $hash = $Matches[1].ToLowerInvariant()
    $info = (Invoke-DeviceAdb shell "dumpsys package $Package") -join "`n"
    [pscustomobject]@{
        sha256 = $hash
        version = [regex]::Match($info, 'versionName=(\S+)').Groups[1].Value
        code = [regex]::Match($info, 'versionCode=(\d+)').Groups[1].Value
    }
}

function Get-DeviceLease([string]$Directory) {
    $path = Join-Path $Directory 'lease.json'
    if (Test-Path -LiteralPath $path) {
        $lease = Get-Content -Raw -LiteralPath $path | ConvertFrom-Json
        if (!$lease.expires -or !$lease.token) { throw 'Invalid lease record' }
        if ([long]$lease.expires -gt [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()) { return $lease }
    }
}

function Save-DeviceRecord($Record, [string]$Path) {
    $json = ConvertTo-Json -InputObject $Record -Depth 6
    [IO.File]::WriteAllText("$Path.tmp", $json)
    [IO.File]::Move("$Path.tmp", $Path, $true)
}

function Get-ApkBadging($file) {
    $tools = @($env:ANDROID_HOME,$env:ANDROID_SDK_ROOT,'D:\dev\android-sdk') |
            Where-Object { $_ -and (Test-Path "$_/build-tools") } |
            ForEach-Object { Get-ChildItem "$_/build-tools/*/aapt2*" -File | Where-Object BaseName -eq 'aapt2' }
    $aapt = (Get-Command aapt2 -ErrorAction SilentlyContinue).Source
    if (!$aapt) { $aapt = ($tools | Sort-Object FullName -Descending | Select-Object -First 1).FullName }
    if (!$aapt) { throw 'aapt2 required to verify package before installation' }
    $badging = & $aapt dump badging $file.FullName
    if ($LASTEXITCODE) { throw 'APK inspection failed' }
    $badging
}
