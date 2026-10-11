package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.app.TimePickerDialog
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.ManualAgenda
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.concurrent.Executors

/** 以当前浏览日期预填自建日程，保存失败或输入错误时保留表单。 */
object AgendaEditDialog {
    private val io = Executors.newSingleThreadExecutor()

    fun show(activity: Activity, selectedDate: LocalDate, existing: ManualAgenda? = null,
        onSaved: () -> Unit): Dialog {
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun label(value: String) = TextView(activity).apply {
            text = value; textSize = 13f
            setTextColor(activity.getColor(R.color.on_surface_muted))
            setPadding(0, Glass.dp(activity, 8), 0, Glass.dp(activity, 4))
        }.also(form::addView)
        fun field(caption: String, value: String): EditText {
            label(caption)
            return EditText(activity).apply {
                setSingleLine(true); setText(value); Widgets.styleField(this)
            }.also(form::addView)
        }
        val name = field("日程名称", existing?.title.orEmpty())
        var date = existing?.date?.let(LocalDate::parse) ?: selectedDate
        var start = existing?.startTime?.let(LocalTime::parse) ?: LocalTime.of(9, 0)
        var end = existing?.endTime?.let(LocalTime::parse) ?: LocalTime.of(10, 0)
        fun button(caption: String): TextView {
            label(caption)
            return TextView(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minHeight = Glass.dp(activity, 48)
                textSize = 15f; setTextColor(activity.getColor(R.color.accent))
                setPadding(Glass.dp(activity, 14), Glass.dp(activity, 10),
                    Glass.dp(activity, 14), Glass.dp(activity, 10))
                setBackgroundResource(R.drawable.glass_button)
                isFocusable = true
            }.also(form::addView)
        }
        button("日期").apply {
            text = date.toString()
            setOnClickListener {
                val picker = CalendarDatePicker(activity, date)
                GlassDialog.show(activity, "选择日期", content = picker, positive = "确定",
                    onPositive = { date = picker.selectedDate; text = date.toString() },
                    scrollContent = false, maxHeightRatio = 0.92f)
            }
        }
        fun format(time: LocalTime) = String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)
        button("开始时间").apply {
            text = format(start)
            setOnClickListener {
                TimePickerDialog(activity, { _, hour, minute ->
                    start = LocalTime.of(hour, minute); text = format(start)
                }, start.hour, start.minute, true).show()
            }
        }
        button("结束时间").apply {
            text = format(end)
            setOnClickListener {
                TimePickerDialog(activity, { _, hour, minute ->
                    end = LocalTime.of(hour, minute); text = format(end)
                }, end.hour, end.minute, true).show()
            }
        }
        val place = field("地点（可选）", existing?.location.orEmpty())
        val notes = field("备注（可选）", existing?.notes.orEmpty())
        val error = label("").apply { visibility = View.GONE }
        var dialog: Dialog? = null
        var saving = false
        fun submit(task: ManualAgenda?, deleteId: Long? = null) {
            if (saving) return
            saving = true
            io.execute {
                val result = runCatching {
                    if (deleteId != null) AppCore.agendaTasks.delete(deleteId)
                    else AppCore.agendaTasks.save(task!!)
                }
                activity.runOnUiThread {
                    saving = false
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (result.isSuccess) {
                        dialog?.dismiss()
                        onSaved()
                    } else {
                        Toast.makeText(activity, "日程保存失败，请重试", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        dialog = GlassDialog.show(activity, if (existing == null) "新增日程" else "编辑日程",
            content = form, positive = "保存", dismissOnPositive = false, onPositive = {
                val task = ManualAgenda(existing?.id ?: 0, name.text.toString().trim(), date.toString(),
                    format(start), format(end), place.text.toString().trim(), notes.text.toString().trim())
                val problem = task.validationError()
                if (problem != null) {
                    error.text = problem; error.visibility = View.VISIBLE
                    if (task.title.isBlank()) name.error = problem
                } else submit(task)
            }, neutral = if (existing == null) null else "删除", onNeutral = {
                GlassDialog.show(activity, "删除日程？", message = "确认删除这项日程？",
                    positive = "删除", onPositive = { submit(null, existing!!.id) })
            })
        return requireNotNull(dialog)
    }
}
