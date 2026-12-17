#requires -Version 7.2
# Run with pwsh -File scripts/test-release-signing.ps1.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

# Isolate the test from signing configuration inherited from the current shell.
foreach ($name in 'KEYSTORE_FILE', 'STORE_PASSWORD', 'KEY_ALIAS', 'KEY_PASSWORD') {
    [Environment]::SetEnvironmentVariable("CAMPUS_EATS_$name", $null, 'Process')
}

$pwsh = Join-Path $PSHOME 'pwsh.exe'
$gradle = Join-Path $PSScriptRoot 'gradle.ps1'

$releaseOutput = & $pwsh -NoProfile -File $gradle ':app:preReleaseBuild' 2>&1
if ($LASTEXITCODE -eq 0 -or ($releaseOutput -join "`n") -notmatch 'Release signing is incomplete') {
    throw "Release should fail with an explicit missing signing error.`n$($releaseOutput -join "`n")"
}

& $pwsh -NoProfile -File $gradle ':app:preDebugBuild'
if ($LASTEXITCODE -ne 0) {
    throw 'Debug prebuild should succeed without release signing.'
}

foreach ($task in ':app:assembleRelease', ':app:bundleRelease') {
    $releaseGraph = & $pwsh -NoProfile -File $gradle $task --dry-run 2>&1
    if ($LASTEXITCODE -ne 0 -or ($releaseGraph -join "`n") -notmatch '(?m)^:app:verifyReleaseSigning SKIPPED') {
        throw "$task should depend on the signing check.`n$($releaseGraph -join "`n")"
    }
}

Write-Host 'Release signing gate and debug prebuild verified.'
