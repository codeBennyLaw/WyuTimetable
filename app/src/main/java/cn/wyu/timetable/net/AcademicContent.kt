package cn.wyu.timetable.net

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

data class GradeRecord(val id: String, val semester: String, val name: String, val score: String,
    val credits: String, val points: String, val category: String, val pendingEvaluation: Boolean, val examTag: String = "",
    val taskId: String = "", val courseCode: String = "", val isRetake: Boolean = false)

data class FitnessRecord(val title: String, val fields: List<Pair<String, String>>, val gender: FitnessGender = FitnessGender.UNKNOWN,
    val enrollmentYear: Int? = null)

/** 新阅读页的严格解码；错误页、失效会话和不完整分页不会覆盖已有缓存。 */
internal object AcademicContent {
    data class Batch(val rows: JSONArray, val total: Int)

    fun batch(body: String): Batch {
        val json = JSONObject(body)
        val code = json.optString("code")
        if (code in listOf("401", "-401")) throw HttpEngine.SessionExpired("请到设置中重新登录教务系统")
        require(!json.has("code") || code in listOf("0", "200")) { "教务系统返回错误，已保留上次结果" }
        val rows = json.optJSONArray("rows") ?: throw IllegalArgumentException("教务数据格式已变化，已保留上次结果")
        val total = json.optString("total").toIntOrNull()
            ?: throw IllegalArgumentException("教务记录总数无效")
        require(total in 0..10_000 && rows.length() <= total) { "教务记录总数异常" }
        for (i in 0 until rows.length()) require(rows.optJSONObject(i) != null) { "教务记录格式错误" }
        return Batch(rows, total)
    }

    private fun JSONObject.value(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        if (!has(key) || isNull(key)) null else optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
    }.orEmpty()

    fun credits(body: String): List<CreditRecord> {
        val batch = batch(body)
        require(batch.rows.length() == batch.total) { "学分记录未完整返回" }
        fun amount(value: String): String {
            if (value in setOf("", "-", "--", "—")) return ""
            val number = value.toBigDecimalOrNull()
            require(number != null && number.signum() >= 0) { "学分数值格式已变化，已保留上次结果" }
            return number.stripTrailingZeros().toPlainString()
        }
        return (0 until batch.total).map { index ->
            val row = batch.rows.getJSONObject(index)
            val name = row.value("xmmc")
            val category = row.value("xmflmc")
            val type = row.value("xmlxmc")
            require(name.isNotBlank() || category.isNotBlank() || type.isNotBlank()) { "学分记录缺少项目名称或分类" }
            val title = name.ifBlank { category.ifBlank { type } }
            val created = row.value("cjsj").take(10)
            val award = listOf(row.value("jljbmc"), row.value("jldjmc")).filter(String::isNotBlank).distinct().joinToString(" · ")
            CreditRecord(row.value("sbxfdm").ifBlank { "$title|$type|$category|$award|$created" },
                title, type, category, award, amount(row.value("sqxf")), amount(row.value("rdxf")), row.value("shztmc"),
                created, row.value("lastshsj").take(10),
                listOf(row.value("lastshyj"), row.value("bz")).filter(String::isNotBlank).distinct().joinToString("\n"))
        }
    }

    fun grades(body: String): List<GradeRecord> {
        val batch = batch(body)
        require(batch.rows.length() == batch.total) { "成绩未完整返回" }
        return (0 until batch.total).map { i ->
            val row = batch.rows.getJSONObject(i)
            val name = row.value("kcmc")
            require(name.isNotBlank()) { "成绩缺少课程名称" }
            GradeRecord(row.value("cjdm", "kcrwdm", "kcdm"), row.value("xnxqdm"), name,
                row.value("zcj", "zcjmc"), row.value("xf"), row.value("cjjd"), row.value("kcflmc", "kcdlmc"),
                row.value("wpj") == "1", listOf("已缓考", "缓考", "补考").firstOrNull { tag ->
                    listOf("ksxzmc", "ksfsmc", "cjxzmc", "cjlxmc", "cjztmc", "ksztmc", "zcj", "bz")
                        .any { row.value(it).contains(tag) }
                }.orEmpty(), row.value("kcrwdm"), row.value("kcdm"),
                listOf("ksxzmc", "xzfsmc", "cxxzmc").any { row.value(it).contains("重修") } ||
                    row.value("sfcx", "cxbj").lowercase() in setOf("1", "true", "是"))
        }
    }

    /** 优先使用门户表头给出的中文名称，兼容各年级不同的体测项目。 */
    fun fitnessColumns(html: String): Map<String, String> {
        val columns = linkedMapOf<String, String>()
        val document = Jsoup.parse(html)
        document.select("th").forEach { th ->
            val field = Regex("field\\s*:\\s*['\"]([^'\"]+)").find(th.attr("data-options"))?.groupValues?.get(1)
                ?: th.attr("field")
            if (field.isNotBlank() && th.text().isNotBlank()) columns[field] = th.text()
        }
        val field = Regex("['\"]?field['\"]?\\s*:\\s*['\"]([^'\"]+)['\"]")
        val title = Regex("['\"]?title['\"]?\\s*:\\s*['\"]([^'\"]+)['\"]")
        // 表头的 formatter 可能带函数体和比较符，不能只匹配没有嵌套花括号的对象。
        columnObjects(document.select("script").joinToString("\n") { it.data() }).forEach { objectLiteral ->
            val key = field.find(objectLiteral)?.groupValues?.get(1)
            val caption = title.find(objectLiteral)?.groupValues?.get(1)
            if (key != null && caption != null) columns.putIfAbsent(key, Jsoup.parse(caption).text())
        }
        return columns
    }

