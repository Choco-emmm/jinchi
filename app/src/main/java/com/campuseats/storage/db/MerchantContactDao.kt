package com.campuseats.storage.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.campuseats.storage.MerchantContact
import kotlinx.coroutines.flow.Flow

@Dao
interface MerchantContactDao {
    @Query("SELECT * FROM merchant_contacts WHERE merchantId = :merchantId ORDER BY rowid")
    fun observeForMerchant(merchantId: String): Flow<List<MerchantContact>>

    @Query("SELECT * FROM merchant_contacts WHERE merchantId = :merchantId ORDER BY rowid")
    suspend fun listForMerchant(merchantId: String): List<MerchantContact>

    @Query("SELECT * FROM merchant_contacts ORDER BY rowid")
    suspend fun listAll(): List<MerchantContact>

    @Query("SELECT merchantId FROM merchant_contacts WHERE id = :id")
    suspend fun owner(id: String): String?

    @Insert
    suspend fun insert(contact: MerchantContact)

    @Update
    suspend fun update(contact: MerchantContact)

    @Transaction
    suspend fun save(contact: MerchantContact) {
        when (owner(contact.id)) {
            null -> insert(contact)
            contact.merchantId -> update(contact)
            else -> error("联系人已属于其他商家")
        }
    }

    @Query("DELETE FROM merchant_contacts WHERE merchantId = :merchantId AND id = :contactId")
    suspend fun remove(merchantId: String, contactId: String)

    @Query("DELETE FROM merchant_contacts WHERE merchantId = :merchantId")
    suspend fun deleteForMerchant(merchantId: String)
}
