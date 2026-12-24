package com.campuseats.storage

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.MerchantEntity
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/**
 * 独立于商家画像、备注和发团来源（ADR-0032：联系方式只保留微信号、电话与文字说明）。
 * [qrBase64] 仅为兼容旧数据库结构与旧备份保留，不再新建、保存或恢复二维码内容。
 */
@Entity(
    tableName = "merchant_contacts",
    foreignKeys = [
        ForeignKey(
            entity = MerchantEntity::class,
            parentColumns = ["id"],
            childColumns = ["merchantId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("merchantId")],
)
data class MerchantContact(
    val merchantId: String,
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val wechatId: String = "",
    val phone: String = "",
    val qrBase64: String = "",
    val joinInstructions: String = "",
    /** 出处：空表示本机维护；非空为确认导入来源说明（清单名 / 作者）。 */
    val sourceLabel: String? = null,
) {
    fun isEmpty() = wechatId.isBlank() && phone.isBlank() && joinInstructions.isBlank()

    /** 展示出处：本机维护优先，导入来源其次。 */
    fun provenanceLabel(): String =
        sourceLabel?.takeIf { it.isNotBlank() }?.let { "确认导入 · $it" } ?: "本机维护"
}

class MerchantContactRepository(database: CampusEatsDatabase) {
    private val dao = database.merchantContactDao()

    fun observeForMerchant(merchantId: String): Flow<List<MerchantContact>> = dao.observeForMerchant(merchantId)

    suspend fun listForMerchant(merchantId: String): List<MerchantContact> = dao.listForMerchant(merchantId)

    suspend fun listAll(): List<MerchantContact> = dao.listAll()

    suspend fun save(contact: MerchantContact) {
        require(contact.id.isNotBlank() && contact.merchantId.isNotBlank() && !contact.isEmpty())
        val textOnly = contact.copy(qrBase64 = "")
        checkContactSize(textOnly.wechatId, textOnly.phone, textOnly.joinInstructions)
        dao.save(textOnly)
    }

    suspend fun remove(merchantId: String, contactId: String) = dao.remove(merchantId, contactId)

    companion object {
        internal fun checkContactSize(wechatId: String, phone: String, instructions: String) {
            require(wechatId.length <= 128 && phone.length <= 64 && instructions.length <= 4096)
        }
    }
}
