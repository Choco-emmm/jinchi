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
import com.campuseats.storage.Place
import com.campuseats.storage.PlaceKind
import kotlinx.coroutines.flow.Flow

/**
 * 场所持久化实体（ADR-0029）。食堂 / 档口 / 餐厅 / 饮品店 / 通用场所统一落 `places` 表。
 * 档口的 [parentCanteenId] 为自引用外键，指向食堂场所；食堂删除后档口归属置空，不做名称回填。
 * [merchantId] 为可选挂靠商家，商家删除后挂靠置空。
 */
@Entity(
    tableName = "places",
    foreignKeys = [
        ForeignKey(
            entity = PlaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["parentCanteenId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["parentCanteenId"]),
        Index(value = ["merchantId"]),
        Index(value = ["kind"]),
    ],
)
data class PlaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: PlaceKind,
    val school: String?,
    val campus: String?,
    val floor: String?,
    /** 档口所属食堂场所 ID；仅档口非空。挂靠商家仅为普通索引引用，不建跨表外键，避免与商家表循环引用。 */
    val parentCanteenId: String?,
    val merchantId: String?,
    /** 档口号；可空，可跨食堂 / 楼层重复，不做唯一约束。 */
    val stallNumber: String? = null,
    /** 位置说明；可空。 */
    val locationNote: String? = null,
    val aliases: List<String> = emptyList(),
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
) {
    fun toDomain(): Place = Place(
        id = id,
        name = name,
        kind = kind,
        school = school,
        campus = campus,
        floor = floor,
        parentCanteenId = parentCanteenId,
        merchantId = merchantId,
        stallNumber = stallNumber,
        locationNote = locationNote,
        aliases = aliases,
        createdAtEpochMillis = createdAtEpochMillis,
        updatedAtEpochMillis = updatedAtEpochMillis,
    )
}

@Dao
interface PlaceDao {

    @Query("SELECT * FROM places ORDER BY updatedAtEpochMillis DESC")
    fun observeAll(): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places WHERE kind = :kind ORDER BY name ASC")
    fun observeByKind(kind: PlaceKind): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places WHERE parentCanteenId = :canteenId ORDER BY name ASC")
    fun observeStallsForCanteen(canteenId: String): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places")
    suspend fun getAll(): List<PlaceEntity>

    @Query("SELECT * FROM places WHERE id = :placeId")
    suspend fun getById(placeId: String): PlaceEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM places WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entity: PlaceEntity)

    @Update
    suspend fun update(entity: PlaceEntity)

    @Query("DELETE FROM places WHERE id = :placeId")
    suspend fun delete(placeId: String)
}
