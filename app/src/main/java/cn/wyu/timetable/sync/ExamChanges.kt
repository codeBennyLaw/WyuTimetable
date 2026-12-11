package cn.wyu.timetable.sync

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.toDigestHex
import java.security.MessageDigest

data class ExamChanges(val added: List<Exam>, val changed: List<Exam>, val removed: List<Exam>) {
    val hasChanges: Boolean get() = added.isNotEmpty() || changed.isNotEmpty() || removed.isNotEmpty()
    fun summary(): String = buildList {
        added.forEach { add("新增：${it.description()}") }
        changed.forEach { add("变更：${it.description()}") }
        removed.forEach { add("取消：${it.description()}") }
    }.joinToString("\n")

    companion object {
        fun between(local: List<Exam>, remote: List<Exam>): ExamChanges {
            val saved = local.associateBy { it.id }
            val latest = remote.associateBy { it.id }
            return ExamChanges(remote.filter { it.id !in saved },
                remote.filter { saved[it.id]?.signature()?.let { old -> old != it.signature() } == true },
                local.filter { it.id !in latest })
        }

        fun fingerprint(exams: List<Exam>): String = MessageDigest.getInstance("SHA-256")
            .digest(exams.sortedBy { it.id }.joinToString("\n") { it.id + it.signature() }.toByteArray())
            .toDigestHex()
    }
}
