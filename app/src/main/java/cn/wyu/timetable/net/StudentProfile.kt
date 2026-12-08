package cn.wyu.timetable.net

import org.jsoup.Jsoup

/** 个人信息只读取学籍卡中的五个展示字段。 */
internal data class StudentProfile(val studentNumber: String, val name: String,
    val department: String, val major: String, val className: String) {
    companion object {
        private val labels = mapOf(
            "学号" to "学号", "姓名" to "姓名", "院系名称" to "院系", "院系" to "院系", "学院" to "院系",
            "专业" to "专业", "专业名称" to "专业", "班级" to "班级", "行政班" to "班级"
        )

        fun parse(html: String): StudentProfile? {
            val values = mutableMapOf<String, String>()
            for (row in Jsoup.parse(html).select("tr")) {
                val cells = row.children().filter { it.tagName() == "td" || it.tagName() == "th" }
                for ((heading, data) in cells.zipWithNext()) {
                    val label = labels[heading.text().filterNot { it.isWhitespace() || it in "：:*＊" }] ?: continue
                    val value = data.selectFirst("label")?.text() ?: data.text()
                    val clean = value.trim().let { if (label == "专业") it.trimEnd('-', ' ', ' ') else it }
                    if (clean.isNotBlank() && clean !in listOf("—", "-", "无", "暂无")) values.putIfAbsent(label, clean)
                }
            }
            if (values.isEmpty()) return null
            return StudentProfile(values["学号"].orEmpty(), values["姓名"].orEmpty(), values["院系"].orEmpty(),
                values["专业"].orEmpty(), values["班级"].orEmpty())
        }
    }
}
