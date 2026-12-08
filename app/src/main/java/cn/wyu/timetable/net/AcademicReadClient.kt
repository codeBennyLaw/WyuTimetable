package cn.wyu.timetable.net

import org.json.JSONArray
import org.json.JSONObject

/** 更多页只读请求，复用限速和会话；完成所有分页后才交给缓存。 */
internal class AcademicReadClient(private val engine: HttpEngine) {
    private val base = "https://jxgl.wyu.edu.cn"

    fun grades(): String {
        val page = "$base/new/student/xskccj/main.page"
        ready(page)
        return pages { n -> engine.request("GET",
            "$base/new/student/xskccj/kccjDatas?xnxqdm=&source=kccjlist&primarySort=cjdm%20desc&page=$n&rows=100",
            referer = page).checked() }.also { AcademicContent.grades(it) }
    }

    fun fitness(previousBody: String?): String {
        val page = "$base/new/student/xstccj"
        val html = ready(page)
        val columns = AcademicContent.fitnessColumns(html)
        val body = pages { n -> engine.request("POST", "$page/datas", mapOf("page" to "$n", "rows" to "100",
            "sort" to "xnxqdm", "order" to "asc"), referer = page).checked() }
        val records = AcademicContent.fitness(body, columns)
        val profile = runCatching(::profilePage)
            .getOrElse { if (it is HttpEngine.SessionExpired) throw it else "" }
        val profileGender = FitnessGender.fromProfile(profile)
        val recordGenders = records.map { it.gender }.filter { it != FitnessGender.UNKNOWN }.distinct()
        val gender = profileGender.takeUnless { it == FitnessGender.UNKNOWN } ?: when (recordGenders.size) {
            0 -> FitnessGender.fromSnapshot(previousBody)
            1 -> recordGenders.single()
            else -> FitnessGender.UNKNOWN
        }
        return JSONObject(body).put("columns", JSONObject(columns)).put("gender", gender.name).toString()
    }

    fun studentProfile(): StudentProfile = StudentProfile.parse(profilePage()) ?: throw HttpEngine.UnexpectedResponse()

    private fun profilePage() = ready("$base/new/student/xjkpxx/edit.page")

    fun credits(): String {
        val page = "$base/new/student/xscxxf/main.page"
        ready(page)
        return pages { n -> engine.request("POST", "$base/new/student/xscxxf/datas",
            mapOf("page" to "$n", "rows" to "100", "sort" to "sbxfdm", "order" to "asc"), referer = page).checked()
        }.also { AcademicContent.credits(it) }
    }

    private fun ready(url: String) = engine.request("GET", url, referer = AcademicApiClient.PAGE_REFERER).checked()
    private fun HttpResponse.checked(): String {
        if (requiresLogin())
            throw HttpEngine.SessionExpired("请到设置中重新登录教务系统")
        if (status in 300..399) throw HttpEngine.UnexpectedResponse()
        check(status in 200..299) { "教务请求失败（$status），已保留上次结果" }
        return body
    }

    internal fun pages(request: (Int) -> String): String {
        val all = JSONArray()
        val batches = mutableSetOf<String>()
        var expected: Int? = null
        for (n in 1..100) {
            val batch = AcademicContent.batch(request(n))
            check(batch.rows.length() == 0 || batches.add(batch.rows.toString())) { "教务分页重复，已保留上次结果" }
            check(expected == null || expected == batch.total) { "教务记录正在变化，请稍后刷新" }
            expected = batch.total
            for (i in 0 until batch.rows.length()) all.put(batch.rows.getJSONObject(i))
            check(all.length() <= batch.total) { "教务分页超出总数" }
            if (all.length() == batch.total) return JSONObject().put("rows", all).put("total", all.length()).toString()
            check(batch.rows.length() > 0) { "教务分页不完整，已保留上次结果" }
        }
        error("教务分页超过限制，已保留上次结果")
    }
}
