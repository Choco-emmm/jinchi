package com.campuseats.campus

import androidx.test.core.app.ApplicationProvider
import com.campuseats.capture.ContactExtractionCandidate
import com.campuseats.capture.ContactExtractionParser
import com.campuseats.capture.ContactExtractionService
import com.campuseats.capture.ContactExtractionSaver
import com.campuseats.core.AppContainer
import com.campuseats.core.VisionEntryDisabledException
import com.campuseats.core.VisionEnvironment
import com.campuseats.core.VisionSupport
import com.campuseats.storage.MerchantContact
import com.campuseats.storage.MerchantDraft
import com.campuseats.storage.SupplyMode
import com.campuseats.storage.UserPreferencesRepository
import com.campuseats.testutil.FakeClock
import com.campuseats.testutil.FakeExternalLaunchPort
import com.campuseats.testutil.FakeL2ParserClient
import com.campuseats.testutil.TestFixtures
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContactExtractionTest {
    @get:Rule val temp = TemporaryFolder()

    private fun aiEnv() = VisionEnvironment(
        visionEnabled = true,
        configured = true,
        support = VisionSupport.SUPPORTED,
        isOnline = true,
        visionPrivacyAcknowledged = true,
    )

    @Test fun extractsMultipleContactsAndInstructionsWithoutInventingValues() {
        val raw = "1. 张三 微信：zhangsan_88 电话 13800138000 加我备注张三\n2. 李四 wxid_lisi_12345 扫码进群，备注李四\n3. 王五 有二维码"
        val result = ContactExtractionParser.parse(raw)
        assertThat(result.candidates).hasSize(3)
        val first = result.candidates[0]
        assertThat(first.wechatId).isEqualTo("zhangsan_88")
        assertThat(first.phone).isEqualTo("13800138000")
        assertThat(first.joinInstructions).contains("备注")
        val second = result.candidates[1]
        assertThat(second.wechatId).isEqualTo("wxid_lisi_12345")
        assertThat(second.phone).isEmpty()
        assertThat(second.joinInstructions).contains("扫码")
        assertThat(result.hasQrHint).isTrue()
    }

    @Test fun noValidContactReturnsEmptyInsteadOfPlaceholders() {
        val result = ContactExtractionParser.parse("老板说今天休息，明天中午开团")
        assertThat(result.candidates).isEmpty()
        assertThat(ContactExtractionParser.parse("   ").candidates).isEmpty()
        // 微信号长度不够或明显不是号码的文本不会被臆测补全。
        assertThat(ContactExtractionParser.parse("微信号：abc").candidates).isEmpty()
        assertThat(ContactExtractionParser.parse("电话：12345").candidates).isEmpty()
    }

    @Test fun entryInstructionsAloneAreStillReviewableCandidates() = runBlocking {
        val parsed = ContactExtractionParser.parse("先加群主，备注：东区新生，审核后拉群")
        assertThat(parsed.candidates).hasSize(1)
        assertThat(parsed.candidates.single().wechatId).isEmpty()
        assertThat(parsed.candidates.single().phone).isEmpty()
        assertThat(parsed.candidates.single().joinInstructions).contains("备注")
        assertThat(parsed.candidates.single().isEmpty()).isFalse()
    }

    @Test fun screenshotAndTextUseSameParserAndFailClearly() = runBlocking {
        val l2 = FakeL2ParserClient(Result.success("微信：shot_boss88 进群备注姓名"))
        val service = ContactExtractionService(
            l2Client = l2,
            resolveVision = { aiEnv() },
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
        )
        val fromImage = service.analyzeImage("content://screenshot").getOrThrow()
        assertThat(fromImage.candidates.single().wechatId).isEqualTo("shot_boss88")
        assertThat(service.analyzeText("微信：shot_boss88 进群备注姓名").getOrThrow()).isEqualTo(fromImage)

        val missingImage = ContactExtractionService(l2, resolveVision = { aiEnv() }, imageDataUrlProvider = { null })
        assertThat(missingImage.analyzeImage("x").isFailure).isTrue()

        val failingL2 = FakeL2ParserClient(Result.failure(java.net.SocketTimeoutException("read timed out")))
        val failingService = ContactExtractionService(
            l2Client = failingL2,
            resolveVision = { aiEnv() },
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
        )
        assertThat(failingService.analyzeImage("x").isFailure).isTrue()
        assertThat(service.analyzeText(" ").isFailure).isTrue()
    }

    @Test fun entryDisabled_doesNotCallAi() = runBlocking {
        val l2 = FakeL2ParserClient(Result.success("微信：shot_boss88"))
        val disabled = ContactExtractionService(
            l2Client = l2,
            resolveVision = { aiEnv().copy(visionEnabled = false) },
            imageDataUrlProvider = { "data:image/jpeg;base64,TEST" },
        )

        val result = disabled.analyzeImage("x")

        assertThat(result.isFailure).isTrue()
        assertThat(result.exceptionOrNull()).isInstanceOf(VisionEntryDisabledException::class.java)
        assertThat(l2.callCount).isEqualTo(0)
    }

    @Test fun saveAndCorrectNeverSilentlyOverwriteExistingContacts() = runBlocking {
        val db = TestFixtures.newInMemoryDb(ApplicationProvider.getApplicationContext())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val app = AppContainer(
                clock = FakeClock(1760000000000L), database = db,
                preferencesRepository = UserPreferencesRepository(TestFixtures.newTestDataStore(temp.root, scope)),
                externalLaunchPort = FakeExternalLaunchPort(),
            )
            val merchant = app.merchantRepository.createMerchant(
                MerchantDraft(name = "测试店", supplyMode = SupplyMode.CAMPUS_GROUP_MEAL, channels = emptyList()),
            )
            val existing = MerchantContact(merchant.merchant.id, wechatId = "old_boss")
            app.merchantContactRepository.save(existing)
            val candidate = ContactExtractionCandidate(wechatId = "new_boss", phone = "13800138000", joinInstructions = "备注新生")

            assertThat(ContactExtractionSaver.saveNew(app.merchantContactRepository, merchant.merchant.id, candidate, listOf(existing))).isTrue()
            assertThat(ContactExtractionSaver.saveNew(app.merchantContactRepository, merchant.merchant.id, candidate, app.merchantContactRepository.listForMerchant(merchant.merchant.id))).isFalse()
            var contacts = app.merchantContactRepository.listForMerchant(merchant.merchant.id)
            assertThat(contacts).hasSize(2)
            assertThat(contacts.single { it.id == existing.id }).isEqualTo(existing)

            // 明确选择已有联系人后才更正它，其他联系人保持不变。
            val added = contacts.single { it.id != existing.id }
            val corrected = ContactExtractionCandidate(wechatId = "old_boss_v2", phone = "13900139000", joinInstructions = "更正说明")
            assertThat(ContactExtractionSaver.correctExisting(app.merchantContactRepository, existing, corrected)).isTrue()
            contacts = app.merchantContactRepository.listForMerchant(merchant.merchant.id)
            assertThat(contacts.single { it.id == existing.id }.wechatId).isEqualTo("old_boss_v2")
            assertThat(contacts.single { it.id == added.id }).isEqualTo(added)
            // 空候选不允许覆盖。
            assertThat(ContactExtractionSaver.correctExisting(app.merchantContactRepository, added, ContactExtractionCandidate())).isFalse()
        } finally {
            scope.cancel()
            db.close()
        }
    }
}
