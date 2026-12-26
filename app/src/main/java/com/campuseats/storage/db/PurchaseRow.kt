package com.campuseats.storage.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "purchases")
data class PurchaseRow(@PrimaryKey val id: String, val body: String)

@Dao
interface PurchaseDao {
    @Query("SELECT * FROM purchases")
    fun observe(): Flow<List<PurchaseRow>>

    @Query("SELECT * FROM purchases")
    suspend fun all(): List<PurchaseRow>

    @Query("SELECT * FROM purchases WHERE id = :id")
    suspend fun find(id: String): PurchaseRow?

    @Insert
    suspend fun insert(row: PurchaseRow)

    @Update
    suspend fun update(row: PurchaseRow)
}
