package com.campuseats.capture

import kotlin.math.abs

internal data class BillLine(val text: String, val x: Int, val y: Int, val height: Int, val quarter: Int = 0)

internal fun readBillLines(lines: List<BillLine>): String {
    val turn = lines.groupingBy { it.quarter }.eachCount().maxByOrNull { it.value }?.key ?: return ""
    val sorted = lines.map {
        when (turn) {
            1 -> it.copy(x = it.y, y = -it.x)
            2 -> it.copy(x = -it.x, y = -it.y)
            3 -> it.copy(x = -it.y, y = it.x)
            else -> it
        }
    }.sortedBy { it.y }
    val rows = mutableListOf<MutableList<BillLine>>()
    for (line in sorted) {
        val anchor = rows.lastOrNull()?.first()
        if (anchor == null || abs(line.y - anchor.y) > minOf(line.height, anchor.height) / 2) {
            rows.add(mutableListOf(line))
        } else rows.last().add(line)
    }
    // 品名保持单独一行；实付、优惠等金额标签与同一行的右栏金额一起解析。
    val moneyLabel = Regex("^(实付|实付款|合计|总优惠|满减|神券)[:：]?$")
    return rows.joinToString("\n") { row ->
        val cells = row.sortedBy { it.x }.map { it.text.trim() }
        cells.joinToString(if (moneyLabel.matches(cells.first())) " " else "\n")
    }
}
