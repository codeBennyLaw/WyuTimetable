package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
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
import java.util.concurrent.Executors

/** 自建日程表单：日期、名称、时间段、地点和标签。 */
object AgendaEditDialog {
    private val io = Executors.newSingleThreadExecutor()
    private val normalizeColon = InputFilter { source, start, end, _, _, _ ->
        if ((start until end).none { source[it] == '：' }) null
        else SpannableStringBuilder(source, start, end).apply {
            for (index in indices) if (this[index] == '：') replace(index, index + 1, ":")
        }
    }

    private fun timeValue(field: EditText): String = field.text.toString().trim().replace('：', ':').let {
        if (Regex("[0-9]:[0-9]{2}").matches(it)) "0$it" else it
    }

    fun show(activity: Activity, selectedDate: LocalDate, existing: ManualAgenda? = null,
        onSaved: () -> Unit): Dialog {
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        fun label(value: String, host: LinearLayout = form) = TextView(activity).apply {
            text = value; textSize = 13f
            setTextColor(activity.getColor(R.color.on_surface_muted))
            setPadding(0, Glass.dp(activity, 8), 0, Glass.dp(activity, 4))
        }.also(host::addView)
        fun field(caption: String, value: String, host: LinearLayout = form): EditText {
            label(caption, host)
            return EditText(activity).apply {
                setSingleLine(true); setText(value); Widgets.styleField(this)
                contentDescription = caption
            }.also(host::addView)
        }
        var date = existing?.date?.let(LocalDate::parse) ?: selectedDate
        label("日期")
        val dateButton = TextView(activity).apply {
            minHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
            textSize = 15f; setTextColor(activity.getColor(R.color.accent))
            setPadding(Glass.dp(activity, 14), Glass.dp(activity, 10), Glass.dp(activity, 14), Glass.dp(activity, 10))
            setBackgroundResource(R.drawable.glass_button)
            text = date.toString()
            contentDescription = "选择日期"
            AnchoredTouch.install(this, cornerDp = 24)
        }
        form.addView(dateButton)
        dateButton.setOnClickListener {
            val picker = CalendarDatePicker(activity, date)
            GlassDialog.show(activity, "选择日期", content = picker, positive = "确定", onPositive = {
                date = picker.selectedDate
                dateButton.text = date.toString()
            }, scrollContent = false, maxHeightRatio = 0.92f)
        }
        val name = field("日程名称", existing?.title.orEmpty())
        var selectedTags = cn.wyu.timetable.data.AgendaTags.initialSelection(existing)
        val times = LinearLayout(activity).apply { clipChildren = false; clipToPadding = false }
        fun timeField(caption: String, value: String): EditText {
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            val input = field(caption, value, column).apply {
                // 部分系统的时间键盘没有冒号键，使用文本键盘保证中英文冒号都可输入。
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                hint = "HH:mm"
                filters = arrayOf(normalizeColon)
            }
            times.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (times.childCount > 0) marginStart = Glass.dp(activity, 8)
            })
            return input
        }
        val startInput = timeField("开始时间", existing?.startTime ?: "09:00")
        val endInput = timeField("结束时间", existing?.endTime ?: "10:00")
        form.addView(times)
        val place = field("地点（可选）", existing?.location.orEmpty())
        val tagsButton = TextView(activity).apply {
            minHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
            textSize = 13f; setTextColor(activity.getColor(R.color.accent))
            setPadding(Glass.dp(activity, 8), Glass.dp(activity, 4), Glass.dp(activity, 8), Glass.dp(activity, 4))
            setBackgroundResource(R.drawable.glass_row)
            contentDescription = "选择标签"
            AnchoredTouch.install(this)
        }
        label("标签")
        val tagChips = TagFlowLayout(activity).apply { clipChildren = false; clipToPadding = false }
        form.addView(tagChips)
        tagsButton.text = "＋  选择标签"
        fun refreshTags() {
            tagChips.removeAllViews()
            tagChips.addView(tagsButton)
            val tones = AgendaBadge.colors(activity, selectedTags)
            selectedTags.forEach { tag ->
                tagChips.addView(AgendaTagChip(activity, tag, tones.getValue(tag),
                    action = AgendaTagChip.Action.REMOVE, onAction = {
                        selectedTags = selectedTags.filterNot { it == tag }
                        refreshTags()
                    }))
            }
        }
        refreshTags()
        val error = label("").apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        tagsButton.setOnClickListener {
            tagsButton.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            AgendaTagPicker.show(activity, io, { selectedTags }) { tags ->
                selectedTags = tags
                refreshTags()
            }
        }
        var dialog: Dialog? = null
        var saving = false
        fun submit(task: ManualAgenda?, deleteId: Long? = null) {
            if (saving) return; saving = true
            io.execute {
                val result = runCatching { if (deleteId != null) AppCore.agendaTasks.delete(deleteId) else AppCore.agendaTasks.save(task!!) }
                activity.runOnUiThread {
                    saving = false
                    if (result.isSuccess) { dialog?.dismiss(); onSaved() }
                    else Toast.makeText(activity, "日程保存失败，请重试", Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog = GlassDialog.show(activity, if (existing == null) "新增日程" else "编辑日程",
            content = form, dismissOnOutside = false, dismissOnBack = false,
            positive = "保存", dismissOnPositive = false, onPositive = {
                val task = ManualAgenda(existing?.id ?: 0, name.text.toString().trim(), date.toString(),
                    timeValue(startInput), timeValue(endInput), place.text.toString().trim(),
                    notes = existing?.notes.orEmpty(), tags = selectedTags)
                task.validationError()?.let {
                    error.text = it; error.visibility = View.VISIBLE
                    error.post { error.requestRectangleOnScreen(android.graphics.Rect(0, 0, error.width, error.height)) }
                }
                    ?: submit(task)
            }, neutral = if (existing == null) null else "删除日程",
            neutralColor = R.color.countdown_next, dismissOnNeutral = false, onNeutral = {
                GlassDialog.show(activity, "删除日程？", message = "确认删除“${existing?.title}”？删除后无法恢复。", positive = "删除日程",
                    positiveColor = R.color.countdown_next, dismissOnOutside = false,
                    onPositive = { submit(null, existing!!.id) })
            })
        return requireNotNull(dialog)
    }
}
