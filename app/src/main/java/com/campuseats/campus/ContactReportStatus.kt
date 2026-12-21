package com.campuseats.campus

/** 商家停止分享请求的受理状态，与 campus_service/reports.py 的 status 字段一一对应。 */
enum class ContactReportStatus(val wire: String, val label: String) {
    SUBMITTED("submitted", "已受理，待核实"),
    NEEDS_SUPPLEMENT("needs_supplement", "待补充材料"),
    VERIFIED_READY("verified_ready", "旧状态：已核实待停用"),
    DISABLED("disabled", "已停用"),
    RESTORED("restored", "复核后已恢复"),
    REJECTED("rejected", "已驳回");

    companion object {
        fun fromWire(value: String): ContactReportStatus =
            entries.firstOrNull { it.wire == value } ?: SUBMITTED
    }
}