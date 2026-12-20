#requires -Version 7.2
$ErrorActionPreference = 'Stop'
$sample = & "$PSScriptRoot/new-food-art-sample.ps1" -Day '2026-12-20' | ConvertFrom-Json
$lunch, $dinner = $sample.groupBuyActivities
if ($sample.mode -ne 'FULL' -or $sample.groupBuyActivities.Count -ne 2 -or
    $lunch.merchantId -ne $dinner.merchantId -or $lunch.mealSlot -ne 'LUNCH' -or
    $dinner.mealSlot -ne 'DINNER' -or $lunch.summary -ne '斑斓素米' -or
    $dinner.summary -ne '玄米青苹果米堡' -or
    $lunch.cutoffAtEpochMillis -ne 1797822000000) {
    throw 'Expected two distinct menus with lunch closing at 11:00 UTC+8 tomorrow'
}
