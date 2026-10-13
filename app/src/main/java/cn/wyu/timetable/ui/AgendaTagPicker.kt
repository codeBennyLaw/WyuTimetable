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
import cn.wyu.timetable.data.AgendaTags
import java.util.concurrent.Executor

/** 标签选择保留在新增弹窗下方，引用检查和标签库写入在日程工作队列完成。 */
internal object AgendaTagPicker {
    private const val TAG_PREF = "agendaTags"

    fun show(activity: Activity, io: Executor, selected: () -> List<String>, onSelected: (List<String>) -> Unit) {
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val rows = TagFlowLayout(activity)
        val accent = activity.getColor(R.color.accent)
        var picker: Dialog? = null
        var adding: Dialog? = null
        var busy = false
        var deleting: Dialog? = null
        var tags = emptyList<String>()
        var usage = emptyMap<String, Int>()
        fun text(value: String, size: Float, color: Int) = TextView(activity).apply {
            text = value; textSize = size; setTextColor(activity.getColor(color))
        }
        column.addView(text("点选标签，已选标签可再次点选取消", 13f, R.color.on_surface_muted).apply {
            setPadding(Glass.dp(activity, 4), 0, 0, Glass.dp(activity, 10))
        })
        column.addView(rows)
        lateinit var render: () -> Unit
        val add = text("＋ 新增", 13f, R.color.accent).apply {
            minimumHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER
            setPadding(Glass.dp(activity, 8), Glass.dp(activity, 4), Glass.dp(activity, 8), Glass.dp(activity, 4))
            setBackgroundResource(R.drawable.glass_row)
            contentDescription = "新增标签"
        }
        fun reload() {
            io.execute {
                val result = runCatching {
                    val references = AgendaTags.usage(AppCore.agendaTasks.all())
                    val saved = AppCore.prefs.getString(TAG_PREF).split("|").filter { it.isNotBlank() }
                    (saved + references.keys).distinct() to references
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed || picker?.isShowing != true) return@runOnUiThread
                    result.onSuccess { (saved, references) -> tags = saved; usage = references; render() }
                        .onFailure { Toast.makeText(activity, "标签读取失败，请重试", Toast.LENGTH_SHORT).show() }
                }
            }
        }
        render = {
            rows.removeAllViews()
            if (tags.isEmpty()) rows.addView(text("还没有标签", 14f, R.color.on_surface_muted).apply {
                setPadding(Glass.dp(activity, 12), Glass.dp(activity, 10), 0, Glass.dp(activity, 10))
            })
            tags.forEach { tag ->
                val checked = tag in selected()
                val row = LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = if (checked) AgendaEditDialog.tagSurface(accent, activity)
                        else activity.getDrawable(R.drawable.glass_row)
                    minimumHeight = Glass.dp(activity, 48)
                }
                val label = TextView(activity).apply {
                    text = if (checked) "✓ $tag" else tag
                    textSize = 13f
                    maxWidth = (activity.resources.displayMetrics.widthPixels * 0.92f).toInt() - Glass.dp(activity, 100)
                    setTextColor(activity.getColor(if (checked) R.color.accent else R.color.on_surface))
                    minHeight = Glass.dp(activity, 48)
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(Glass.dp(activity, 8), Glass.dp(activity, 4), Glass.dp(activity, 8), Glass.dp(activity, 4))
                    isFocusable = true
                    contentDescription = "${if (checked) "取消选择" else "选择"}标签 $tag"
                    setOnClickListener {
                        if (busy) return@setOnClickListener
                        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        onSelected(if (checked) selected().filterNot { it == tag } else (selected() + tag).distinct())
                        render()
                    }
                }
                val count = usage.getOrDefault(tag, 0)
                if (count > 0) label.contentDescription = "${label.contentDescription}，$count 项日程使用"
                row.addView(label, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                if (!checked && AgendaTags.canDelete(tag, usage, selected())) {
                    row.addView(text("×", 22f, R.color.on_surface_muted).apply {
                        gravity = Gravity.CENTER; setBackgroundResource(R.drawable.glass_row)
                        contentDescription = "删除未使用标签 $tag"
                        setOnClickListener {
                            if (busy) return@setOnClickListener
                            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                            if (deleting?.isShowing == true) return@setOnClickListener
                            deleting = GlassDialog.show(activity, "删除标签？", message = "确认从标签库删除“$tag”？",
                                positive = "删除", dismissOnOutside = false, onPositive = {
                                    if (!busy) {
                                        busy = true
                                        val selection = selected().toList()
                                        io.execute {
                                            val result = runCatching {
                                                val references = AgendaTags.usage(AppCore.agendaTasks.all())
                                                if (!AgendaTags.canDelete(tag, references, selection)) false
                                                else {
                                                    val saved = AppCore.prefs.getString(TAG_PREF).split("|")
                                                        .filter { it.isNotBlank() && it != tag }.distinct()
                                                    AppCore.prefs.putString(TAG_PREF, saved.joinToString("|"))
                                                    true
                                                }
                                            }
                                            activity.runOnUiThread {
                                                busy = false
                                                if (result.getOrDefault(false)) { tags = tags.filterNot { it == tag }; render() }
                                                else { Toast.makeText(activity, "标签仍被使用或删除失败", Toast.LENGTH_SHORT).show(); reload() }
                                            }
                                        }
                                    }
                                })
                        }
                    }, LinearLayout.LayoutParams(Glass.dp(activity, 48), Glass.dp(activity, 48)))
                }
                rows.addView(row)
            }
            rows.addView(add)
        }
        add.setOnClickListener {
            if (busy || adding?.isShowing == true) return@setOnClickListener
            add.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val input = EditText(activity).apply { Widgets.styleField(this); hint = "标签名称"; setSingleLine(true) }
            val error = text("", 13f, R.color.countdown_next).apply { visibility = View.GONE }
            form.addView(input); form.addView(error)
            adding = GlassDialog.show(activity, "新增标签", content = form, positive = "添加",
                dismissOnOutside = false, dismissOnPositive = false, onPositive = {
                    val tag = input.text.toString().trim()
                    if (tag.isBlank() || '|' in tag) {
                        error.text = if (tag.isBlank()) "请输入标签名称" else "标签名称不能包含 |"
                        error.visibility = View.VISIBLE
                    } else if (!busy) {
                        busy = true
                        io.execute {
                            val result = runCatching {
                                val saved = AppCore.prefs.getString(TAG_PREF).split("|").filter { it.isNotBlank() }
                                AppCore.prefs.putString(TAG_PREF, (saved + tag).distinct().joinToString("|"))
                            }
                            activity.runOnUiThread {
                                busy = false
                                result.onSuccess {
                                    onSelected((selected() + tag).distinct())
                                    adding?.dismiss(); adding = null
                                    reload()
                                }.onFailure { error.text = "标签保存失败，请重试"; error.visibility = View.VISIBLE }
                            }
                        }
                    }
                })
        }
        picker = GlassDialog.show(activity, "选择标签", content = column, negative = "完成")
        render(); reload()
    }
}
