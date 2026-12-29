package com.campuseats.delivery

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.campuseats.parser.TriggerAttachmentKind
import com.campuseats.storage.CampusMealSlot
import com.campuseats.storage.DeliveryEvent
import com.campuseats.storage.GroupBuyActivity
import com.campuseats.storage.GroupBuyActivityMode
import com.campuseats.storage.GroupBuyDisposition
import com.campuseats.storage.PickupPoint
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeliveryReliabilityS626Test {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 29)

    private fun at(hour: Int, minute: Int): Long =
        day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun activity(
        id: String = "a1",
        mealSlot: CampusMealSlot = CampusMealSlot.LUNCH,
        pickupAt: Long? = at(12, 0),
    ) = GroupBuyActivity(
        id = id,
        merchantId = "m1",
        activityMode = GroupBuyActivityMode.CAMPUS_GROUP_MEAL,
        channelEntryId = null,
        openAtEpochMillis = at(9, 0),
        cutoffAtEpochMillis = at(10, 30),
        cutoffIsEstimated = false,
        pickupAtEpochMillis = pickupAt,
        summary = "午餐团",
        isClosed = false,
        disposition = GroupBuyDisposition.JOINED,
        manuallyEdited = false,
        mealDateEpochDay = day.toEpochDay(),
        mealSlot = mealSlot,
        createdAtEpochMillis = at(9, 0),
        updatedAtEpochMillis = at(9, 0),
    )

    @Test
    fun deliveryWindowStopsTwoHoursAfterEtaAndExtendsOnDelay() {
        val dinner = activity(mealSlot = CampusMealSlot.DINNER, pickupAt = at(17, 0))
        val base = dinner.deliveryWindow(emptyList(), zone)!!
        assertThat(at(18, 59) in base).isTrue()
        assertThat(at(19, 0) in base).isFalse()

        val delayEvent = DeliveryEvent(
            id = "e1",
            activityId = dinner.id,
            stage = DeliveryStage.DELAYED,
            pointId = null,
            matchedAlias = null,
            senderName = null,
            evidenceKind = DeliveryEvidenceKind.TEXT,
            detail = "配送延迟30分钟",
            sourceKey = null,
            recordedAtEpochMillis = at(16, 50),
        )
        val extended = dinner.deliveryWindow(listOf(delayEvent), zone)!!
        assertThat(extended.eta).isEqualTo(at(17, 30))
        assertThat(at(19, 29) in extended).isTrue()
        assertThat(at(19, 30) in extended).isFalse()
    }

    @Test
    fun deliveryWindowFallsBackToMealSlotWhenEtaUnknown() {
        val lunchNoEta = activity(mealSlot = CampusMealSlot.LUNCH, pickupAt = null)
        val window = lunchNoEta.deliveryWindow(emptyList(), zone)!!
        assertThat(at(12, 59) in window).isTrue()
        assertThat(at(13, 0) in window).isFalse()
    }

    @Test
    fun classifierDetectsDelayCancelAndImageOnlyClue() {
        val own = PickupPoint(
            id = "p1",
            name = "三饭楼下",
            aliases = emptyList(),
            sortOrder = 0,
            createdAtEpochMillis = at(8, 0),
            updatedAtEpochMillis = at(8, 0),
        )
        val target = DeliveryTarget(joined = true, ownPoint = own, otherPoints = emptyList())
        val convention = DeliveryConvention(mode = DeliveryMessageMode.TEXT)

        val delayed = DeliveryNoticeClassifier.classify(
            DeliveryNotice("三饭楼下延迟20分钟到", null, emptySet(), at(11, 45)),
            target,
            convention,
        )
        assertThat(delayed.stage).isEqualTo(DeliveryStage.DELAYED)

        val cancelled = DeliveryNoticeClassifier.classify(
            DeliveryNotice("本场取消团餐，稍后退款", null, emptySet(), at(11, 46)),
            target,
            convention,
        )
        assertThat(cancelled.stage).isEqualTo(DeliveryStage.CANCELLED)

        val imageOnly = DeliveryNoticeClassifier.classify(
            DeliveryNotice("[图片]", null, setOf(TriggerAttachmentKind.IMAGE), at(12, 5)),
            target,
            convention,
        )
        assertThat(imageOnly.evidenceKind).isEqualTo(DeliveryEvidenceKind.IMAGE_ONLY)
        assertThat(imageOnly.remindUser).isFalse()
        assertThat(imageOnly.preserveOriginal).isTrue()
    }

    @Test
    fun alertPreferencesDefaultToSingleStageAndPersistToggle() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = DeliveryAlertPreferences(context)
        assertThat(prefs.twoStage).isFalse()
        prefs.twoStage = true
        assertThat(DeliveryAlertPreferences(context).twoStage).isTrue()
    }
}
