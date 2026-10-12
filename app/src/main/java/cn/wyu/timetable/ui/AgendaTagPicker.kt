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
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val accent = activity.getColor(R.color.accent)
        var picker: Dialog? = null
        var adding: Dialog? = null
        var busy = false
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
                    minimumHeight = Glass.dp(activity, 52)
                }
                val label = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(Glass.dp(activity, 12), Glass.dp(activity, 8), Glass.dp(activity, 8), Glass.dp(activity, 8))
                    isFocusable = true
                    contentDescription = "${if (checked) "取消选择" else "选择"}标签 $tag"
                    setOnClickListener {
                        if (busy) return@setOnClickListener
                        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        onSelected(if (checked) selected().filterNot { it == tag } else (selected() + tag).distinct())
                        render()
                    }
                }
                label.addView(text(tag, 15f, if (checked) R.color.accent else R.color.on_surface))
                val count = usage.getOrDefault(tag, 0)
                if (count > 0) label.addView(text("${count} 项日程使用", 11f, R.color.on_surface_muted))
                row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (checked) row.addView(text("✓", 17f, R.color.accent).apply {
                    gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(Glass.dp(activity, 48), Glass.dp(activity, 48)))
                else if (AgendaTags.canDelete(tag, usage, selected())) {
                    row.addView(text("×", 22f, R.color.on_surface_muted).apply {
                        gravity = Gravity.CENTER; setBackgroundResource(R.drawable.glass_row)
                        contentDescription = "删除未使用标签 $tag"
                        setOnClickListener {
                            if (busy) return@setOnClickListener
                            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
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
                    }, LinearLayout.LayoutParams(Glass.dp(activity, 48), Glass.dp(activity, 48)))
                }
                rows.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = Glass.dp(activity, 4)
                })
            }
        }
        val add = text("＋  新增标签", 15f, R.color.accent).apply {
            minimumHeight = Glass.dp(activity, 48); gravity = Gravity.CENTER_VERTICAL
            setPadding(Glass.dp(activity, 12), Glass.dp(activity, 8), Glass.dp(activity, 12), Glass.dp(activity, 8))
            setBackgroundResource(R.drawable.glass_row)
        }
        column.addView(add)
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
