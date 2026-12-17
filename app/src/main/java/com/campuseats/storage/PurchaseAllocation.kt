package com.campuseats.storage

import java.math.BigInteger

internal data class PurchaseLine(val purchased: Int, val subtotalCents: Long?)
internal data class PurchaseAllocation(val paidCents: Long, val unitCents: Long)

/** 分摊到分，按余数从大到小补足差额。同余数按清单顺序。缺价时须由用户明确同意按件分。 */
internal fun allocatePurchase(
    lines: List<PurchaseLine>,
    paidCents: Long,
    byPiece: Boolean = false,
): List<PurchaseAllocation>? {
    require(paidCents >= 0 && lines.isNotEmpty())
    require(lines.all { it.purchased > 0 && (it.subtotalCents ?: 0) >= 0 })
    val weights = lines.map { line ->
        (if (byPiece) line.purchased.toLong() else line.subtotalCents ?: return null).toBigInteger()
    }
    val total = weights.fold(BigInteger.ZERO, BigInteger::add)
    if (total.signum() == 0) {
        return if (paidCents == 0L) lines.map { PurchaseAllocation(0, 0) } else null
    }
    val divisions = weights.map { (it * paidCents.toBigInteger()).divideAndRemainder(total) }
    val remaining = paidCents - divisions.sumOf { it[0].toLong() }
    val extras = lines.indices.sortedByDescending { divisions[it][1] }.take(remaining.toInt()).toSet()
    return lines.mapIndexed { index, line ->
        val paid = divisions[index][0].toLong() + if (index in extras) 1 else 0
        val unit = paid / line.purchased + if ((paid % line.purchased) * 2 >= line.purchased) 1 else 0
        PurchaseAllocation(paid, unit)
    }
}
