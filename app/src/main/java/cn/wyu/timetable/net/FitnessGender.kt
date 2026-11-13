package cn.wyu.timetable.net

import org.jsoup.Jsoup

enum class FitnessGender {
    UNKNOWN, MALE, FEMALE;

    companion object {
        fun of(value: String?): FitnessGender = when (value?.trim()?.uppercase()) {
            "1", "男", "MALE" -> MALE
            "2", "女", "FEMALE" -> FEMALE
            else -> UNKNOWN
        }

        /** 学籍卡个人信息仅提取性别，不缓存或展示其余身份字段。 */
        fun fromProfile(html: String): FitnessGender {
            val document = Jsoup.parse(html)
            for (element in document.select("[name=xbmc], [id=xbmc], [name=xb], [id=xb], [name=xbdm], [id=xbdm]")) {
                val value = when (element.tagName()) {
                    "select" -> element.select("option[selected]").firstOrNull()?.let {
                        of(it.text()).takeUnless { gender -> gender == UNKNOWN } ?: of(it.attr("value"))
                    } ?: UNKNOWN
                    "input" -> if (element.attr("type").lowercase() in setOf("radio", "checkbox") && !element.hasAttr("checked"))
                        UNKNOWN else of(element.attr("value"))
                    else -> of(element.text())
                }
                if (value != UNKNOWN) return value
            }
            return UNKNOWN
        }
    }
}
