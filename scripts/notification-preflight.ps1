#requires -Version 7.2
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[\w.:\-]+$')][string]$Serial,
    [ValidatePattern('^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$')][string]$Package = 'cn.choconote.jinchi.debug',
    [string]$Apk,
    [string]$Source,
    [ValidatePattern('^[A-Za-z0-9_-]{6,40}$')][string]$Marker,
    [switch]$RequireReady
)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/device-common.ps1"
$identity = Get-InstalledIdentity $Package
$lease = Get-DeviceLease (Get-DeviceDirectory $Serial)
$expected = if ($Apk) { (Get-FileHash -LiteralPath $Apk).Hash } elseif ($lease.package -ceq $Package) { $lease.sha256 }
$component = "$Package/com.campuseats.notify.CampusEatsNotificationListenerService"
$allowed = (Invoke-DeviceAdb shell 'settings get secure enabled_notification_listeners') -split ':'
# Stop at the next section. Configured listeners are also listed outside the live section.
$live = Invoke-DeviceAdb shell 'dumpsys notification | sed -n "/Live notification listeners/,/Live notification assistants/p" | grep -E "Live notification|CampusEatsNotificationListenerService"'
$connected = @($live | Where-Object { $_ -match 'ComponentInfo\{([^}]+)/com\.campuseats\.notify\.CampusEatsNotificationListenerService\} \(user 0\)' } |
    ForEach-Object { [regex]::Match($_,'ComponentInfo\{([^/]+)/').Groups[1].Value } | Sort-Object -Unique)
$issues = @()
if (!$identity) { $issues += 'NotInstalled' }
if (!$expected) { $issues += 'UnknownCandidate' }
elseif ($identity.sha256 -ne $expected) { $issues += 'DifferentCandidate' }
if ($lease -and ($Package -cne $lease.package -or ($lease.sha256 -and $lease.sha256 -ne $expected))) { $issues += 'LeaseMismatch' }
if ($allowed -cnotcontains $component) { $issues += 'PermissionMissing' }
if ($connected -cnotcontains $Package) { $issues += 'ListenerNotLive' }
if (@($connected | Where-Object { $_ -cne $Package }).Count) { $issues += 'OtherJinchiListener' }
$mode = 'NotChecked'
if ($Source) {
    $mode = 'Unknown'
    $focus = Invoke-DeviceAdb shell 'dumpsys window | grep mCurrentFocus'
    if ($focus -match ([regex]::Escape(" $Package/"))) {
        $raw = (Invoke-DeviceAdb shell 'uiautomator dump /dev/tty') -join ''
        if ($raw -match '(?s)<hierarchy .*?</hierarchy>') {
            $xml = [xml]$Matches[0]
            $rows = @($xml.SelectNodes("//node[starts-with(@resource-id,'watch_manage_')]") |
                Where-Object { $_.package -ceq $Package -and $_.SelectNodes('.//node').text -ccontains $Source })
            if ($rows.Count -eq 1) {
                $toggle = $rows[0].'resource-id'.Replace('watch_manage_', 'watch_toggle_')
                $switch = $xml.SelectSingleNode("//node[@resource-id='$toggle']")
                $mode = if ($switch.checked -ne 'true') { 'DisabledOrHidden' }
                    elseif ($rows[0].SelectNodes('.//node').text -match '条件未配置') { 'NoTrigger' }
                    elseif ($rows[0].SelectNodes('.//node').text -match ' · 纯本地$') { 'Local' }
                    else { 'NonLocalOrUnknown' }
            }
        }
    }
    if ($mode -ne 'Local') { $issues += 'LocalSourceNotVerified' }
} elseif ($RequireReady) { $issues += 'SourceRequired' }

$receipts = @()
if ($Marker) {
    # Filter on device. Never return message bodies, notification keys or sender names.
    $lines = Invoke-DeviceAdb shell "dumpsys notification --noredact | grep -oE 'NotificationRecord\([^ ]+ pkg=[a-zA-Z0-9._]+ |mUpdateTimeMs=[0-9]+|$Marker' || true"
    $current = $null
    foreach ($line in $lines) {
        if ($line -match ' pkg=([\w.]+)') { $current = $Matches[1]; $seen = $false }
        elseif ($line -ceq $Marker) { $seen = $true }
        elseif ($line -match '^mUpdateTimeMs=(\d+)$') {
            if ($seen -and $current -cin @('com.tencent.mm',$Package)) {
                $receipts += [pscustomobject]@{package=$current; updatedUtc=[DateTimeOffset]::FromUnixTimeMilliseconds([long]$Matches[1]).UtcDateTime}
            }
            $current = $null
        }
    }
}
[pscustomobject]@{
    package=$Package; installed=$identity; owner=$lease.owner; live=$connected
    permission=($allowed -ccontains $component); sourceMode=$mode; issues=$issues
    receipts=$receipts; ready=(!$issues.Count -and $mode -eq 'Local')
}
if ($RequireReady -and $issues.Count) { throw "Preflight blocked: $($issues -join ', ')" }
