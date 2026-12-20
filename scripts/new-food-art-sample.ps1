#requires -Version 7.2
[CmdletBinding()]
param([datetime]$Day = [datetime]'2026-12-20')

$ErrorActionPreference = 'Stop'
$dayText = $Day.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
$merchantId = 'synthetic-merchant-food-art-01'
$createdAt = [DateTimeOffset]::Parse("$dayText`T08:00:00+08:00").ToUnixTimeMilliseconds()
$nextDay = $Day.Date.AddDays(1).ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
$lunchCutoff = [DateTimeOffset]::Parse("$nextDay`T11:00:00+08:00").ToUnixTimeMilliseconds()
$dinnerCutoff = [DateTimeOffset]::Parse("$nextDay`T17:00:00+08:00").ToUnixTimeMilliseconds()

$sample = [ordered]@{
    schemaVersion = 2
    mode = 'FULL'
    generatedFor = $dayText
    privacy = [ordered]@{ synthetic = $true; containsPersonalData = $false; containsPhotos = $false; source = 'food-art-issue-431' }
    merchants = @([ordered]@{ id = $merchantId; name = '合成早餐店'; aliases = @('合成早餐'); source = 'synthetic' })
    groupBuyActivities = @(
        [ordered]@{ id = 'synthetic-food-art-lunch-01'; merchantId = $merchantId; activityMode = 'CAMPUS_GROUP_MEAL'; channelEntryId = 'synthetic-channel-food-art-01'; openAtEpochMillis = $createdAt; cutoffAtEpochMillis = $lunchCutoff; cutoffIsEstimated = $false; pickupAtEpochMillis = $lunchCutoff + 45 * 60 * 1000; summary = '斑斓素米'; mealSlot = 'LUNCH'; isClosed = $false; disposition = 'ACTIVE'; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
        [ordered]@{ id = 'synthetic-food-art-dinner-01'; merchantId = $merchantId; activityMode = 'CAMPUS_GROUP_MEAL'; channelEntryId = 'synthetic-channel-food-art-01'; openAtEpochMillis = $createdAt; cutoffAtEpochMillis = $dinnerCutoff; cutoffIsEstimated = $false; pickupAtEpochMillis = $dinnerCutoff + 45 * 60 * 1000; summary = '玄米青苹果米堡'; mealSlot = 'DINNER'; isClosed = $false; disposition = 'ACTIVE'; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
    )
    foodArtCases = @(
        [ordered]@{ item = '斑斓素米'; expectedArtKey = 'food_b01_rice_bread_pandan'; expectedSource = 'item' }
        [ordered]@{ item = '玄米青苹果米堡'; expectedArtKey = 'food_b02_apple'; expectedSource = 'item' }
        [ordered]@{ item = '素贝'; expectedArtKey = 'food_b03_bagel_plain'; expectedSource = 'item' }
        [ordered]@{ item = '111'; expectedArtKey = 'food_g01_plate'; expectedSource = 'fallback' }
    )
}
$sample | ConvertTo-Json -Depth 8
