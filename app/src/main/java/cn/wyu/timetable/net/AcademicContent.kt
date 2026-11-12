package cn.wyu.timetable.net

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URI

data class GradeRecord(val id: String, val semester: String, val name: String, val score: String,
    val credits: String, val points: String, val category: String, val pendingEvaluation: Boolean)

data class FitnessRecord(val title: String, val fields: List<Pair<String, String>>)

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

    fun grades(body: String): List<GradeRecord> {
        val batch = batch(body)
        require(batch.rows.length() == batch.total) { "成绩未完整返回" }
        return (0 until batch.total).map { i ->
            val row = batch.rows.getJSONObject(i)
            val name = row.value("kcmc")
            require(name.isNotBlank()) { "成绩缺少课程名称" }
            GradeRecord(row.value("cjdm", "kcrwdm", "kcdm"), row.value("xnxqdm"), name,
                row.value("zcj", "zcjmc"), row.value("xf"), row.value("cjjd"), row.value("kcflmc", "kcdlmc"),
                row.value("wpj") == "1")
        }
    }

    /** 优先使用门户表头给出的中文名称，兼容各年级不同的体测项目。 */
    fun fitnessColumns(html: String): Map<String, String> {
        val columns = linkedMapOf<String, String>()
        Jsoup.parse(html).select("th").forEach { th ->
            val field = Regex("field\\s*:\\s*['\"]([^'\"]+)").find(th.attr("data-options"))?.groupValues?.get(1)
                ?: th.attr("field")
            if (field.isNotBlank() && th.text().isNotBlank()) columns[field] = th.text()
        }
        val field = Regex("['\"]?field['\"]?\\s*:\\s*['\"]([^'\"]+)['\"]")
        val title = Regex("['\"]?title['\"]?\\s*:\\s*['\"]([^'\"]+)['\"]")
        Regex("\\{[^{}<>]{0,4000}\\}").findAll(html).forEach { objectLiteral ->
            val key = field.find(objectLiteral.value)?.groupValues?.get(1)
            val caption = title.find(objectLiteral.value)?.groupValues?.get(1)
            if (key != null && caption != null) columns.putIfAbsent(key, Jsoup.parse(caption).text())
        }
        return columns
    }

    private val fitnessNames = linkedMapOf("xnxqmc" to "学期", "xnmc" to "学年", "tcrq" to "测试日期",
        "zcj" to "总成绩", "zpf" to "总分", "zf" to "总分", "djmc" to "等级", "tzdjmc" to "等级",
        "sg" to "身高", "tz" to "体重", "bmi" to "BMI", "fhl" to "肺活量", "wsqq" to "坐位体前屈",
        "ldty" to "立定跳远", "wsm" to "50米跑", "p50" to "50米跑", "yytxs" to "引体向上",
        "ywqz" to "仰卧起坐", "bbm" to "800米跑", "yqm" to "1000米跑")

    fun fitness(body: String, columns: Map<String, String>): List<FitnessRecord> {
        val batch = batch(body)
        require(batch.total == batch.rows.length()) { "体测记录未完整返回" }
        val safeColumns = (fitnessNames + columns).filter { (key, title) ->
            key !in setOf("xh", "xm", "xsid", "xsbh", "xsdm", "id", "pk", "sfzh", "xb", "xbmc", "csrq") &&
                !Regex("学号|姓名|身份证|出生|操作").containsMatchIn(title)
        }
        return (0 until batch.total).map { i ->
            val row = batch.rows.getJSONObject(i)
            val fields = safeColumns.mapNotNull { (key, title) -> row.value(key).takeIf { it.isNotBlank() }?.let { title to it } }
                .distinct()
            require(fields.isNotEmpty()) { "体测项目格式已变化，暂时无法识别" }
            FitnessRecord(row.value("xnxqmc", "xnmc", "xnxqdm", "xn").ifBlank { "体测记录 ${i + 1}" }, fields)
        }
    }

    /** 从账号实际菜单发现校历地址，避免硬编码某个学期或猜测接口。 */
    fun calendarUrl(body: String): String {
        fun visit(value: Any?): String? {
            when (value) {
                is JSONArray -> for (i in 0 until value.length()) visit(value.opt(i))?.let { return it }
                is JSONObject -> {
                    val name = value.value("text", "name", "title", "mc", "cdmc", "menuName", "menuname")
                    if (name.contains("校历")) {
                        val keys = arrayOf("url", "href", "link", "menuUrl", "menuurl", "cdlj", "cdurl")
                        val rawPath = value.value(*keys).ifBlank { value.optJSONObject("attributes")?.value(*keys).orEmpty() }
                        val path = if (rawPath.startsWith("new/")) "/$rawPath" else rawPath
                        val uri = runCatching { URI("https://jxgl.wyu.edu.cn/new/").resolve(path) }.getOrNull()
                        if (path.isNotBlank() && uri?.scheme == "https" && uri.host == "jxgl.wyu.edu.cn" &&
                            uri.rawUserInfo == null && uri.path.startsWith("/new/")) return uri.toString()
                    }
                    value.keys().forEach { key -> visit(value.opt(key))?.let { return it } }
                }
            }
            return null
        }
        val root = org.json.JSONTokener(body).nextValue()
        if (root is JSONObject && root.optString("code") in listOf("401", "-401"))
            throw HttpEngine.SessionExpired("请到设置中重新登录教务系统")
        return visit(root) ?: throw IllegalArgumentException("当前教务菜单未提供校历，请刷新重试")
    }
}
