package cn.wyu.timetable.net

/** 只保留学分卡片展示的业务字段，不将申请人、审核人等身份字段带入界面。 */
internal data class CreditRecord(val id: String, val title: String, val type: String, val category: String,
    val award: String, val recognized: String, val status: String,
    val createdDate: String, val reviewedDate: String, val notes: String, val semester: String = "") {
    val semesterCode: String get() {
        if (semester.isBlank()) return WeekMath.parseDate(createdDate)?.let(WeekMath::defaultSemesterCode).orEmpty()
        val name = namedSemester.matchEntire(semester)
        return name?.let { "${it.groupValues[1]}0${it.groupValues[2]}" } ?: semester
    }
    val semesterInferred: Boolean get() = semester.isBlank() && semesterCode.isNotBlank()

    val isApproved: Boolean get() = when (status) {
        "审核通过", "通过", "已通过", "已认定", "认定通过", "已审核通过" -> true
        else -> false
    }
    val isRejected: Boolean get() = listOf("不通过", "未通过", "退回", "驳回", "拒绝").any(status::contains)
    val countedAmount: String? get() = recognized.takeIf { isApproved && it.isNotBlank() }

    companion object {
        private val namedSemester = Regex("(20\\d{2})-20\\d{2}-([123])")
        /** 用十进制累加已通过记录，申报值、待审值和缺失值均不计入。 */
        fun total(records: Iterable<CreditRecord>): String = records.fold(java.math.BigDecimal.ZERO) { sum, record ->
            val amount = record.countedAmount
            if (amount == null) sum else sum + amount.toBigDecimal()
        }.stripTrailingZeros().toPlainString()
    }
}
