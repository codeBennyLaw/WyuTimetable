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
import java.util.Locale
import java.util.concurrent.Executors

/** 自建日程表单：时间段、名称、地点和标签，全部使用项目玻璃控件。 */
object AgendaEditDialog {
    private val io = Executors.newSingleThreadExecutor()
    private val timeOptions = (0 until 24 * 4).map { minutes ->
        "%02d:%02d".format(Locale.ROOT, minutes / 4, minutes % 4 * 15)
    }

    internal fun tagSurface(color: Int, activity: Activity) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = Glass.dp(activity, 14).toFloat()
        setColor(android.graphics.Color.argb(26, android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color)))
        setStroke(Glass.dp(activity, 1), android.graphics.Color.argb(70,
            android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color)))
    }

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
        val times = LinearLayout(activity)
        fun timeField(caption: String, value: String): TextView {
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            column.addView(TextView(activity).apply {
                text = caption; textSize = 13f; setTextColor(activity.getColor(R.color.on_surface_muted))
                setPadding(0, Glass.dp(activity, 8), 0, Glass.dp(activity, 4))
            })
            val button = TextView(activity).apply {
                minHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
                textSize = 15f; setTextColor(activity.getColor(R.color.accent))
                setPadding(Glass.dp(activity, 14), Glass.dp(activity, 10), Glass.dp(activity, 14), Glass.dp(activity, 10))
                setBackgroundResource(R.drawable.glass_button); text = value
                contentDescription = "选择$caption"
            }
            column.addView(button, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            times.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (times.childCount > 0) marginStart = Glass.dp(activity, 8)
            })
            return button
        }
        val startButton = timeField("开始时间", start)
        val endButton = timeField("结束时间", end)
        form.addView(times)
        val place = field("地点（可选）", existing?.location.orEmpty())
        val tagsButton = TextView(activity).apply {
            minHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
            textSize = 13f; setTextColor(activity.getColor(R.color.accent))
            setPadding(Glass.dp(activity, 8), Glass.dp(activity, 4), Glass.dp(activity, 8), Glass.dp(activity, 4))
            setBackgroundResource(R.drawable.glass_row)
            contentDescription = "选择标签"
        }
        label("标签")
        val tagChips = TagFlowLayout(activity)
        form.addView(tagChips)
        tagsButton.text = "＋  选择标签"
        fun refreshTags() {
            tagChips.removeAllViews()
            tagChips.addView(tagsButton)
            selectedTags.forEach { tag ->
                val chip = LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = tagSurface(activity.getColor(R.color.accent), activity)
                }
                chip.addView(TextView(activity).apply {
                    text = tag; textSize = 13f
                    maxWidth = (activity.resources.displayMetrics.widthPixels * 0.92f).toInt() - Glass.dp(activity, 100)
                    setTextColor(activity.getColor(R.color.accent))
                    setPadding(Glass.dp(activity, 8), 0, 0, 0)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                chip.addView(TextView(activity).apply {
                    text = "×"; textSize = 20f; gravity = Gravity.CENTER
                    setTextColor(activity.getColor(R.color.accent))
                    contentDescription = "删除标签 $tag"
                    setBackgroundResource(R.drawable.glass_row)
                    setOnClickListener {
                        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        selectedTags = selectedTags.filterNot { it == tag }; refreshTags()
                    }
                }, LinearLayout.LayoutParams(Glass.dp(activity, 48), Glass.dp(activity, 48)))
                tagChips.addView(chip)
            }
        }
        refreshTags()
        val error = label("").apply { visibility = View.GONE }
        fun chooseTime(caption: String, next: (String) -> Unit) {
            GlassDialog.showList(activity, caption, timeOptions) { index -> next(timeOptions[index]) }
        }
        startButton.setOnClickListener {
            chooseTime("开始时间") { value -> start = value; startButton.text = start }
        }
        endButton.setOnClickListener {
            chooseTime("结束时间") { value -> end = value; endButton.text = end }
        }
        tagsButton.setOnClickListener {
            tagsButton.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            AgendaTagPicker.show(activity, io, { selectedTags }) { tags ->
                selectedTags = tags; refreshTags()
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
                    start, end, place.text.toString().trim(), notes = existing?.notes.orEmpty(), tags = selectedTags)
                task.validationError()?.let { error.text = it; error.visibility = View.VISIBLE }
                    ?: submit(task)
            }, neutral = if (existing == null) null else "删除", onNeutral = {
                GlassDialog.show(activity, "删除日程？", message = "确认删除这项日程？", positive = "删除",
                    onPositive = { submit(null, existing!!.id) })
            })
        return requireNotNull(dialog)
    }
}
