package com.campuseats.campus

import com.campuseats.storage.ChannelPlatform
import com.campuseats.storage.backup.*
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Test
import java.nio.file.Files

class PrivateShopShareTest {
    private val choice = RulePackChoice(
        "private-id",
        RulePackMerchant("面包房", "ONLINE_BAKERY",
            aliases = listOf("我的别名"),
            channels = listOf(
                RulePackChannel(ChannelPlatform.WECHAT_GROUP, "内部群", "群号"),
                RulePackChannel(ChannelPlatform.MEITUAN, "私人收藏", "https://example.org/store/1?token=secret#id"),
            ),
            groupTemplates = listOf(GroupRuleTemplate("实际群名", open = listOf("预订"))),
        ), listOf("南门"), groups = listOf("私人收藏", "私有乙"), availableContacts = listOf(RulePackContact(wechatId = "owner123", qrBase64 = "legacy")),
    )

    @Test
    fun noticesSendOnlyIssuedReceiptsAndIgnoreForeignIds() = runBlocking {
        val receipt = "a".repeat(24)
        val dir = Files.createTempDirectory("notices").toFile()
        try {
            val store = ContactChecks(dir)
            store.save(mapOf("0" to listOf(receipt, "../invalid"), "1" to listOf("x".repeat(24))),
                mapOf("0" to "local-shop"))
            val notices = store.notices(CampusListService { path, body, _ ->
                assertThat(path).isEqualTo("shares/notices")
                assertThat(body.keys).containsExactly("receipts")
                assertThat(body.getValue("receipts").jsonArray.single().jsonPrimitive.content).isEqualTo(receipt)
                buildJsonObject {
                    putJsonArray("notices") {
                        addJsonObject { put("receipt", receipt); put("field", "phone") }
                        addJsonObject { put("receipt", "../invalid"); put("field", "phone") }
                    }
                }
            })
            assertThat(notices).containsExactly("local-shop" to "电话").inOrder()
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun oldManagementFilesAndExpiredFoodDraftsStayLocal() = runBlocking {
        val dir = Files.createTempDirectory("managed-codes").toFile()
        try {
            val old = "S" + "a".repeat(22)
            dir.resolve(old).writeText("""{"code":"$old","management":"secret","created":1,"expires":2}""")
            val store = PrivateShopStore(dir)
            assertThat(store.list().single().foodDraft).isEmpty()
            val item = SharedFood(FoodShareKind.DISH, "打抛饭", reason = "香")
            val code = "I" + "b".repeat(22)
            val service = CampusListService { path, body, _ ->
                assertThat(path).isEqualTo("shares/private")
                assertThat(body.keys).doesNotContain("foodDraft")
                assertThat(body.keys).doesNotContain("management")
                buildJsonObject {
                    put("code", code); put("management", "private"); put("created", 10); put("expires", 86410)
                }
            }
            store.shareFood(service, listOf(item), 1)
            val recovered = PrivateShopStore(dir).list().first()
            assertThat(recovered.foodDraft).containsExactly(item)
            assertThat(recovered.sourceIds).isEmpty()
            assertThat(recovered.code).isEqualTo(code)
        } finally { dir.deleteRecursively() }
    }

    @Test fun outgoingProjectionDoesNotIncludeLocalIdentity() {
        val snapshot = choice.privateSnapshot(false)
        val text = Json.encodeToString(RulePackMerchant.serializer(), snapshot)
        listOf("私人收藏", "私有乙", "我的别名", "实际群名", "内部群", "群号", "owner123", "legacy", "private-id")
            .forEach { assertThat(text).doesNotContain(it) }
        assertThat(snapshot.channels.single().rawTarget).isEqualTo("https://example.org/store/1")
        assertThat(snapshot.pickupPoints).containsExactly("南门")
        assertThat(snapshot.groupTemplates.single().open).containsExactly("预订")
        assertThat(choice.privateSnapshot(true).contacts.single()).isEqualTo(RulePackContact(wechatId = "owner123"))
    }

    @Test fun managementStaysInPrivateStoreAndOnlyRevokeSendsIt() = runBlocking {
        val directory = Files.createTempDirectory("shares").toFile()
        val code = "S" + "a".repeat(22)
        val secret = "b".repeat(43)
        val service = CampusListService { route, body, token ->
            assertThat(token).isNull()
            when (route) {
                "shares/private" -> {
                    assertThat(body.toString()).doesNotContain(secret)
                    buildJsonObject {
                        put("code", code); put("management", secret); put("created", 100); put("expires", 604900)
                    }
                }
                "shares/revoke" -> {
                    assertThat(body["management"]?.jsonPrimitive?.content).isEqualTo(secret)
                    buildJsonObject { put("revoked", true) }
                }
                else -> error(route)
            }
        }
        val store = PrivateShopStore(directory)
        val text = store.create(service, choice.privateSnapshot(false), 7)
        assertThat(parseShopCode(text)).isEqualTo(code)
        assertThat(text).doesNotContain(secret)
        val restored = PrivateShopStore(directory)
        val row = restored.list().single()
        assertThat(row.toString()).doesNotContain(secret)
        restored.revoke(service, row)
        assertThat(store.list()).isEmpty()
        Unit
    }
}
