package com.campuseats.ui.groupbuy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.campuseats.storage.ActivityCustomEntry
import com.campuseats.storage.BookingState
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.CaptureAuditLog
import com.campuseats.storage.ChannelEntry
import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.Merchant
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantProfile
import com.campuseats.storage.MerchantStance
import com.campuseats.storage.PickupPoint
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.WatchSource
import com.campuseats.parser.WatchSourceType
import com.campuseats.testutil.setThemedContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupBuyDetailOrderingUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now = 1_760_000_000_000L
    private val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    private fun merchant(channels: List<ChannelEntry> = emptyList()) = MerchantProfile(
        merchant = Merchant(
            id = "m1",
            name = "老王黄焖鸡",
            aliases = emptyList(),
            supplyMode = SupplyMode.CAMPUS_GROUP_MEAL,
            stance = MerchantStance.TO_EXPLORE,
            noteUrl = null,
            isArchived = false,
            deletedAtEpochMillis = null,
            createdAtEpochMillis = now,
            updatedAtEpochMillis = now,
        ),
        channels = channels,
        groups = emptyList(),
    )

    private fun campusActivity(
        summary: String = "午餐黄焖鸡 15 元，三饭南门和学校南门都送。",
        customEntry: ActivityCustomEntry? = null,
        channelEntryId: String? = null,
    ) = GroupBuyActivity(
        id = "a1",
        merchantId = "m1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = channelEntryId,
        customEntry = customEntry,
        openAtEpochMillis = now - 3_600_000L,
        cutoffAtEpochMillis = now + 3_600_000L,
        cutoffIsEstimated = false,
        pickupAtEpochMillis = today.atTime(12, 10).atZone(zone).toInstant().toEpochMilli(),
        summary = summary,
        isClosed = false,
        disposition = GroupBuyDisposition.PENDING,
        manuallyEdited = false,
        bookingState = BookingState.ACCEPTING,
        mealSlot = CampusMealSlot.LUNCH,
        mealDateEpochDay = today.toEpochDay(),
        providedPickupPointIds = listOf("pp-1"),
        createdAtEpochMillis = now,
        updatedAtEpochMillis = now,
    )

    @Test
    fun rawMessageSummary_expandsAndCollapses_andSourceLivesInMoreMenu() {
        val longBody = "今天午餐老王黄焖鸡开团啦！11点半截单，三饭南门和学校南门都能送，麻烦大家在群里接龙时写清楚取餐点与辣度备注，感谢配合！"
        val audit = CaptureAuditLog(
            id = "log-1",
            sourceName = "三饭老王黄焖鸡②群",
            channelId = "wx",
            title = "三饭老王黄焖鸡②群",
            bodyPreview = longBody,
            outcome = "AutoPromoted",
            cleaned = false,
            leadId = null,
            activityId = "a1",
            rejectReason = null,
            hitKeyword = "开团",
            createdAtEpochMillis = now - 600_000L,
        )
        var openedMerchant = false

        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = campusActivity(),
                merchants = listOf(merchant()),
                merchantName = "老王黄焖鸡",
                channels = emptyList(),
                orders = emptyList(),
                pickupPoints = listOf(PickupPoint("pp-1", "三饭南门", emptyList(), 0, now, now)),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                captureAudit = audit,
                onBack = {},
                onEdit = {},
                onOpenMerchantDetail = { openedMerchant = true },
            )
        }

        // 原消息摘要可见，可展开原文与收起原文。
        composeRule.onNodeWithTag("activity_detail_raw_message").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_raw_toggle").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("展开原文").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_raw_toggle").performClick()
        composeRule.onNodeWithText(longBody).assertIsDisplayed()
        composeRule.onNodeWithText("收起原文").assertIsDisplayed()

        // 来源配置与管理收进右上角更多菜单，不占据正文。
        composeRule.onNodeWithText("来源：三饭老王黄焖鸡②群 · 命中开团词“开团”").assertDoesNotExist()
        composeRule.onNodeWithTag("activity_detail_more").performClick()
        composeRule.onNodeWithTag("activity_detail_more_source_info").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_more_merchant").performClick()
        assertThat(openedMerchant).isTrue()
    }

    @Test
    fun missingRawMessage_doesNotFabricateExcerptOrToggle() {
        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = campusActivity(summary = ""),
                merchants = listOf(merchant()),
                merchantName = "老王黄焖鸡",
                channels = emptyList(),
                orders = emptyList(),
                pickupPoints = emptyList(),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                captureAudit = null,
                onBack = {},
                onEdit = {},
            )
        }

        composeRule.onNodeWithTag("activity_detail_raw_message").assertDoesNotExist()
        composeRule.onNodeWithTag("activity_detail_raw_toggle").assertDoesNotExist()
    }

    @Test
    fun orderingAction_distinguishesJielong_link_andWechatGroup_withoutRecordingJoin() {
        val jielongChannel = ChannelEntry(
            id = "ch-jl",
            merchantId = "m1",
            platform = ChannelPlatform.MINI_PROGRAM,
            label = "群接龙",
            rawTarget = "https://example.com/jielong",
            isPreferred = true,
            createdAtEpochMillis = now,
        )
        val webChannel = ChannelEntry(
            id = "ch-web",
            merchantId = "m1",
            platform = ChannelPlatform.CUSTOM_LINK,
            label = "下单网页",
            rawTarget = "https://example.com/order",
            isPreferred = true,
            createdAtEpochMillis = now,
        )
        val wechatChannel = ChannelEntry(
            id = "ch-wx",
            merchantId = "m1",
            platform = ChannelPlatform.WECHAT_GROUP,
            label = "拼单群",
            rawTarget = "三饭老王黄焖鸡②群",
            isPreferred = true,
            createdAtEpochMillis = now,
        )
        assertThat(resolveOrderActionLabel(jielongChannel)).isEqualTo("打开接龙")
        assertThat(resolveOrderActionLabel(webChannel)).isEqualTo("前往下单")
        assertThat(resolveOrderActionLabel(wechatChannel)).isEqualTo("复制群名并打开微信")

        var launched: ChannelEntry? = null
        var joinedCalled = false
        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = campusActivity(channelEntryId = "ch-jl"),
                merchants = listOf(merchant(listOf(jielongChannel))),
                merchantName = "老王黄焖鸡",
                channels = listOf(jielongChannel),
                orders = emptyList(),
                pickupPoints = emptyList(),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                onLaunchChannel = { launched = it },
                onJoinCampus = { _, _ -> joinedCalled = true },
                onBack = {},
                onEdit = {},
            )
        }

        composeRule.onNodeWithTag("activity_detail_channel").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("打开接龙").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_channel").performClick()
        assertThat(launched).isEqualTo(jielongChannel)
        assertThat(joinedCalled).isFalse()

        composeRule.onNodeWithText("我已下单，记到今日").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun noDirectChannel_withMerchantContact_showsContactBossDialogAndCopiesWithoutJoining() {
        val contact = MerchantContact(
            merchantId = "m1",
            id = "c1",
            wechatId = "laowang_wx",
            phone = "13800138000",
            joinInstructions = "加微信备注学校楼栋进群",
        )
        var copied: Pair<String, String>? = null
        var joinedCalled = false

        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = campusActivity(),
                merchants = listOf(merchant()),
                merchantName = "老王黄焖鸡",
                channels = emptyList(),
                orders = emptyList(),
                pickupPoints = emptyList(),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                merchantContacts = listOf(contact),
                onCopyText = { label, text -> copied = label to text },
                onJoinCampus = { _, _ -> joinedCalled = true },
                onBack = {},
                onEdit = {},
            )
        }

        composeRule.onNodeWithTag("activity_detail_contact_boss").performScrollTo().performClick()
        composeRule.onNodeWithText("微信号：laowang_wx").assertIsDisplayed()
        composeRule.onNodeWithText("电话：13800138000").assertIsDisplayed()
        composeRule.onNodeWithText("加微信备注学校楼栋进群").assertIsDisplayed()
        composeRule.onNodeWithTag("contact_copy_wechat_0").performClick()
        assertThat(copied).isEqualTo("微信号" to "laowang_wx")
        assertThat(joinedCalled).isFalse()
    }

    @Test
    fun noChannelAndNoContact_showsHonestFallbackHintAndManualActions() {
        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = campusActivity(),
                merchants = listOf(merchant()),
                merchantName = "老王黄焖鸡",
                channels = emptyList(),
                orders = emptyList(),
                pickupPoints = emptyList(),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                onCopyMerchantName = {},
                onBack = {},
                onEdit = {},
            )
        }

        composeRule.onNodeWithTag("activity_detail_no_channel_hint").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_open_merchant").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_copy_merchant").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun multipleGroupSources_promptsSelectionBeforeShowingPasteSearchLaunch() {
        val sources = listOf(
            WatchSource(
                id = "s1",
                merchantId = "m1",
                sourceName = "黄焖鸡①群",
                sourceType = WatchSourceType.GROUP_CHAT,
                enabled = true,
                createdAtEpochMillis = now,
            ),
            WatchSource(
                id = "s2",
                merchantId = "m1",
                sourceName = "黄焖鸡②群",
                sourceType = WatchSourceType.GROUP_CHAT,
                enabled = true,
                createdAtEpochMillis = now,
            ),
        )
        var launched: ChannelEntry? = null

        composeRule.setThemedContent {
            GroupBuyActivityDetailScreen(
                activity = campusActivity(),
                merchants = listOf(merchant()),
                merchantName = "老王黄焖鸡",
                channels = emptyList(),
                orders = emptyList(),
                pickupPoints = emptyList(),
                rememberedPickupPointId = null,
                importedOrderIds = emptySet(),
                watchSources = sources,
                zoneId = zone,
                nowEpochMillis = now,
                todayEpochDay = today.toEpochDay().toInt(),
                onLaunchChannel = { launched = it },
                onBack = {},
                onEdit = {},
            )
        }

        composeRule.onNodeWithText("请选择要搜索的群").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_group_launch").assertDoesNotExist()
        composeRule.onNodeWithTag("activity_group_choice_s2").performScrollTo().performClick()
        composeRule.onNodeWithText("打开微信后，在顶部搜索框粘贴群名，进群下单。").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("activity_detail_group_launch").performScrollTo().performClick()
        assertThat(launched?.rawTarget).isEqualTo("黄焖鸡②群")
    }
}
