package com.campuseats.storage.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "catalog_imports",
    primaryKeys = ["workId", "entryId"],
    foreignKeys = [ForeignKey(
        entity = MerchantEntity::class, parentColumns = ["id"], childColumns = ["merchantId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("merchantId")],
)
data class CatalogImport(
    val workId: String, val entryId: String, val merchantId: String, val contentVersion: Int,
    val school: String, val campus: String, val name: String, val author: String,
    val snapshot: String,
)

@Dao
interface CatalogImportDao {
    @Query("SELECT * FROM catalog_imports ORDER BY contentVersion DESC")
    suspend fun all(): List<CatalogImport>

    @Query("SELECT * FROM catalog_imports ORDER BY contentVersion DESC")
    fun observe(): Flow<List<CatalogImport>>

    @Query("SELECT * FROM catalog_imports WHERE workId = :workId")
    suspend fun forWork(workId: String): List<CatalogImport>

    @Query("SELECT * FROM catalog_imports WHERE merchantId = :merchantId ORDER BY contentVersion DESC")
    fun observeForMerchant(merchantId: String): Flow<List<CatalogImport>>

    @Upsert
    suspend fun save(rows: List<CatalogImport>)

    @Query("DELETE FROM catalog_imports WHERE workId = :workId AND entryId = :entryId")
    suspend fun delete(workId: String, entryId: String)

    @Query("DELETE FROM catalog_imports")
    suspend fun clearAll()
}
