package cn.wyu.timetable.net

/** 只保留学分卡片展示的业务字段，不将申请人、审核人等身份字段带入界面。 */
internal data class CreditRecord(val id: String, val title: String, val type: String, val category: String,
    val award: String, val requested: String, val recognized: String, val status: String,
    val createdDate: String, val reviewedDate: String, val notes: String) {
    val isApproved: Boolean get() = when (status) {
        "审核通过", "通过", "已通过", "已认定", "认定通过", "已审核通过" -> true
        else -> false
    }

    companion object {
        /** 用十进制累加已通过记录，申报值、待审值和缺失值均不计入。 */
        fun total(records: Iterable<CreditRecord>): String = records.fold(java.math.BigDecimal.ZERO) { sum, record ->
            if (record.isApproved && record.recognized.isNotBlank()) sum + record.recognized.toBigDecimal() else sum
        }.stripTrailingZeros().toPlainString()
    }
}
