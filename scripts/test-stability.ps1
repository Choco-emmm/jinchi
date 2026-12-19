#requires -Version 7.2
param([ValidateRange(1,20)][int]$Runs=20, [ValidateSet('app','release-tools')][string]$Module='app')
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/build-lock.ps1"
$dir = Get-BuildDirectory (Split-Path -Parent $PSScriptRoot)
$files = @(Get-ChildItem -LiteralPath $dir -Filter "run-*.log.$Module.json" -File |
    Sort-Object Name -Descending | Select-Object -First $Runs)
Write-Host "$Module : $($files.Count) fresh runs (including targeted tests)"
$events = foreach ($file in $files) {
    $record = Get-Content -LiteralPath $file.FullName -Raw | ConvertFrom-Json
    foreach ($event in $record.events) {
        [pscustomobject]@{ Test=$event.test; Outcome=$event.outcome; Log=$file.Name.Replace(".$Module.json",'') }
    }
}
$events | Group-Object Test -CaseSensitive | Sort-Object Count -Descending | ForEach-Object {
    [pscustomobject]@{
        Test=$_.Name
        Recovered=@($_.Group | Where-Object Outcome -eq 'Recovered').Count
        Failed=@($_.Group | Where-Object Outcome -eq 'Failed').Count
        LastLog=$_.Group[0].Log
    }
}
