<#
.SYNOPSIS
    Portable PowerShell wrapper around gradlew.bat for Campus Eats.
.DESCRIPTION
    Ensures a Gradle 8.13-compatible JDK (17 or 21, skipping JDK 25+) and ANDROID_HOME
    are set for this process, forwards all arguments to gradlew.bat, and prints concise
    JUnit failure summaries when a test run fails.
.EXAMPLE
    .\scripts\gradle.ps1 testDebugUnitTest
    .\scripts\gradle.ps1 testDebugUnitTest --tests "com.campuseats.ui.MealCaptureUiTest"
    .\scripts\gradle.ps1 testDebugUnitTest lintDebug assembleDebug
#>
[CmdletBinding()]
param(
    [switch]$Constrained,
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$GradleArgs
)

$ErrorActionPreference = "Stop"
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

. (Join-Path $PSScriptRoot "script-env.ps1")
Add-SystemPathEntries

function Get-JavaMajorVersion([string]$javaHome) {
    $javaExe = Join-Path $javaHome "bin\java.exe"
    if (-not (Test-Path $javaExe)) { return $null }
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $javaExe
    $psi.Arguments = "-version"
    $psi.RedirectStandardError = $true
    $psi.RedirectStandardOutput = $true
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $verOut = $proc.StandardError.ReadToEnd() + "`n" + $proc.StandardOutput.ReadToEnd()
    $proc.WaitForExit()
    if ($verOut -match 'version "(\d+)') {
        return [int]$Matches[1]
    }
    return $null
}

# 1. Resolve a Gradle 8.13-compatible JDK (17..21)
$currentJavaMajor = if ($env:JAVA_HOME) { Get-JavaMajorVersion $env:JAVA_HOME } else { $null }
if (-not $currentJavaMajor -or $currentJavaMajor -lt 17 -or $currentJavaMajor -gt 21) {
    $jdkCandidates = @()
    $userJdks = Join-Path $env:USERPROFILE ".jdks"
    if (Test-Path $userJdks) {
        $jdkCandidates += Get-ChildItem $userJdks -Directory -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '17|21' } |
            Sort-Object Name |
            ForEach-Object { $_.FullName }
    }
    $jdkCandidates += @(
        "D:\coding\jdk-21",
        "D:\coding\jdk-17",
        "C:\Program Files\Eclipse Adoptium\jdk-17*",
        "C:\Program Files\Microsoft\jdk-17*"
    ) | ForEach-Object { Resolve-Path $_ -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Path }

    $resolvedJdk = $null
    foreach ($candidate in ($jdkCandidates | Select-Object -Unique)) {
        $major = Get-JavaMajorVersion $candidate
        if ($major -ge 17 -and $major -le 21) {
            $resolvedJdk = $candidate
            break
        }
    }
    if (-not $resolvedJdk) {
        throw "No compatible JDK (17 or 21) found. Set JAVA_HOME to a JDK 17/21 installation."
    }
    $env:JAVA_HOME = $resolvedJdk
    $env:Path = "$resolvedJdk\bin;$env:Path"
}

