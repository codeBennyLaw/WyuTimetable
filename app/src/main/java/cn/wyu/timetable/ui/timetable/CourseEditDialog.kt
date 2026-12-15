package cn.wyu.timetable.ui.timetable

import android.app.Activity
import android.app.Dialog
import android.graphics.Rect
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.CourseEditRejected
import cn.wyu.timetable.data.CourseEditValues
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.ui.AnchoredTouch
import cn.wyu.timetable.ui.dialog.CalendarDatePicker
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.dialog.setOnDialogClickListener
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize
import cn.wyu.timetable.ui.feedback.localWriteFailure
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.concurrent.AppExecutors
import org.json.JSONArray
import org.json.JSONObject

/** 查看课程与编辑安排分开，只有确认进入编辑后才接受输入。 */
object CourseEditDialog {
    private val io = AppExecutors.single("course-write")

    fun create(activity: Activity, semester: String, existing: StoredCourse?, presetDay: Int = 0,
        presetPeriod: Int = 0, defaultWeek: Int = 1, displayedDate: LocalDate? = null,
        origin: DialogOrigin? = DialogOrigin.current,
        onSaved: () -> Unit): Dialog {
        if (existing == null) return editor(activity, semester, null, presetDay, presetPeriod,
            defaultWeek, displayedDate, origin, onSaved)
        val form = form(activity).apply {
            minimumWidth = (activity.resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(activity, 40)
        }
        fun field(parent: LinearLayout, caption: String, value: String) {
            label(activity, parent, caption)
            parent.addView(TextView(activity).apply {
                text = value.ifBlank { "—" }; setAppTextSize(15f)
                contentDescription = caption
                setTextColor(activity.getColor(R.color.on_surface))
                setPadding(Glass.dp(activity, 14), Glass.dp(activity, 11), Glass.dp(activity, 14), Glass.dp(activity, 11))
                setBackgroundResource(R.drawable.glass_field)
            })
        }
        fun pair(first: Pair<String, String>, second: Pair<String, String>) {
            val row = LinearLayout(activity).apply { isBaselineAligned = false }
            listOf(first, second).forEachIndexed { index, (caption, value) ->
                row.addView(form(activity).apply { field(this, caption, value) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (index == 1) marginStart = Glass.dp(activity, 12)
                    })
            }
            form.addView(row)
        }
        field(form, "课程名称", existing.name)
        pair("教师" to existing.teacher, "地点" to existing.location)
        pair("课序号" to sequence(existing), "课程大类" to existing.courseType)
        field(form, "考核方式", existing.assessmentMethod)
        var detail: Dialog? = null
        var editing: Dialog? = null
        var confirmation: Dialog? = null
        var deleting = false
        // 固定六项详情按内容展开；只在长字段或极小屏幕确实放不下时滚动兜底。
        detail = GlassDialog.show(activity, title = "课程", content = form, negative = null, maxHeightRatio = .82f,
            origin = origin,
            positive = "编辑", dismissOnPositive = false, onPositive = {
                if (!deleting && editing?.isShowing != true) {
                    editing = editor(activity, semester, existing, presetDay, presetPeriod,
                        defaultWeek, displayedDate) {
                        detail?.let(GlassDialog::dismiss)
                        onSaved()
                    }
                }
            }, neutral = "删除", neutralColor = R.color.countdown_next, dismissOnNeutral = false, onNeutral = {
                if (!deleting && confirmation?.isShowing != true) {
                    confirmation = GlassDialog.show(activity, "确认删除课程？",
                        message = "删除后将从课表中移除这节课。", positive = "确认删除", dismissOnPositive = false,
                        positiveColor = R.color.countdown_next, dismissOnOutside = false, onPositive = {
                            if (!deleting) {
                                deleting = true
                                io.execute {
                                    val result = runCatching { withCourseWritePermit {
                                        AppCore.courses.deleteCourse(existing.id)
                                    } }
                                    activity.runOnUiThread {
                                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                        deleting = false
                                        if (result.isSuccess) {
                                            confirmation?.let(GlassDialog::dismiss)
                                            detail?.let(GlassDialog::dismiss)
                                            onSaved()
                                        } else android.widget.Toast.makeText(activity,
                                            courseWriteFailure(result.exceptionOrNull(), "课程删除失败"), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        })
                }
            })
        return detail
    }

    private fun <T> withCourseWritePermit(work: () -> T): T {
        val permit = AppCore.syncEngine.acquireReadRefresh() ?: throw CourseEditRejected("课表同步中")
        return permit.use { work() }
    }

    private fun courseWriteFailure(error: Throwable?, fallback: String): String =
        if (error is CourseEditRejected) error.message ?: fallback else localWriteFailure(error, fallback)

    private fun form(activity: Activity) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false; clipToPadding = false
    }

    private fun label(activity: Activity, form: LinearLayout, caption: String) = TextView(activity).apply {
        text = caption; setAppTextSize(12f)
        setPadding(0, Glass.dp(activity, 8), 0, Glass.dp(activity, 4))
        setTextColor(activity.getColor(R.color.on_surface_muted))
    }.also(form::addView)

    private fun sequence(course: StoredCourse): String {
        val sourceWeek = runCatching {
            if (course.identityKey.startsWith("v2:")) JSONArray(course.identityKey.removePrefix("v2:")).getInt(1)
            else course.identityKey.split('|', limit = 6).getOrNull(1)?.toIntOrNull()
        }.getOrNull() ?: course.week
        val raw = runCatching { JSONObject(course.raw) }.getOrNull()
        val weeks = raw?.opt("zc")?.let(TimetableParser::parseWeekSet).orEmpty()
        val rawSequence = raw?.let(TimetableParser::courseSequence).orEmpty()
        return TimetableParser.courseSequenceForWeek(rawSequence.ifBlank { course.courseSequence }, weeks, sourceWeek)
    }

    private fun editor(activity: Activity, semester: String, existing: StoredCourse?, presetDay: Int,
        presetPeriod: Int, defaultWeek: Int, displayedDate: LocalDate?,
        origin: DialogOrigin? = DialogOrigin.current, onSaved: () -> Unit): Dialog {
        val repo = AppCore.courses
        val form = form(activity)
        fun field(caption: String, value: String, numeric: Boolean = false, host: LinearLayout = form): EditText {
            label(activity, host, caption)
            return EditText(activity).apply {
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
                setSingleLine(true); setText(value); Widgets.styleField(this)
                contentDescription = caption
            }.also(host::addView)
        }
        val name = field("课程名称", existing?.name.orEmpty())
        val teacher = field("教师", existing?.teacher.orEmpty())
        val location = field("地点", existing?.location.orEmpty())
        if (existing != null) label(activity, form, "修改将应用于本学期同课的全部课次。")
        var date = displayedDate
        label(activity, form, "日期")
        val dateButton = TextView(activity).apply {
            text = date?.toString() ?: "—"; isEnabled = date != null; setAppTextSize(15f); gravity = Gravity.CENTER_VERTICAL
            minHeight = Glass.dp(activity, 48)
            setTextColor(activity.getColor(R.color.accent))
            setPadding(Glass.dp(activity, 14), Glass.dp(activity, 10), Glass.dp(activity, 14), Glass.dp(activity, 10))
            setBackgroundResource(R.drawable.glass_button)
            contentDescription = "选择日期"
            AnchoredTouch.install(this, cornerDp = 24)
        }
        form.addView(dateButton)
        cn.wyu.timetable.ui.dialog.GlassActionFrame.wrap(dateButton)
        dateButton.setOnDialogClickListener {
            val picker = CalendarDatePicker(activity, checkNotNull(date))
            GlassDialog.show(activity, "选择日期", content = picker, positive = "确定", onPositive = {
                date = picker.selectedDate
                dateButton.text = date.toString()
            }, maxHeightRatio = 0.92f)
        }
        val periods = LinearLayout(activity).apply { clipChildren = false; clipToPadding = false }
        form.addView(periods)
        fun section(caption: String, value: Int): EditText {
            val host = form(activity)
            periods.addView(host, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (periods.childCount > 0) marginStart = Glass.dp(activity, 12)
            })
            return field(caption, value.takeIf { it > 0 }?.toString().orEmpty(), numeric = true, host = host)
        }
        val start = section("开始节次", existing?.periodStart ?: presetPeriod)
        val end = section("结束节次", existing?.periodEnd ?: presetPeriod)
        val assessment = field("考核方式", existing?.assessmentMethod.orEmpty())
        val error = label(activity, form, "").apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun showError(message: String) {
            error.text = message; error.visibility = View.VISIBLE
            error.post { error.requestRectangleOnScreen(Rect(0, 0, error.width, error.height)) }
        }
        var saving = false
        var dialog: Dialog? = null
        dialog = GlassDialog.show(activity, if (existing == null) "新增课程" else "编辑课程", content = form,
            origin = origin,
            positive = "保存", negative = "取消", dismissOnOutside = false,
            dismissOnPositive = false, onPositive = {
                if (!saving && date != null) {
                    val values = CourseEditValues(name.text.toString().trim(), teacher.text.toString().trim(),
                        location.text.toString().trim(), checkNotNull(date), start.text.toString().toIntOrNull() ?: 0,
                        end.text.toString().toIntOrNull() ?: 0, assessment.text.toString().trim())
                    val invalid = values.validationError()
                    if (invalid != null) showError(invalid)
                    else {
                        saving = true
                        io.execute {
                            val result = runCatching { withCourseWritePermit {
                                if (existing == null) repo.addCourse(semester, values, defaultWeek)
                                else repo.editCourse(existing.id, values, defaultWeek)
                            } }
                            activity.runOnUiThread {
                                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                saving = false
                                if (result.isSuccess) {
                                    dialog?.let(GlassDialog::dismiss)
                                    onSaved()
                                } else showError(courseWriteFailure(result.exceptionOrNull(), "课程保存失败"))
                            }
                        }
                    }
                }
            })
        if (date == null) io.execute {
            val resolved = runCatching {
                val source = existing?.date?.let(WeekMath::parseDate) ?: WeekMath.parseDate(repo.dateForWeekDay(
                    semester, existing?.week?.takeIf { it > 0 } ?: defaultWeek, existing?.dayOfWeek ?: presetDay))
                source?.let { AppCore.daySwaps.load().partner(it.toString())?.let(LocalDate::parse) ?: it }
                    ?: LocalDate.now(ZoneId.of("Asia/Shanghai"))
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return@runOnUiThread
                resolved.onSuccess { date = it; dateButton.text = it.toString(); dateButton.isEnabled = true }
                    .onFailure { showError(localWriteFailure(it, "日期读取失败")) }
            }
        }
        return dialog
    }
}
