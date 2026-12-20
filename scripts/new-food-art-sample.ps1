#requires -Version 7.2
[CmdletBinding()]
param([datetime]$Day = [datetime]'2026-12-20')

$ErrorActionPreference = 'Stop'
$dayText = $Day.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
$merchantId = 'synthetic-merchant-food-art-01'
$bagelMerchantId = 'synthetic-merchant-food-art-02'
$channelId = 'synthetic-channel-food-art-01'
$createdAt = [DateTimeOffset]::Parse("$dayText`T08:00:00+08:00").ToUnixTimeMilliseconds()
$nextDayDate = $Day.Date.AddDays(1)
$nextDay = $nextDayDate.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
$todayEpochDay = [int]([DateTimeOffset]::Parse("$dayText`T00:00:00+00:00").ToUnixTimeSeconds() / 86400)
$nextEpochDay = $todayEpochDay + 1
$lunchCutoff = [DateTimeOffset]::Parse("$nextDay`T11:00:00+08:00").ToUnixTimeMilliseconds()
$dinnerCutoff = [DateTimeOffset]::Parse("$nextDay`T17:00:00+08:00").ToUnixTimeMilliseconds()

$sample = [ordered]@{
    schemaVersion = 2
    mode = 'FULL'
    exportedAtEpochMillis = $createdAt
    generatedFor = $dayText
    privacy = [ordered]@{ synthetic = $true; containsPersonalData = $false; containsPhotos = $false; source = 'food-art-issue-431' }
    merchants = @(
        [ordered]@{ id = $merchantId; name = '合成早餐店'; aliases = @('合成早餐'); supplyMode = 'CAMPUS_GROUP_MEAL'; source = 'synthetic' }
        [ordered]@{ id = $bagelMerchantId; name = '合成贝果铺'; aliases = @('合成贝果'); supplyMode = 'DELIVERY'; source = 'synthetic' }
    )
    channels = @(
        [ordered]@{ id = $channelId; merchantId = $merchantId; platform = 'WECHAT_GROUP'; label = '合成团餐群'; rawTarget = 'campus-eats://synthetic-food-art-01'; isPreferred = $true }
    )
    groupBuyActivities = @(
        [ordered]@{ id = 'synthetic-food-art-lunch-01'; merchantId = $merchantId; activityMode = 'CAMPUS_GROUP_MEAL'; channelEntryId = $channelId; openAtEpochMillis = $createdAt; cutoffAtEpochMillis = $lunchCutoff; cutoffIsEstimated = $false; pickupAtEpochMillis = $lunchCutoff + 45 * 60 * 1000; summary = '斑斓素米'; mealDateEpochDay = $nextEpochDay; mealSlot = 'LUNCH'; bookingState = 'ACCEPTING'; isClosed = $false; disposition = 'ACTIVE'; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
        [ordered]@{ id = 'synthetic-food-art-dinner-01'; merchantId = $merchantId; activityMode = 'CAMPUS_GROUP_MEAL'; channelEntryId = $channelId; openAtEpochMillis = $createdAt; cutoffAtEpochMillis = $dinnerCutoff; cutoffIsEstimated = $false; pickupAtEpochMillis = $dinnerCutoff + 45 * 60 * 1000; summary = '玄米青苹果米堡'; mealDateEpochDay = $nextEpochDay; mealSlot = 'DINNER'; bookingState = 'ACCEPTING'; isClosed = $false; disposition = 'ACTIVE'; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
    )
    pantryItems = @(
        [ordered]@{ id = 'synthetic-pantry-01'; merchantId = $merchantId; itemName = '斑斓素米'; quantity = 3; unit = '个'; storageType = 'FREEZER'; expiresOnEpochDay = $nextEpochDay; referencePriceCents = 1200; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
        [ordered]@{ id = 'synthetic-pantry-02'; merchantId = $merchantId; itemName = '玄米青苹果米堡'; quantity = 2; unit = '个'; storageType = 'FRIDGE'; expiresOnEpochDay = $nextEpochDay + 1; referencePriceCents = 1600; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
        [ordered]@{ id = 'synthetic-pantry-03'; merchantId = $bagelMerchantId; itemName = '全麦黑芝麻素贝'; quantity = 4; unit = '个'; storageType = 'FREEZER'; expiresOnEpochDay = $nextEpochDay + 3; referencePriceCents = 550; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
        [ordered]@{ id = 'synthetic-pantry-04'; merchantId = $bagelMerchantId; itemName = '桑葚肉桂无花果素贝（生重100+20）'; quantity = 2; unit = '个'; storageType = 'FREEZER'; expiresOnEpochDay = $nextEpochDay + 4; referencePriceCents = 680; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
        [ordered]@{ id = 'synthetic-pantry-05'; merchantId = $bagelMerchantId; itemName = '桂花拿铁素贝果'; quantity = 1; unit = '个'; storageType = 'ROOM_TEMP'; expiresOnEpochDay = $nextEpochDay; referencePriceCents = 650; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
        [ordered]@{ id = 'synthetic-pantry-06'; merchantId = $merchantId; itemName = '111'; quantity = 1; unit = '份'; storageType = 'ROOM_TEMP'; createdAtEpochMillis = $createdAt; updatedAtEpochMillis = $createdAt }
    )
    meals = @(
        [ordered]@{ id = 'synthetic-meal-01'; merchantId = $merchantId; eatenAtEpochMillis = $createdAt; mealSlot = 'BREAKFAST'; itemNames = @('斑斓素米'); paidPriceCents = 1200; sentiment = 'GOOD' }
    )
    foodArtCases = @(
        [ordered]@{ item = '斑斓素米'; expectedArtKey = 'food_b01_rice_bread_pandan'; expectedSource = 'item' }
        [ordered]@{ item = '玄米青苹果米堡'; expectedArtKey = 'food_b02_apple'; expectedSource = 'item' }
        [ordered]@{ item = '素贝'; expectedArtKey = 'food_b03_bagel_plain'; expectedSource = 'item' }
        [ordered]@{ item = '桑葚肉桂无花果素贝（生重100+20）'; expectedArtKey = 'food_b03_bagel_plain'; expectedSource = 'item' }
        [ordered]@{ item = '桂花拿铁素贝果'; expectedArtKey = 'food_b03_bagel_plain'; expectedSource = 'item' }
        [ordered]@{ item = '111'; expectedArtKey = 'food_g01_plate'; expectedSource = 'fallback' }
    )
}
$sample | ConvertTo-Json -Depth 8
