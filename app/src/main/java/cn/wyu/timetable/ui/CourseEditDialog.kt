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
import cn.wyu.timetable.net.TimetableParser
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
        fun field(label: String, value: String = "", numeric: Boolean = false,
                  host: LinearLayout = form): EditText {
            host.addView(TextView(context).apply {
                text = label
                textSize = 12f
                setPadding(0, dp(8), 0, 0)
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            })
            return EditText(context).apply {
                setText(value)
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
                Widgets.styleField(this)
                host.addView(this)
            }
        }
        fun readOnlyField(label: String, value: String, host: LinearLayout = form) {
            host.addView(TextView(context).apply {
                text = label
                textSize = 12f
                setPadding(0, dp(8), 0, 0)
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            })
            host.addView(TextView(context).apply {
                text = value.ifBlank { "—" }
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
                background = ContextCompat.getDrawable(context, R.drawable.glass_field)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                isFocusable = false
                isClickable = false
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
            })
        }
        val name = field("课程名称", existing?.name.orEmpty())
        val teacher = field("教师", existing?.teacher.orEmpty())
        val location = field("地点", existing?.location.orEmpty())
        val day = field("星期", (existing?.dayOfWeek ?: presetDay).takeIf { it > 0 }?.toString().orEmpty(), numeric = true)
        val sectionRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        form.addView(sectionRow)
        val startHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val endHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        sectionRow.addView(startHost, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sectionRow.addView(endHost, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
        })
        val start = field("开始节次", (existing?.periodStart ?: presetPeriod).takeIf { it > 0 }?.toString().orEmpty(),
            numeric = true, host = startHost)
        val end = field("结束节次", (existing?.periodEnd ?: presetPeriod).takeIf { it > 0 }?.toString().orEmpty(),
            numeric = true, host = endHost)
        // 课序号由教务接口提供，仅展示，不允许手动修改。
        readOnlyField("课序号", existing?.let { course ->
            val row = runCatching { org.json.JSONObject(course.raw) }.getOrNull()
            val weeks = row?.opt("zc")?.let(TimetableParser::parseWeekSet).orEmpty()
            val rawSequence = row?.let(TimetableParser::courseSequence).orEmpty()
            if (weeks.isNotEmpty() && rawSequence.isNotBlank())
                TimetableParser.courseSequenceForWeek(rawSequence, weeks, course.week)
            else TimetableParser.courseSequenceForWeek(course.courseSequence, weeks, course.week)
        }.orEmpty())
        val courseType = field("课程大类", existing?.courseType.orEmpty())
        val assessment = field("考核方式", existing?.assessmentMethod.orEmpty())
        val retake = CheckBox(context).apply {
            text = "是否重修"
            Widgets.styleCheck(this)
            isChecked = existing?.isRetake == true
        }
        form.addView(retake)

        fun save() {
            val dayValue = day.text.toString().toIntOrNull()?.coerceIn(1, 7) ?: return
            val startValue = start.text.toString().toIntOrNull()?.coerceIn(1, 10) ?: return
            val endValue = maxOf(startValue, end.text.toString().toIntOrNull()?.coerceIn(1, 10) ?: startValue)
            val weekValue = existing?.week ?: defaultWeek
            var dateValue = existing?.date?.takeIf { existing.dayOfWeek == dayValue && existing.week == weekValue }
                ?: repo.dateForWeekDay(semester, weekValue, dayValue)
            val periods = (startValue..endValue).toSet()
            fun clock(minutes: Int?): String = minutes?.let {
                "%02d:%02d".format(it / 60, it % 60)
            }.orEmpty()
            val changedPeriods = existing == null || existing.periodStart != startValue || existing.periodEnd != endValue
            val startTime = if (changedPeriods || existing?.startTime.isNullOrBlank()) clock(cn.wyu.timetable.net.TimetableParser.sectionStartMinutes.getOrNull(startValue - 1))
                else existing.startTime
            val endTime = when {
                changedPeriods || existing?.endTime.isNullOrBlank() ->
                    clock(cn.wyu.timetable.net.TimetableParser.sectionEndMinutes(endValue))
                existing.origin == StoredCourse.ORIGIN_MANUAL ->
                    cn.wyu.timetable.net.TimetableParser.correctedManualEndTime(endValue, existing.endTime)
                else -> existing.endTime
            }
            // 未同步过教学周日期时，当前正在上的手动课程仍可立即启用下课提醒。
            if (dateValue.isBlank()) {
                val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
                val nowMinutes = java.time.LocalTime.now(java.time.ZoneId.of("Asia/Shanghai"))
                    .let { it.hour * 60 + it.minute }
                fun minutes(value: String): Int? {
                    val parts = value.split(":")
                    if (parts.size != 2) return null
                    val hour = parts[0].toIntOrNull() ?: return null
                    val minute = parts[1].toIntOrNull() ?: return null
                    return hour * 60 + minute
                }
                val begin = minutes(startTime)
                val finish = minutes(endTime)
                if (today.dayOfWeek.value == dayValue && begin != null && finish != null &&
                    nowMinutes in begin until finish) dateValue = today.toString()
            }
            val csv = periods.sorted().joinToString(",")
            val identity = CourseKeys.identity(
                semester, weekValue, dateValue, dayValue, startValue, name.text.toString()
            )
            val hash = CourseKeys.contentHash(
                endValue, teacher.text.toString(), location.text.toString(),
                startTime, endTime, csv,
                courseType.text.toString().trim(), retake.isChecked, assessment.text.toString().trim()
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
                startTime = startTime, endTime = endTime,
                courseType = courseType.text.toString().trim(),
                isRetake = retake.isChecked, assessmentMethod = assessment.text.toString().trim(),
                userState = if (base.origin == StoredCourse.ORIGIN_API) StoredCourse.STATE_EDITED else base.userState,
                identityKey = if (base.origin == StoredCourse.ORIGIN_API) base.identityKey else identity,
                contentHash = if (base.origin == StoredCourse.ORIGIN_API) hash else base.contentHash
            )
            if (saved.id > 0) repo.update(saved) else repo.insert(saved)
            onSaved()
            if (saved.origin == StoredCourse.ORIGIN_MANUAL && dateValue.isEmpty()) {
                android.widget.Toast.makeText(context, "这门课缺少学期日期，先同步教务课表才能开启实时提醒", android.widget.Toast.LENGTH_LONG).show()
            }
        }

        fun delete() {
            if (existing == null) return
            if (existing.origin == StoredCourse.ORIGIN_MANUAL) repo.deleteById(existing.id)
            else repo.update(existing.copy(userState = StoredCourse.STATE_DELETED))
            onSaved()
        }

        return GlassDialog.show(
            activity,
            title = "课程",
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
