package com.campuseats.storage.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.campuseats.delivery.DeliveryEvidenceKind
import com.campuseats.delivery.DeliveryStage
import com.campuseats.storage.DeliveryEvent
import kotlinx.coroutines.flow.Flow

/**
 * 配送进展记录（B30）：父活动删除时级联清理。去重指纹列建唯一索引，
 * 重复通知 / 重复提交命中 IGNORE 不新增第二条。
 */
@Entity(
    tableName = "activity_delivery_events",
    foreignKeys = [
        ForeignKey(
            entity = GroupBuyActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(
            value = ["activityId", "stage", "pointId", "evidenceKind", "detail"],
            unique = true,
        ),
        Index(value = ["recordedAtEpochMillis"]),
    ],
)
data class DeliveryEventEntity(
    @PrimaryKey val id: String,
    val activityId: String,
    val stage: DeliveryStage,
    val pointId: String?,
    val matchedAlias: String?,
    val senderName: String?,
    val evidenceKind: DeliveryEvidenceKind,
    val detail: String?,
    val sourceKey: String?,
    val recordedAtEpochMillis: Long,
) {
    fun toDomain(): DeliveryEvent = DeliveryEvent(
        id = id,
        activityId = activityId,
        stage = stage,
        pointId = pointId,
        matchedAlias = matchedAlias,
        senderName = senderName,
        evidenceKind = evidenceKind,
        detail = detail,
        sourceKey = sourceKey,
        recordedAtEpochMillis = recordedAtEpochMillis,
    )

    companion object {
        fun fromDomain(event: DeliveryEvent): DeliveryEventEntity = DeliveryEventEntity(
            id = event.id,
            activityId = event.activityId,
            stage = event.stage,
            pointId = event.pointId,
            matchedAlias = event.matchedAlias,
            senderName = event.senderName,
            evidenceKind = event.evidenceKind,
            detail = event.detail,
            sourceKey = event.sourceKey,
            recordedAtEpochMillis = event.recordedAtEpochMillis,
        )
    }
}

@Dao
interface DeliveryEventDao {

    @Query("SELECT * FROM activity_delivery_events WHERE activityId = :activityId ORDER BY recordedAtEpochMillis ASC, id ASC")
    suspend fun listForActivity(activityId: String): List<DeliveryEventEntity>

    @Query("SELECT * FROM activity_delivery_events WHERE activityId = :activityId ORDER BY recordedAtEpochMillis ASC, id ASC")
    fun observeForActivity(activityId: String): Flow<List<DeliveryEventEntity>>

    @Query("SELECT * FROM activity_delivery_events ORDER BY recordedAtEpochMillis ASC, id ASC")
    suspend fun listAll(): List<DeliveryEventEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: DeliveryEventEntity)

    @Query("DELETE FROM activity_delivery_events WHERE activityId = :activityId")
    suspend fun deleteForActivity(activityId: String)
}
