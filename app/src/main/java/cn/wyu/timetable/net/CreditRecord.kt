package cn.wyu.timetable.net

/** 只保留学分卡片展示的业务字段，不将申请人、审核人等身份字段带入界面。 */
internal data class CreditRecord(val id: String, val title: String, val type: String, val category: String,
    val award: String, val requested: String, val recognized: String, val status: String,
    val createdDate: String, val reviewedDate: String, val notes: String)
