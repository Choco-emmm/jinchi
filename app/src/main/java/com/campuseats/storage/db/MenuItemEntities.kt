package com.campuseats.storage.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.campuseats.storage.MenuItem
import com.campuseats.storage.MenuItemVariant
import kotlinx.coroutines.flow.Flow

/**
 * 单品档案持久化实体（ADR-0031）。单品归属商家，跨商家同名各自独立；
 * [placeId] 为可选挂靠档口场所，普通索引引用，不建跨表外键以避免循环引用。
 */
@Entity(
    tableName = "menu_items",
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
        Index(value = ["placeId"]),
    ],
)
data class MenuItemEntity(
    @PrimaryKey val id: String,
    val merchantId: String,
    val placeId: String?,
    val name: String,
    val aliases: List<String>,
    val referencePriceCents: Long?,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    fun toDomain(): MenuItem = MenuItem(
        id = id,
        merchantId = merchantId,
        placeId = placeId,
        name = name,
        aliases = aliases,
        referencePriceCents = referencePriceCents,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )
}

@Entity(
    tableName = "menu_item_variants",
    foreignKeys = [
        ForeignKey(
            entity = MenuItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["itemId"])],
)
data class MenuItemVariantEntity(
    @PrimaryKey val id: String,
    val itemId: String,
    val name: String,
    val referencePriceCents: Long?,
    val sortOrder: Int,
) {
    fun toDomain(): MenuItemVariant = MenuItemVariant(
        id = id,
        itemId = itemId,
        name = name,
        referencePriceCents = referencePriceCents,
        sortOrder = sortOrder,
    )
}

@Entity(
    tableName = "menu_item_price_history",
    foreignKeys = [
        ForeignKey(
            entity = MenuItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["itemId"])],
)
data class MenuItemPriceHistoryEntity(
    @PrimaryKey val id: String,
    val itemId: String,
    val variantId: String?,
    val priceCents: Long,
    val recordedAtEpochMillis: Long,
)

@Dao
interface MenuItemDao {

    @Query("SELECT * FROM menu_items WHERE merchantId = :merchantId ORDER BY updatedAtEpochMillis DESC")
    fun observeByMerchant(merchantId: String): Flow<List<MenuItemEntity>>

    @Query("SELECT * FROM menu_items ORDER BY updatedAtEpochMillis DESC")
    fun observeAll(): Flow<List<MenuItemEntity>>

    @Query("SELECT * FROM menu_items ORDER BY updatedAtEpochMillis DESC")
    suspend fun getAll(): List<MenuItemEntity>

    @Query("SELECT * FROM menu_items WHERE id = :itemId")
    suspend fun getById(itemId: String): MenuItemEntity?

    @Query("SELECT * FROM menu_items WHERE merchantId = :merchantId ORDER BY name ASC")
    suspend fun getByMerchant(merchantId: String): List<MenuItemEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: MenuItemEntity)

    @Update
    suspend fun update(entity: MenuItemEntity)

    @Query("DELETE FROM menu_items WHERE id = :itemId")
    suspend fun deleteById(itemId: String)
}

@Dao
interface MenuItemVariantDao {

    @Query("SELECT * FROM menu_item_variants WHERE itemId = :itemId ORDER BY sortOrder ASC, name ASC")
    fun observeForItem(itemId: String): Flow<List<MenuItemVariantEntity>>

    @Query("SELECT * FROM menu_item_variants")
    fun observeAll(): Flow<List<MenuItemVariantEntity>>

    @Query("SELECT * FROM menu_item_variants WHERE itemId = :itemId ORDER BY sortOrder ASC, name ASC")
    suspend fun getForItem(itemId: String): List<MenuItemVariantEntity>

    @Query("SELECT * FROM menu_item_variants")
    suspend fun getAll(): List<MenuItemVariantEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: MenuItemVariantEntity)

    @Update
    suspend fun update(entity: MenuItemVariantEntity)

    @Query("DELETE FROM menu_item_variants WHERE id = :variantId")
    suspend fun deleteById(variantId: String)

    @Query("DELETE FROM menu_item_variants WHERE itemId = :itemId")
    suspend fun deleteForItem(itemId: String)
}

@Dao
interface MenuItemPriceHistoryDao {

    @Query("SELECT * FROM menu_item_price_history WHERE itemId = :itemId ORDER BY recordedAtEpochMillis DESC")
    suspend fun historyForItem(itemId: String): List<MenuItemPriceHistoryEntity>

    @Query("SELECT * FROM menu_item_price_history")
    suspend fun getAll(): List<MenuItemPriceHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: MenuItemPriceHistoryEntity)

    @Query("DELETE FROM menu_item_price_history WHERE itemId = :itemId")
    suspend fun deleteForItem(itemId: String)
}
