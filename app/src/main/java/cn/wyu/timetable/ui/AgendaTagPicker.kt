package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AgendaTags
import java.util.concurrent.Executor

/** 标签库独立于待确认的选择，保护保存的引用和打开弹窗时的表单标签。 */
internal object AgendaTagPicker {
    private const val TAG_PREF = "agendaTags"

    fun show(activity: Activity, io: Executor, initialSelected: () -> List<String>, onSelected: (List<String>) -> Unit) {
        val formTags = initialSelected().distinct()
        var pendingTags = formTags
        fun column() = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false
        }
        val content = column()
        fun text(value: String, size: Float = 13f, color: Int = R.color.on_surface_muted) = TextView(activity).apply {
            text = value; textSize = size; setTextColor(activity.getColor(color))
        }
        val summary = text("").also(content::addView)
        val search = EditText(activity).apply {
            Widgets.styleField(this); setSingleLine(true)
            hint = "搜索标签"; contentDescription = "搜索标签"
        }
        content.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 10) })
        content.addView(text("默认标签和使用中的标签不可删除").apply {
            setPadding(0, Glass.dp(activity, 8), 0, Glass.dp(activity, 4))
        })
        val groups = column().also(content::addView)
        var picker: Dialog? = null
        var adding: Dialog? = null
        var deleting: Dialog? = null
        var busy = false
        var loaded = false
        var tags = AgendaTags.library(emptyList(), emptyMap(), formTags)
        var usage = emptyMap<String, Int>()
        lateinit var render: () -> Unit

        fun reload() {
            io.execute {
                val result = runCatching {
                    val references = AgendaTags.usage(AppCore.agendaTasks.all())
                    val saved = AppCore.prefs.getString(TAG_PREF).split("|").filter { it.isNotBlank() }
                    val library = AgendaTags.library(saved, references, formTags)
                    // 从已有日程或备份中恢复的标签也纳入标签库，不依赖原先是否手动创建过。
                    val custom = library.filter { it !in AgendaTags.BUILT_IN }
                    if (custom != saved) AppCore.prefs.putString(TAG_PREF, custom.joinToString("|"))
                    library to references
                }
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed || picker?.isShowing != true) return@runOnUiThread
                    result.onSuccess { (library, references) -> tags = library; usage = references; loaded = true; render() }
                        .onFailure { Toast.makeText(activity, "标签读取失败，请重试", Toast.LENGTH_SHORT).show() }
                }
            }
        }

        fun toggle(tag: String) {
            if (busy) return
            pendingTags = if (tag in pendingTags) pendingTags.filterNot { it == tag } else pendingTags + tag
            render()
        }

        fun delete(tag: String) {
            if (!loaded || busy || deleting?.isShowing == true || !AgendaTags.canDelete(tag, usage, pendingTags, formTags)) return
            deleting = GlassDialog.show(activity, "删除标签？", message = "确认从标签库删除“$tag”？删除后需要重新创建。",
                positive = "删除标签", positiveColor = R.color.countdown_next, dismissOnOutside = false, onPositive = {
                    if (!busy) {
                        busy = true
                        val selection = pendingTags.toList()
                        io.execute {
                            val result = runCatching {
                                val references = AgendaTags.usage(AppCore.agendaTasks.all())
                                if (!AgendaTags.canDelete(tag, references, selection, formTags)) false
                                else {
                                    val saved = AppCore.prefs.getString(TAG_PREF).split("|").filter { it.isNotBlank() && it != tag }.distinct()
                                    AppCore.prefs.putString(TAG_PREF, saved.joinToString("|"))
                                    true
                                }
                            }
                            activity.runOnUiThread {
                                busy = false
                                if (picker?.isShowing == true) {
                                    if (result.getOrDefault(false)) { tags = tags.filterNot { it == tag }; render() }
                                    else { Toast.makeText(activity, "标签仍被使用或删除失败", Toast.LENGTH_SHORT).show(); reload() }
                                }
                            }
                        }
                    }
                })
        }

        fun heading(value: String) = groups.addView(text(value, 13f, R.color.on_surface).apply {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, Glass.dp(activity, 12), 0, Glass.dp(activity, 4))
        })

        fun customOption(tag: String, color: Int): View {
            val checked = tag in pendingTags
            val count = usage.getOrDefault(tag, 0)
            val status = when {
                count > 0 -> "$count 项日程使用"
                tag in formTags -> "当前日程使用"
                checked -> "本次已选"
                else -> "未使用"
            }
            return LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false
                val option = LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL; minimumHeight = Glass.dp(activity, 56)
                    background = activity.getDrawable(R.drawable.glass_row)
                    contentDescription = "${if (checked) "取消选择" else "选择"}标签 $tag，$status"
                    isSelected = checked; isFocusable = true
                    val info = column().apply {
                        setPadding(Glass.dp(activity, 10), Glass.dp(activity, 6), 0, Glass.dp(activity, 6))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        addView(AgendaBadge.create(activity, tag, color).apply {
                            textSize = 14f; maxWidth = (resources.displayMetrics.widthPixels * .5f).toInt()
                        })
                        addView(text(status, 12f).apply { setPadding(0, Glass.dp(activity, 4), 0, 0) })
                    }
                    addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(CheckBox(activity).apply {
                        Widgets.styleCheck(this); isChecked = checked; isClickable = false; isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(Glass.dp(activity, 48), Glass.dp(activity, 48)))
                    setOnClickListener { toggle(tag) }
                    AnchoredTouch.install(this)
                }
                addView(option, LinearLayout.LayoutParams(0, -2, 1f))
                if (loaded && AgendaTags.canDelete(tag, usage, pendingTags, formTags)) {
                    addView(ImageButton(activity).apply {
                        setImageResource(R.drawable.ic_tag_delete)
                        imageTintList = ColorStateList.valueOf(activity.getColor(R.color.on_surface_muted))
                        background = activity.getDrawable(R.drawable.glass_button)
                        setPadding(Glass.dp(activity, 14), Glass.dp(activity, 14), Glass.dp(activity, 14), Glass.dp(activity, 14))
                        contentDescription = "从标签库删除标签 $tag"
                        setOnClickListener { delete(tag) }
                        AnchoredTouch.install(this)
                    }, LinearLayout.LayoutParams(Glass.dp(activity, 48), Glass.dp(activity, 48)).apply {
                        marginStart = Glass.dp(activity, 8)
                    })
                }
            }
        }

        render = {
            summary.text = "已选 ${pendingTags.size} 个 · 点选标签切换选择"
            groups.removeAllViews()
            val query = search.text.toString().trim()
            val filtered = tags.filter { it.contains(query, ignoreCase = true) }
            val defaults = filtered.filter { it in AgendaTags.BUILT_IN }
            val custom = filtered.filter { it !in AgendaTags.BUILT_IN }
            val tones = AgendaBadge.colors(activity, tags)
            if (defaults.isNotEmpty()) {
                heading("默认标签 · ${defaults.size}")
                groups.addView(TagFlowLayout(activity).apply {
                    defaults.forEach { tag -> addView(AgendaTagChip(activity, tag, tones.getValue(tag), tag in pendingTags,
                        onSelect = { toggle(tag) }, textSizeSp = 14f)) }
                })
            }
            if (custom.isNotEmpty()) {
                heading("自定义标签 · ${custom.size}")
                custom.forEach { tag -> groups.addView(customOption(tag, tones.getValue(tag)),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 6) }) }
            }
            if (filtered.isEmpty()) groups.addView(text("没有找到标签", 14f).apply {
                setPadding(0, Glass.dp(activity, 16), 0, Glass.dp(activity, 16))
            })
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
            override fun afterTextChanged(s: Editable?) {}
        })

        fun createTag() {
            if (busy || adding?.isShowing == true) return
            val form = column()
            val input = EditText(activity).apply { Widgets.styleField(this); hint = "标签名称"; setSingleLine(true) }
            val error = text("", color = R.color.countdown_next).apply { visibility = View.GONE }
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
                                AppCore.prefs.putString(TAG_PREF, (saved + tag).filter { it !in AgendaTags.BUILT_IN }.distinct().joinToString("|"))
                            }
                            activity.runOnUiThread {
                                busy = false
                                result.onSuccess {
                                    pendingTags = (pendingTags + tag).distinct()
                                    adding?.let(GlassDialog::dismiss); adding = null
                                    search.setText("")
                                    reload()
                                }.onFailure { error.text = "标签保存失败，请重试"; error.visibility = View.VISIBLE }
                            }
                        }
                    }
                })
        }
        // 先选标签，只有主动点搜索框时才唤起输入法。
        content.isFocusableInTouchMode = true
        content.requestFocus()
        picker = GlassDialog.show(activity, "选择标签", content = content,
            neutral = "新建", neutralColor = R.color.accent, dismissOnNeutral = false, onNeutral = { createTag() },
            negative = "取消", positive = "完成", onPositive = { onSelected(pendingTags.toList()) },
            dismissOnOutside = false, dismissOnBack = false)
        render(); reload()
    }
}
