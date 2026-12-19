#requires -Version 7.2
$ErrorActionPreference = 'Stop'
$base = Join-Path ([IO.Path]::GetTempPath()) "jinchi-device-$([guid]::NewGuid().ToString('N'))"
$root = "$base/repo"
function Assert-State($Ok,[string]$Why) { if (!$Ok) { throw $Why } }
function Expect-Blocked([scriptblock]$Call,[string]$Message) {
    try { & $Call | Out-Null } catch { if ($_.Exception.Message -match $Message) { return }; throw }
    throw "Not blocked: $Message"
}
function Invoke-FixtureAdb {
    if ($Serial -ne 'fixture') { throw 'Unexpected serial' }
    if ($args[0] -eq 'install') { return 'Success' }
    switch -Wildcard ($args[1]) {
        'am' { $fixtureResult; 'INSTRUMENTATION_CODE: -1' }
        'pm path *' { 'package:/data/app/fixture/base.apk' }
        'sha256sum *' { "$fixtureHash  /data/app/fixture/base.apk" }
        'dumpsys package *' { 'versionName=1 versionCode=2' }
        'settings get *' { $component }
        'dumpsys notification |*' { $fixtureListeners }
        'dumpsys notification --noredact*' { 'NotificationRecord(x pkg=com.tencent.mm '; 'TestToken'; 'mUpdateTimeMs=1700000000000' }
        'dumpsys window *' { "mCurrentFocus=Window{u0 $Package/test}" }
        'uiautomator dump *' { $fixtureXml }
        'getprop *' { 'fixture' }
        default { throw 'Unexpected ADB invocation' }
    }
}
try {
    New-Item -ItemType Directory -Path "$root/scripts" -Force | Out-Null
    foreach ($name in 'device-common','device-session','notification-preflight','build-lock','test-evidence','test-stability','task-state') {
        Copy-Item "$PSScriptRoot/$name.ps1" "$root/scripts"
    }
    # Override the ADB boundary only in the temporary copy.
    Add-Content "$root/scripts/device-common.ps1" 'function Invoke-DeviceAdb { Invoke-FixtureAdb @args }'
    Add-Content "$root/scripts/device-common.ps1" 'function Get-ApkBadging { "package: name=''$installPackage'' versionCode=''1''"; "application-debuggable" }'
    git -C $root init -q
    git -C $root add .
    git -C $root -c user.email=test@example.invalid -c user.name=Example commit -qm fixture
    git -C $root worktree add -q -b second "$base/linked"
    Assert-State (!$LASTEXITCODE) 'Fixture git setup failed'
    $session = "$root/scripts/device-session.ps1"
    $preflight = "$root/scripts/notification-preflight.ps1"
    $apk = "$root/test.apk"
    Set-Content $apk 'sample'
    $fixtureHash = (Get-FileHash $apk).Hash
    $lease = & $session Acquire -Serial fixture -Owner owner1
    $auth = @{Serial='fixture';Token=$lease.token}
    Expect-Blocked { & "$base/linked/scripts/device-session.ps1" Acquire -Serial fixture -Owner owner2 } 'occupied'
    Expect-Blocked { & $session Release -Serial fixture -Token wrong } 'foreign'
    & $session Renew @auth
    & $session Check @auth -Apk $apk | Out-Null
    & $session Install @auth -Apk $apk | Out-Null
    $fixtureResult = 'OK (12 tests)'
    $testRun = & $session RunTests @auth -TestApk $apk
    Assert-State ((Get-Content $testRun -Raw | ConvertFrom-Json).reportedResult -eq 'Passed') 'Suite parsing'
    $fixtureResult = 'FAILURES!!!'
    Expect-Blocked { & $session RunTests @auth -TestApk $apk } 'suite incomplete'
    $report = & $session Record @auth -Case test -Method ServiceReplay -Result Passed
    Assert-State ((Get-Content $report -Raw | ConvertFrom-Json).apk.sha256 -eq $fixtureHash) 'Missing hash'
    $fixtureHash = '0' * 64
    Expect-Blocked { & $session Record @auth -Case test -Method Manual -Result Passed } 'Evidence refused'
    $fixtureHash = (Get-FileHash $apk).Hash
    $fixtureListeners = @('Live notification listeners (0):')
    $result = & $preflight -Serial fixture
    Assert-State ($result.permission -and $result.issues -contains 'ListenerNotLive') 'Permission mistaken for connection'
    $fixtureListeners += 'ComponentInfo{cn.choconote.jinchi.debug/com.campuseats.notify.CampusEatsNotificationListenerService} (user 0): test'
    $fixtureXml = '<hierarchy rotation="0"><node package="cn.choconote.jinchi.debug" resource-id="watch_manage_1"><node text="sample"/><node text="按条件 · 纯本地"/></node><node resource-id="watch_toggle_1" checked="true"/></hierarchy>'
    $result = & $preflight -Serial fixture -Source sample -Marker TestToken -RequireReady
    Assert-State ($result.ready -and $result.receipts.Count -eq 1) 'Missed local source or delivery'
    $branchName = git -C $root branch --show-current
    $state = & "$root/scripts/task-state.ps1" -Task fixture -Record -Base HEAD -Integration $branchName -Serial fixture | ConvertFrom-Json
    Assert-State ($state.device.matchingReports.Count -eq 3) 'Lost device evidence'
    $fixtureListeners += 'ComponentInfo{com.campuseats/com.campuseats.notify.CampusEatsNotificationListenerService} (user 0): test'
    Expect-Blocked { & $preflight -Serial fixture -Source sample -RequireReady } 'OtherJinchiListener'
    $leasePath = Join-Path (Split-Path -Parent $report) 'lease.json'
    $lease.expires = 1
    $lease | ConvertTo-Json | Set-Content $leasePath
    $next = & $session Acquire -Serial fixture -Owner owner2
    Expect-Blocked { & $session Release @auth } 'foreign'
    & $session Release -Serial fixture -Token $next.token
    Assert-State (!(& $session Status -Serial fixture).occupied) 'Release failed'

    . "$root/scripts/test-evidence.ps1"
    $out = "$root/app/build/test-results/testDebugUnitTest"
    New-Item -ItemType Directory -Path $out -Force | Out-Null
    Set-Content "$out/TEST-demo.xml" '<testsuite><testcase classname="A" name="check"><failure>secret</failure></testcase><testcase classname="A" name="check"/><testcase classname="B" name="check"><error/></testcase></testsuite>'
    $dir = "$root/.git/campus-builds"
    foreach ($n in 1..21) {
        Show-TestEvidence $root @{':app:testDebugUnitTest'='executed'} ([datetime]::MinValue) "$dir/run-20261219-120000-000-$($n+100).log" *> $null
    }
    $top = & "$root/scripts/test-stability.ps1"
    Assert-State (($top | Where-Object Test -eq 'A#check').Recovered -eq 20) 'Recovery count'
    Assert-State (($top | Where-Object Test -eq 'B#check').Failed -eq 20) 'Failure count'
    Assert-State (!(Select-String -Path "$dir/*.log.app.json" -Pattern secret)) 'Raw error in summary'
    Write-Host 'Device tooling tests passed'
} finally {
    $target = [IO.Path]::GetFullPath($base)
    if ((Split-Path $target -Leaf) -match '^jinchi-device-[a-f0-9]{32}$' -and
        (Split-Path $target -Parent) -eq [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetTempPath())) {
        Remove-Item -LiteralPath $target -Recurse -Force
    }
}
