package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.sync.CourseKeys

/** 液态玻璃课程新增和编辑弹窗。 */
object CourseEditDialog {

    fun create(
        activity: Activity,
        semester: String,
        existing: StoredCourse?,
        presetDay: Int = 0,
        presetPeriod: Int = 0,
        defaultWeek: Int = 1,
        onSaved: () -> Unit
    ): Dialog {
        val context = activity
        val repo = AppCore.courses
        val dp = { value: Int -> Glass.dp(context, value) }
        val form = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun field(label: String, value: String = "", numeric: Boolean = false): EditText {
            form.addView(TextView(context).apply {
                text = label
                textSize = 12f
                setPadding(0, dp(8), 0, 0)
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            })
            val edit = EditText(context).apply {
                setText(value)
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
                Widgets.styleField(this)
            }
            form.addView(edit)
            return edit
        }
        val name = field("课程名称", existing?.name.orEmpty())
        val teacher = field("教师", existing?.teacher.orEmpty())
        val location = field("地点", existing?.location.orEmpty())
        val day = field("星期（1=周一 … 7=周日）", (existing?.dayOfWeek ?: presetDay).toString(), numeric = true)
        val start = field("开始节次（1-10）", (existing?.periodStart ?: presetPeriod).toString(), numeric = true)
        val end = field("结束节次（1-10）", (existing?.periodEnd ?: presetPeriod).toString(), numeric = true)
        val week = field(
            "教学周（1-20；0=每周）",
            (existing?.week?.takeIf { it in 0..20 } ?: defaultWeek).toString(),
            numeric = true
        )
        val courseType = field("课程类型（必修课/选修课/通识课，可留空）", existing?.courseType.orEmpty())
        val retake = CheckBox(context).apply {
            text = "重修课程"
            Widgets.styleCheck(this)
            isChecked = existing?.isRetake == true
        }
        form.addView(retake)
        val date = field("日期（yyyy-MM-dd，可留空）", existing?.date.orEmpty())

        fun save() {
            val dayValue = day.text.toString().toIntOrNull()?.coerceIn(1, 7) ?: return
            val startValue = start.text.toString().toIntOrNull()?.coerceIn(1, 10) ?: return
            val endValue = maxOf(startValue, end.text.toString().toIntOrNull()?.coerceIn(1, 10) ?: startValue)
            val weekValue = week.text.toString().toIntOrNull()?.coerceIn(0, 20) ?: 1
            val dateValue = date.text.toString().trim().ifBlank {
                if (weekValue > 0) repo.weekDates(semester, weekValue)[dayValue].orEmpty() else ""
            }
            val periods = (startValue..endValue).toSet()
            val csv = periods.sorted().joinToString(",")
            val identity = CourseKeys.identity(
                semester, weekValue, dateValue, dayValue, startValue, name.text.toString()
            )
            val hash = CourseKeys.contentHash(
                endValue, teacher.text.toString(), location.text.toString(),
                existing?.startTime.orEmpty(), existing?.endTime.orEmpty(), csv,
                courseType.text.toString().trim(), retake.isChecked
            )
            val base = existing ?: StoredCourse(
                semester = semester, week = weekValue, dayOfWeek = dayValue,
                periodStart = startValue, periodEnd = endValue, periods = periods,
                name = "", origin = StoredCourse.ORIGIN_MANUAL
            )
            val saved = base.copy(
                semester = semester, week = weekValue, dayOfWeek = dayValue,
                periodStart = startValue, periodEnd = endValue, periods = periods,
                name = name.text.toString(), teacher = teacher.text.toString(),
                location = location.text.toString(), date = dateValue,
                userState = if (base.origin == StoredCourse.ORIGIN_API) StoredCourse.STATE_EDITED else base.userState,
                identityKey = if (base.origin == StoredCourse.ORIGIN_API) base.identityKey else identity,
                contentHash = if (base.origin == StoredCourse.ORIGIN_API) hash else base.contentHash
            )
            if (saved.id > 0) repo.update(saved) else repo.insert(saved)
            onSaved()
        }

        fun delete() {
            if (existing == null) return
            if (existing.origin == StoredCourse.ORIGIN_MANUAL) repo.deleteById(existing.id)
            else repo.update(existing.copy(userState = StoredCourse.STATE_DELETED))
            onSaved()
        }

        return GlassDialog.show(
            activity,
            title = if (existing == null) "新增课程" else "编辑课程",
            content = form,
            positive = "保存",
            onPositive = { save() },
            neutral = if (existing == null) null else "删除",
            onNeutral = {
                GlassDialog.show(
                    activity,
                    title = "确认删除课程？",
                    message = "删除后将从课表中移除这门课程。",
                    positive = "确认删除",
                    onPositive = { delete() },
                    negative = "取消"
                )
            },
            neutralColor = if (existing == null) null else android.R.color.holo_red_dark,
            negative = "取消"
        )
    }
}
