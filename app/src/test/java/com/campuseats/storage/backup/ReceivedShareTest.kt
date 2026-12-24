package com.campuseats.storage.backup

import com.campuseats.update.AppVersion
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReceivedShareTest {

    private fun rulePack(sender: AppVersion = AppVersion.current) = RulePack(
        type = RULE_PACK_TYPE,
        schemaVersion = RULE_PACK_VERSION,
        updatedAtEpochMillis = 1,
        merchants = listOf(RulePackMerchant("午餐档", "DELIVERY")),
        senderAppVersion = sender,
        contentVersion = 1,
    )

    @Test fun campusListPackIsRecognizedForTemplatePreview() {
        val share = classifyReceivedShare(rulePack().encode().toByteArray())
        assertThat(share).isInstanceOf(ReceivedShare.CampusList::class.java)
        val pack = (share as ReceivedShare.CampusList).pack
        assertThat(pack.merchants.single().name).isEqualTo("午餐档")
    }

    @Test fun fullBackupJsonAndZipAreClassifiedAsPersonalBackup() {
        val fullJson = """{"schemaVersion":2,"mode":"FULL","exportedAtEpochMillis":1,"merchants":[]}"""
            .encodeToByteArray()
        assertThat(classifyReceivedShare(fullJson)).isEqualTo(ReceivedShare.PersonalBackup)

        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x00)
        assertThat(classifyReceivedShare(zip)).isEqualTo(ReceivedShare.PersonalBackup)
    }

    @Test fun corruptAndUnsupportedFilesAreInvalidWithoutThrowing() {
        val invalid = classifyReceivedShare("这不是 JSON 文件".encodeToByteArray())
        assertThat(invalid).isInstanceOf(ReceivedShare.Invalid::class.java)
        assertThat((invalid as ReceivedShare.Invalid).message).isNotEmpty()

        val future = rulePack().copy(schemaVersion = RULE_PACK_VERSION + 1)
        val unsupported = classifyReceivedShare(future.encode().toByteArray())
        assertThat(unsupported).isInstanceOf(ReceivedShare.Invalid::class.java)
    }

    @Test fun compatibilitySeparatesUpgradeRequiredFromBlockedFormat() {
        val current = AppVersion(41, "2.1")
        val newerSender = AppVersion(42, "2.2")
        val needsUpgrade = rulePack(newerSender).compatStatus(current)
        assertThat(needsUpgrade).isInstanceOf(ShareCompat.NeedsUpgrade::class.java)
        assertThat((needsUpgrade as ShareCompat.NeedsUpgrade).sender.code).isEqualTo(42)

        assertThat(rulePack().compatStatus(current)).isInstanceOf(ShareCompat.Compatible::class.java)

        val futurePack = rulePack().copy(schemaVersion = RULE_PACK_VERSION + 1)
        val blocked = futurePack.compatStatus(current)
        assertThat(blocked).isInstanceOf(ShareCompat.Blocked::class.java)
    }
}
