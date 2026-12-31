package com.campuseats.storage.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.campuseats.parser.StoredKeywordList
import kotlinx.coroutines.flow.Flow

/** Public rules shared for reference. A row never represents an observed or bound chat. */
@Entity(
    tableName = "public_group_templates",
    foreignKeys = [
        ForeignKey(
            entity = MerchantEntity::class,
            parentColumns = ["id"],
            childColumns = ["merchantId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["merchantId"]),
        Index(value = ["merchantId", "referenceKey"], unique = true),
    ],
)
data class PublicGroupTemplateEntity(
    @PrimaryKey
    val id: String,
    val merchantId: String,
    /** Informational label from the pack only. It must never be matched as a source name. */
    val referenceName: String,
    val referenceKey: String,
    val triggerAtAll: Boolean,
    val triggerAttachments: List<String>,
    val triggerKeywords: List<String>,
    val keywordList: StoredKeywordList,
)

@Dao
interface PublicGroupTemplateDao {
    @Query("SELECT merchantId FROM public_group_templates UNION SELECT merchantId FROM catalog_imports")
    fun observeImportedMerchantIds(): Flow<List<String>>

    @Query("SELECT * FROM public_group_templates WHERE merchantId = :merchantId ORDER BY referenceName COLLATE NOCASE")
    suspend fun listForMerchant(merchantId: String): List<PublicGroupTemplateEntity>

    @Query("SELECT * FROM public_group_templates WHERE merchantId = :merchantId ORDER BY referenceName COLLATE NOCASE")
    fun observeForMerchant(merchantId: String): Flow<List<PublicGroupTemplateEntity>>

    @Query("SELECT * FROM public_group_templates WHERE id = :id")
    suspend fun get(id: String): PublicGroupTemplateEntity?

    @Upsert
    suspend fun upsertAll(rows: List<PublicGroupTemplateEntity>)
}
