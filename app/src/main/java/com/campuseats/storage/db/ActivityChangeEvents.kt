package com.campuseats.storage.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.campuseats.storage.ActivityChangeEvent
import com.campuseats.storage.ActivityChangeKind
import com.campuseats.storage.ChangeEvidenceSource
import kotlinx.coroutines.flow.Flow

/**
 * 本场变动记录（B29）：一场活动的关键变化历史；父活动删除时级联清理。
 * 去重指纹列（activityId + kind + detail + pointId）建唯一索引，重复通知 / 重复提交
 * 命中 IGNORE 不新增第二条。
 */
@Entity(
    tableName = "activity_change_events",
    foreignKeys = [
        ForeignKey(
            entity = GroupBuyActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["activityId", "kind", "detail", "pointId"], unique = true),
        Index(value = ["recordedAtEpochMillis"]),
    ],
)
data class ActivityChangeEventEntity(
    @PrimaryKey val id: String,
    val activityId: String,
    val kind: ActivityChangeKind,
    val recordedAtEpochMillis: Long,
    val evidenceSource: ChangeEvidenceSource = ChangeEvidenceSource.MANUAL,
    val detail: String? = null,
    val pointId: String? = null,
) {
    fun toDomain(): ActivityChangeEvent = ActivityChangeEvent(
        id = id,
        activityId = activityId,
        kind = kind,
        recordedAtEpochMillis = recordedAtEpochMillis,
        evidenceSource = evidenceSource,
        detail = detail,
        pointId = pointId,
    )

    companion object {
        fun fromDomain(event: ActivityChangeEvent): ActivityChangeEventEntity =
            ActivityChangeEventEntity(
                id = event.id,
                activityId = event.activityId,
                kind = event.kind,
                recordedAtEpochMillis = event.recordedAtEpochMillis,
                evidenceSource = event.evidenceSource,
                detail = event.detail,
                pointId = event.pointId,
            )
    }
}

@Dao
interface ActivityChangeEventDao {

    @Query("SELECT * FROM activity_change_events WHERE activityId = :activityId ORDER BY recordedAtEpochMillis ASC, id ASC")
    suspend fun listForActivity(activityId: String): List<ActivityChangeEventEntity>

    @Query("SELECT * FROM activity_change_events WHERE activityId = :activityId ORDER BY recordedAtEpochMillis ASC, id ASC")
    fun observeForActivity(activityId: String): Flow<List<ActivityChangeEventEntity>>

    @Query("SELECT * FROM activity_change_events ORDER BY recordedAtEpochMillis ASC, id ASC")
    suspend fun listAll(): List<ActivityChangeEventEntity>

    @Query("SELECT COUNT(*) FROM activity_change_events WHERE activityId = :activityId")
    suspend fun countForActivity(activityId: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: ActivityChangeEventEntity)

    @Query("DELETE FROM activity_change_events WHERE activityId = :activityId AND id = :eventId AND kind = 'COMPLETED'")
    suspend fun deleteCompletion(activityId: String, eventId: String): Int

    @Query("DELETE FROM activity_change_events WHERE activityId = :activityId")
    suspend fun deleteForActivity(activityId: String)
}
