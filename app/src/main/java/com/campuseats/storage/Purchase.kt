package com.campuseats.storage

import com.campuseats.storage.db.PurchaseRow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class DirectPurchaseLine(val name: String, val quantity: Int, val received: Int = 0)

@Serializable
data class PurchaseReceipt(val batch: String, val line: Int, val count: Int, val at: Long)

@Serializable
data class Purchase(
    val id: String,
    val source: String,
    val lines: List<DirectPurchaseLine>,
    val paid: Long?,
    val boughtAt: Long,
    val receipts: List<PurchaseReceipt> = emptyList(),
) {
    val pending: Boolean get() = lines.any { it.received < it.quantity }

    fun row(): PurchaseRow {
        require(id.isNotBlank() && lines.isNotEmpty() && (paid == null || paid >= 0))
        require(receipts.all { it.count > 0 && it.line in lines.indices })
        require(receipts.distinctBy { it.batch }.size == receipts.size)
        lines.forEachIndexed { index, line ->
            require(line.name.isNotBlank() && line.quantity > 0 && line.received in 0..line.quantity)
            require(receipts.filter { it.line == index }.sumOf { it.count.toLong() } == line.received.toLong())
        }
        return PurchaseRow(id, Json.encodeToString(this))
    }
}

internal fun PurchaseRow.purchase(): Purchase = Json.decodeFromString<Purchase>(body)
