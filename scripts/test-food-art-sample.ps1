#requires -Version 7.2
$ErrorActionPreference = 'Stop'
$sample = & "$PSScriptRoot/new-food-art-sample.ps1" -Day '2026-12-20' | ConvertFrom-Json
$lunch, $dinner = $sample.groupBuyActivities
if ($sample.mode -ne 'FULL' -or !$sample.exportedAtEpochMillis -or
    $sample.merchants.Count -lt 1 -or ($sample.merchants | Where-Object { !$_.supplyMode }).Count -ne 0 -or
    $sample.groupBuyActivities.Count -ne 2 -or
    $sample.pantryItems.Count -lt 4 -or
    $lunch.merchantId -ne $dinner.merchantId -or $lunch.mealSlot -ne 'LUNCH' -or
    $dinner.mealSlot -ne 'DINNER' -or $lunch.summary -ne '斑斓素米' -or
    $dinner.summary -ne '玄米青苹果米堡' -or
    $lunch.cutoffAtEpochMillis -ne 1797822000000) {
    throw 'Expected valid FULL backup sample with two distinct menus and synthetic pantry items'
}
