package com.campuseats.storage

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.campuseats.storage.db.CampusEatsDatabase
import com.campuseats.storage.db.MerchantEntity
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** 独立于商家画像、备注和发团来源。二维码只保存压缩后的图片，不保存外部 URI。 */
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
) {
    fun isEmpty() = wechatId.isBlank() && phone.isBlank() && qrBase64.isBlank() && joinInstructions.isBlank()
}

class MerchantContactRepository(database: CampusEatsDatabase) {
    private val dao = database.merchantContactDao()

    fun observeForMerchant(merchantId: String): Flow<List<MerchantContact>> = dao.observeForMerchant(merchantId)

    suspend fun listForMerchant(merchantId: String): List<MerchantContact> = dao.listForMerchant(merchantId)

    suspend fun listAll(): List<MerchantContact> = dao.listAll()

    suspend fun save(contact: MerchantContact) {
        require(contact.id.isNotBlank() && contact.merchantId.isNotBlank() && !contact.isEmpty())
        checkContactSize(contact.wechatId, contact.phone, contact.qrBase64, contact.joinInstructions)
        dao.save(contact)
    }

    suspend fun remove(merchantId: String, contactId: String) = dao.remove(merchantId, contactId)

    companion object {
        const val MAX_QR_BYTES = 256 * 1024

        internal fun checkContactSize(wechatId: String, phone: String, qr: String, instructions: String) {
            require(wechatId.length <= 128 && phone.length <= 64 && instructions.length <= 4096)
            require(qr.length <= (MAX_QR_BYTES + 2) / 3 * 4)
        }
    }
}
