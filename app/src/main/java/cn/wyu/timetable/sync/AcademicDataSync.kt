package cn.wyu.timetable.sync

import cn.wyu.timetable.net.AcademicReadClient
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.AcademicReadRepository
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.data.TimetableDb
import cn.wyu.timetable.data.PrefsRepository
import java.time.LocalDate
import java.time.ZoneId

internal data class AcademicChangeSnapshot(val owner: String, val kind: String,
    val previous: AcademicReadRepository.Snapshot?, val body: String, val lines: List<String>, val fingerprint: String) {
    val label get() = when (kind) { "GRADES" -> "考试成绩"; "CREDITS" -> "学分"; else -> "体测" }
}

/** 登录、每日比对与确认更新共用同一份完整分页及账号校验。 */
internal object AcademicDataSync {
    private val kinds = listOf("GRADES", "FITNESS", "CREDITS")
    private fun body(kind: String, owner: String, previous: AcademicReadRepository.Snapshot?): String = AcademicReadClient(AppCore.session.engineForOwner(owner)).let { client -> when (kind) {
        "GRADES" -> client.grades()
        "FITNESS" -> client.fitness(previous?.body)
        "CREDITS" -> client.credits()
        else -> error("未知教务信息类型")
    } }
    private fun owner(): String? = AppCore.account.get()?.username
    private fun requireOwner(expected: String) { check(owner() == expected) { "账号已变化，请重新刷新" } }

    fun compare(today: String, onFailure: () -> Unit): List<AcademicChangeSnapshot> {
        val account = AppCore.account.get() ?: return emptyList()
        if (!account.hasPassword) return emptyList()
        val cache = AcademicReadRepository(AppCore.db)
        return kinds.mapNotNull { kind ->
            if (AppCore.prefs.getString("academicChecked:$kind:${account.username}") == today) return@mapNotNull null
            runCatching {
                requireOwner(account.username)
                val previous = cache.get(account.username, kind)
                val latest = body(kind, account.username, previous)
                requireOwner(account.username)
                val lines = AcademicReadChanges.between(kind, previous?.body, latest)
                val fingerprint = AcademicReadChanges.fingerprint(kind, latest)
                if (lines.isEmpty() || AppCore.prefs.getString("ignoredAcademic:$kind:${account.username}") == fingerprint) {
                    AppCore.prefs.putString("academicChecked:$kind:${account.username}", today)
                    null
                } else AcademicChangeSnapshot(account.username, kind, previous, latest, lines, fingerprint)
            }.onFailure { onFailure() }.getOrNull()
        }
    }

    fun requireCurrent(snapshots: List<AcademicChangeSnapshot>, db: TimetableDb = AppCore.db) {
        val cache = AcademicReadRepository(db)
        val currentOwner = db.readableDatabase.rawQuery("SELECT username FROM account WHERE id = 1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        snapshots.forEach { snapshot ->
            check(currentOwner == snapshot.owner) { "账号已变化，请重新刷新" }
            check(cache.get(snapshot.owner, snapshot.kind) == snapshot.previous) { "相关信息已在其他刷新中更新，请重新检查" }
        }
    }
    fun apply(snapshots: List<AcademicChangeSnapshot>, today: String, db: TimetableDb = AppCore.db) = db.withTransaction {
        requireCurrent(snapshots, db)
        val cache = AcademicReadRepository(db)
        val prefs = PrefsRepository(db)
        snapshots.forEach { snapshot ->
            cache.put(snapshot.owner, snapshot.kind, snapshot.body)
            prefs.putString("academicChecked:${snapshot.kind}:${snapshot.owner}", today)
            prefs.putString("ignoredAcademic:${snapshot.kind}:${snapshot.owner}", "")
        }
    }

    /** 每个来源独立提交；一个接口失败不会抹去另一个来源的本地结果。 */
    fun refreshAfterLogin(expectedOwner: String, onChanged: (AcademicDataChange) -> Unit): List<String> {
        val failed = mutableListOf<String>()
        val cache = AcademicReadRepository(AppCore.db)
        kinds.forEach { kind ->
            runCatching {
                requireOwner(expectedOwner)
                val latest = body(kind, expectedOwner, cache.get(expectedOwner, kind))
                val changed = AppCore.db.withTransaction {
                    requireOwner(expectedOwner)
                    val changed = cache.get(expectedOwner, kind)?.body != latest
                    cache.put(expectedOwner, kind, latest)
                    changed
                }
                if (changed) onChanged(AcademicDataChange(recordKinds = setOf(kind)))
            }.onFailure { failed += when (kind) { "GRADES" -> "成绩"; "CREDITS" -> "学分"; else -> "体测" } }
        }
        requireOwner(expectedOwner)
        val gradeCodes = cache.get(expectedOwner, "GRADES")?.let { runCatching { AcademicContent.grades(it.body).map { grade -> grade.semester } }.getOrDefault(emptyList()) }.orEmpty()
        val codes = (gradeCodes + AppCore.courses.semesters().map { it.code } + AppCore.exams.all().map { it.semester } +
            cn.wyu.timetable.net.WeekMath.defaultSemesterCode(LocalDate.now(ZoneId.of("Asia/Shanghai"))))
            .filter { it.matches(Regex("20\\d{4}")) }.distinct().sortedDescending()
        codes.forEach { code ->
            runCatching {
                val exams = cn.wyu.timetable.net.AcademicApiClient(AppCore.session.engineForOwner(expectedOwner)).fetchExams(code)
                val changed = AppCore.db.withTransaction {
                    requireOwner(expectedOwner)
                    AppCore.exams.replaceWithDates(code, exams)
                }
                if (changed.isNotEmpty()) onChanged(AcademicDataChange(examSemesters = setOf(code), affectedDates = changed))
            }.onFailure { failed += "考试（$code）" }
        }
        return failed
    }
}