# 2. Resolve Android SDK
if (-not $env:ANDROID_HOME -or -not (Test-Path $env:ANDROID_HOME)) {
    $sdkCandidates = @()
    if ($env:ANDROID_SDK_ROOT) { $sdkCandidates += $env:ANDROID_SDK_ROOT }
    $localProps = Join-Path $repoRoot "local.properties"
    if (Test-Path $localProps) {
        $sdkLine = Get-Content $localProps | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($sdkLine) {
            $raw = ($sdkLine -replace '^sdk\.dir=', '').Replace('\:', ':').Replace('\\', '\')
            $sdkCandidates += $raw
        }
    }
    $sdkCandidates += @(
        "D:\dev\android-sdk",
        (Join-Path $env:LOCALAPPDATA "Android\Sdk")
    )
    foreach ($candidate in ($sdkCandidates | Select-Object -Unique)) {
        if ($candidate -and (Test-Path $candidate)) {
            $env:ANDROID_HOME = $candidate
            $env:ANDROID_SDK_ROOT = $candidate
            break
        }
    }
}

. "$PSScriptRoot/build-lock.ps1"
. "$PSScriptRoot/test-evidence.ps1"

# 没写任务名时默认跑 verifyCampus；只传选项（如 --console=plain）也算没写任务，避免空构建打印 BUILD SUCCESSFUL。
$hasTask = @($GradleArgs | Where-Object { $_ -and -not $_.StartsWith('-') }).Count -gt 0
$asksForHelp = @($GradleArgs | Where-Object { $_ -in @('-h', '--help', '-v', '--version', '-?') }).Count -gt 0
if (-not $hasTask -and -not $asksForHelp) { $GradleArgs = @('verifyCampus') + @($GradleArgs) }
if ($Constrained) {
    $GradleArgs += @('--max-workers=2','--build-cache','-Pkotlin.compiler.execution.strategy=in-process',
        '-Dorg.gradle.jvmargs=-Xmx5500m -XX:MaxMetaspaceSize=1024m -Dfile.encoding=UTF-8')
}
if ($GradleArgs -notcontains '--console=plain') { $GradleArgs += '--console=plain' }

$dir = Get-BuildDirectory $repoRoot
$lock = Enter-BuildLock $dir
try {
    Push-Location $repoRoot
    try {
        $started = Get-Date
        $head = git rev-parse --verify HEAD
        if ($LASTEXITCODE) { throw 'Cannot identify starting commit' }
        $dirtyAtStart = [bool](git status --porcelain)
        # Store task progress only. Raw command lines and build output can include private settings.
        $requested = @()
        foreach ($arg in $GradleArgs) {
            if ($arg.StartsWith('-')) { break }
            if ($arg -match '^[:\w-]+$') { $requested += $arg }
        }
        $owner = "$repoRoot pid=$PID tasks=$($requested -join ',') started=$($started.ToString('o'))"
        Set-Content -LiteralPath (Join-Path $dir 'owner.txt') -Encoding UTF8 -Value $owner
        $log = Join-Path $dir ("run-{0:yyyyMMdd-HHmmss-fff}-$PID.log" -f $started)
        Write-Host "Build log: $log"
        Set-Content -LiteralPath $log -Encoding UTF8 -Value "$owner head=$head constrained=$Constrained"
        Get-ChildItem -LiteralPath $dir -File -Filter 'run-*.log' |
            Sort-Object Name -Descending | Select-Object -Skip 30 |
            Where-Object { $_.Name -match '^run-\d{8}-\d{6}-\d{3}-\d+\.log$' } |
            ForEach-Object { Remove-Item -LiteralPath $_.FullName }
        $tasks = @{}
        $exitCode = 130
        try {
            & (Join-Path $repoRoot 'gradlew.bat') @GradleArgs | ForEach-Object {
                if ($_ -match '^> Task (:[\w:-]+)(?: (FAILED|NO-SOURCE|UP-TO-DATE|SKIPPED|FROM-CACHE))?\s*$') {
                    $task = $Matches[1]
                    $tasks[$task] = if ($Matches[2]) { $Matches[2] } else { 'executed' }
                    Add-Content -LiteralPath $log -Encoding UTF8 -Value "$(Get-Date -Format o) $task $($tasks[$task])"
                }
                Write-Output $_
            }
            $exitCode = $LASTEXITCODE
        } finally {
            $endHead = git rev-parse --verify HEAD
            if (!$endHead -or $head -ne $endHead) {
                Write-Warning "HEAD changed during build ($head -> $endHead). Re-run verification."
                if (!$exitCode) { $exitCode = 2 }
            }
            Add-Content -LiteralPath $log -Encoding UTF8 -Value "ended=$(Get-Date -Format o) head=$endHead exit=$exitCode"
        }
        try { Show-TestEvidence $repoRoot $tasks $started $log }
        catch { Write-Warning "Test evidence unavailable: $_" }
        $apk = Join-Path $repoRoot 'app/build/outputs/apk/debug/app-debug.apk'
        if (!$exitCode -and $tasks[':app:assembleDebug'] -in 'executed','UP-TO-DATE','FROM-CACHE' -and
            (Test-Path -LiteralPath $apk -PathType Leaf)) {
            $sha = Get-Sha256Hex $apk
            $manifest = Join-Path $dir "apk-$sha.json"
            $fullPlan = $tasks[':verifyCampus'] -eq 'executed' -and
                !($GradleArgs -match '^(--tests|--exclude-task|-x|--dry-run|-m)($|=)') -and
                !(@(':app:testDebugUnitTest',':release-tools:test',':app:lintDebug',':app:assembleDebug') |
                    Where-Object { $tasks[$_] -notin 'executed','UP-TO-DATE','FROM-CACHE' })
            $build = [ordered]@{
                fullPlan=$fullPlan
                sha256=$sha; checkoutHead=$head; dirty=($dirtyAtStart -or [bool](git status --porcelain))
                checkout=$repoRoot; log=(Split-Path -Leaf $log); utc=[DateTimeOffset]::UtcNow.ToString('o')
                verification=$tasks[':verifyCampus']; appTests=$tasks[':app:testDebugUnitTest']
                releaseTests=$tasks[':release-tools:test']; lint=$tasks[':app:lintDebug']
            }
            $build | ConvertTo-Json | Set-Content -LiteralPath "$manifest.tmp" -Encoding UTF8
            Move-Item -LiteralPath "$manifest.tmp" -Destination $manifest -Force
            if ($fullPlan) {
                $latest = Join-Path (git rev-parse --absolute-git-dir) 'campus-last-verified.json'
                $build | ConvertTo-Json | Set-Content -LiteralPath "$latest.tmp" -Encoding UTF8
                Move-Item -LiteralPath "$latest.tmp" -Destination $latest -Force
            }
            Write-Host "Debug APK SHA-256: $sha"
        }
    } finally { Pop-Location }
} finally { Exit-BuildLock $lock $dir }
exit $exitCode