    private fun columnObjects(html: String): List<String> {
        val objects = mutableListOf<String>()
        val starts = java.util.ArrayDeque<Int>()
        var quote: Char? = null
        var escaped = false
        html.forEachIndexed { index, c ->
            if (quote != null) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == quote) quote = null
            } else when (c) {
                '\'', '"', '`' -> quote = c
                '{' -> starts.addLast(index)
                '}' -> if (starts.isNotEmpty()) {
                    val start = starts.removeLast()
                    if (index - start <= 20_000) objects += html.substring(start, index + 1)
                }
            }
        }
        return objects
    }

    private val fitnessNames = linkedMapOf("xnxqmc" to "学期", "xnmc" to "学年", "tcrq" to "测试日期", "njmc" to "年级",
        "zcj" to "总成绩", "zpf" to "总分", "zf" to "总分", "djmc" to "等级", "tzdjmc" to "等级",
        "bzzf" to "标准总分", "bzzfdj" to "标准总分等级", "bzzfdjmc" to "标准总分等级",
        "zfdj" to "总分等级", "zfdjmc" to "总分等级", "zpcj" to "总评成绩", "zpcjdj" to "总评等级", "dj" to "总评等级",
        "sg" to "身高", "tz" to "体重", "bmi" to "BMI", "fhl" to "肺活量", "wsqq" to "坐位体前屈",
        "ldty" to "立定跳远", "wsm" to "50米跑", "p50" to "50米跑", "yytxs" to "引体向上",
        "ywqz" to "仰卧起坐", "bbm" to "800米跑", "yqm" to "1000米跑")

    fun fitness(body: String, columns: Map<String, String>): List<FitnessRecord> {
        val profileGender = FitnessGender.of(JSONObject(body).optString("gender"))
        val enrollmentYear = JSONObject(body).optInt("enrollmentYear").takeIf { it in 1900..2099 }
        val batch = batch(body)
        require(batch.total == batch.rows.length()) { "体测记录未完整返回" }
        val allColumns = (fitnessNames + columns).toMutableMap()
        val rawResults = linkedMapOf<String, List<String>>()
        // 门户可能只给评分列配置标题，但原始成绩仍在同组字段中；只补充实际存在的配对字段。
        val scoreSuffix = Regex("(?i)(?:_?(?:score|grade)|_?(?:fs|df|dj))$")
        val titleSuffix = Regex("(?:标准分|评分|得分|等级)$")
        columns.forEach { (key, title) ->
            if (!scoreSuffix.containsMatchIn(key)) return@forEach
            val base = key.replace(scoreSuffix, "")
            val name = title.replace(titleSuffix, "").removeSuffix("成绩")
            if (base.isNotBlank() && name.isNotBlank() && !Regex("总分|总评|总成绩").containsMatchIn(name)) {
                // 门户明确标注的成绩列优先；缺少标题时才使用同组结果字段，基础字段最后兜底。
                // 一组项目只取一个原始成绩，不能把基础值、成绩值和其他别名拼成一个时间。
                val declared = columns.filter { (rawKey, caption) -> rawKey != key &&
                    !titleSuffix.containsMatchIn(caption) && caption.removeSuffix("成绩") == name }.keys
                val candidates = (declared + listOf("${base}cj", "${base}_cj", "${base}Cj", "${base}Result", "${base}_result", base)).distinct()
                val hasPair = candidates.any { rawKey -> (0 until batch.rows.length()).any {
                    batch.rows.getJSONObject(it).value(rawKey).isNotBlank()
                } }
                if (!titleSuffix.containsMatchIn(title) && !hasPair) return@forEach
                if (!titleSuffix.containsMatchIn(title)) allColumns[key] = name +
                    if (key.endsWith("dj", true) || key.endsWith("grade", true)) "等级" else "评分"
                rawResults[name] = (rawResults[name].orEmpty() + candidates).distinct()
            }
        }
        val safeColumns = allColumns.filter { (key, title) ->
            key !in setOf("xh", "xm", "xsid", "xsbh", "xsdm", "id", "pk", "sfzh", "xb", "xbmc", "xbdm", "csrq") &&
                !Regex("学号|姓名|身份证|出生|性别|操作").containsMatchIn(title)
        }
        val pairedKeys = rawResults.values.flatten().toSet()
        return (0 until batch.total).map { i ->
            val row = batch.rows.getJSONObject(i)
            val fields = (safeColumns.filterKeys { it !in pairedKeys }.mapNotNull { (key, title) ->
                row.value(key).takeIf { it.isNotBlank() }?.let { title to it }
            } + rawResults.mapNotNull { (name, candidates) ->
                candidates.firstNotNullOfOrNull { row.value(it).takeIf(String::isNotBlank) }?.let { "${name}成绩" to it }
            })
                .distinct()
            require(fields.isNotEmpty()) { "体测项目格式已变化，暂时无法识别" }
            val gender = profileGender.takeUnless { it == FitnessGender.UNKNOWN } ?: listOf("xbmc", "xb", "xbdm")
                .map { FitnessGender.of(row.value(it)) }.firstOrNull { it != FitnessGender.UNKNOWN } ?: FitnessGender.UNKNOWN
            FitnessRecord(row.value("xnxqmc", "xnmc", "xnxqdm", "xn").ifBlank { "体测记录 ${i + 1}" }, fields, gender, enrollmentYear)
        }
    }

}
