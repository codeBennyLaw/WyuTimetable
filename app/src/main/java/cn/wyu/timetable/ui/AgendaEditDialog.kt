package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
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

/** 自建日程表单：时间段、名称、地点和标签，全部使用项目玻璃控件。 */
object AgendaEditDialog {
    private val io = Executors.newSingleThreadExecutor()
    private val timeOptions = (0 until 24 * 4).map { minutes ->
        "%02d:%02d".format(Locale.ROOT, minutes / 4, minutes % 4 * 15)
    }
    private const val TAG_PREF = "agendaTags"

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
        var start = existing?.startTime ?: "09:00"
        var end = existing?.endTime ?: "10:00"
        var selectedTags = existing?.tags.orEmpty()
        fun timeText() = "$start–$end"
        val timeButton = TextView(activity).apply {
            minHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
            textSize = 15f; setTextColor(activity.getColor(R.color.accent))
            setPadding(Glass.dp(activity, 14), Glass.dp(activity, 10), Glass.dp(activity, 14), Glass.dp(activity, 10))
            setBackgroundResource(R.drawable.glass_button); text = timeText()
            contentDescription = "选择时间段"
        }
        label("时间段"); form.addView(timeButton)
        val place = field("地点（可选）", existing?.location.orEmpty())
        val tagsButton = TextView(activity).apply {
            minHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
            textSize = 15f; setTextColor(activity.getColor(R.color.accent))
            setPadding(Glass.dp(activity, 14), Glass.dp(activity, 10), Glass.dp(activity, 14), Glass.dp(activity, 10))
            setBackgroundResource(R.drawable.glass_button)
            contentDescription = "选择标签"
        }
        fun refreshTags() { tagsButton.text = selectedTags.takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: "无标签" }
        label("标签"); form.addView(tagsButton); refreshTags()
        val error = label("").apply { visibility = View.GONE }
        fun chooseTime(title: String, current: String, next: (String) -> Unit) {
            GlassDialog.showList(activity, title, timeOptions) { index ->
                next(timeOptions[index])
                timeButton.text = timeText()
            }
        }
        timeButton.setOnClickListener {
            chooseTime("开始时间", start) { value ->
                start = value
                if (LocalTime.parse(end) <= LocalTime.parse(start)) end = timeOptions[(timeOptions.indexOf(start) + 4).coerceAtMost(timeOptions.lastIndex)]
                timeButton.text = timeText()
            }
        }
        tagsButton.setOnClickListener {
            val saved = AppCore.prefs.getString(TAG_PREF).split("|").filter { it.isNotBlank() }.distinct()
            val options = listOf("无标签", "新增标签") + saved
            GlassDialog.showList(activity, "选择标签", options) { index ->
                when (index) {
                    0 -> selectedTags = emptyList()
                    1 -> {
                        val input = EditText(activity).apply { Widgets.styleField(this); hint = "标签名称" }
                        GlassDialog.show(activity, "新增标签", content = input, positive = "添加", onPositive = {
                            val tag = input.text.toString().trim()
                            if (tag.isNotBlank()) {
                                val all = (saved + tag).distinct()
                                AppCore.prefs.putString(TAG_PREF, all.joinToString("|"))
                                selectedTags = listOf(tag); refreshTags()
                            }
                        })
                    }
                    else -> selectedTags = listOf(options[index])
                }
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
                val task = ManualAgenda(existing?.id ?: 0, name.text.toString().trim(), selectedDate.toString(),
                    start, end, place.text.toString().trim(), tags = selectedTags)
                task.validationError()?.let { error.text = it; error.visibility = View.VISIBLE }
                    ?: submit(task)
            }, neutral = if (existing == null) null else "删除", onNeutral = {
                GlassDialog.show(activity, "删除日程？", message = "确认删除这项日程？", positive = "删除",
                    onPositive = { submit(null, existing!!.id) })
            })
        return requireNotNull(dialog)
    }
}
