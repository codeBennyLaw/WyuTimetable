package cn.wyu.timetable.ui.agenda

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.text.Editable
import android.text.TextWatcher
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.data.AgendaTags
import cn.wyu.timetable.ui.AgendaBadge
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.MotionTiming
import cn.wyu.timetable.ui.dialog.GlassDialog
import cn.wyu.timetable.ui.WrappingRow
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize
import cn.wyu.timetable.ui.feedback.localWriteFailure
import cn.wyu.timetable.ui.academic.DataValueText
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
        val content = column().apply {
            // 筛选结果变少时宽度也保持不变。
            minimumWidth = (activity.resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(activity, 40)
        }
        fun text(value: String, size: Float = 13f, color: Int = R.color.on_surface_muted) = TextView(activity).apply {
            text = value; setAppTextSize(size); setTextColor(activity.getColor(color))
        }
        val summary = DataValueText(activity).apply {
            setAppTextSize(13f)
            setTextColor(activity.getColor(R.color.on_surface_muted))
        }.also(content::addView)
        val search = EditText(activity).apply {
            Widgets.styleField(this); setSingleLine(true)
            hint = "搜索标签"; contentDescription = "搜索标签"
        }
        content.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 10) })
        content.addView(text("课程标签用于课程，考试状态用于考试。长按删除自建标签。").apply {
            setPadding(0, Glass.dp(activity, 8), 0, Glass.dp(activity, 4))
        })
        val selectionError = text("", color = R.color.countdown_next).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }.also(content::addView)
        val groups = column().also(content::addView)
        fun headingView() = DataValueText(activity).apply {
            setAppTextSize(13f)
            setTextColor(activity.getColor(R.color.on_surface))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, Glass.dp(activity, 12), 0, Glass.dp(activity, 4))
        }
        val defaultHeading = headingView()
        val defaultRow = WrappingRow(activity)
        val customHeading = headingView()
        val customRow = WrappingRow(activity)
        val emptyLabel = text("没有找到标签", 14f).apply {
            visibility = View.GONE
            setPadding(0, Glass.dp(activity, 16), 0, Glass.dp(activity, 16))
        }
        groups.addView(defaultHeading)
        groups.addView(defaultRow)
        groups.addView(customHeading)
        groups.addView(customRow)
        groups.addView(emptyLabel)
        var picker: Dialog? = null
        var adding: Dialog? = null
        var deleting: Dialog? = null
        var busy = false
        var loaded = false
        var tags = AgendaTags.library(emptyList(), emptyMap(), formTags)
        var usage = emptyMap<String, Int>()
        var renderedTags: List<String>? = null
        val chips = mutableMapOf<String, AgendaTagChip>()
        val chipViews = mutableMapOf<String, AgendaTagChip>()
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
                        .onFailure { Toast.makeText(activity, "标签读取失败", Toast.LENGTH_SHORT).show() }
                }
            }
        }

        fun toggle(tag: String) {
            if (busy) return
            pendingTags = AgendaTags.toggle(pendingTags, tag)
            render()
        }

        fun delete(tag: String) {
            if (!loaded || busy || deleting?.isShowing == true) return
            if (!AgendaTags.canDelete(tag, usage, pendingTags, formTags)) {
                val reason = when {
                    usage.getOrDefault(tag, 0) > 0 -> "仍有 ${usage.getValue(tag)} 项日程使用，请先移除。"
                    tag in formTags -> "当前日程在用，请先移除并保存。"
                    else -> "请先取消选择「$tag」。"
                }
                deleting = GlassDialog.show(activity, "删除标签？", message = reason,
                    positive = "知道了", negative = null)
                return
            }
            deleting = GlassDialog.show(activity, "删除标签？", message = "删除“$tag”？删除后需重新创建。",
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
                                    else {
                                        val failure = result.exceptionOrNull()
                                        val message = if (failure == null) "标签仍在使用"
                                            else localWriteFailure(failure, "标签删除失败")
                                        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
                                        reload()
                                    }
                                }
                            }
                        }
                    }
                })
        }

        fun syncChips(row: WrappingRow, desired: List<AgendaTagChip>) {
            val retained = desired.toSet()
            for (index in row.childCount - 1 downTo 0) {
                if (row.getChildAt(index) !in retained) row.removeViewAt(index)
            }
            desired.forEachIndexed { index, chip ->
                if (row.getChildAt(index) !== chip) {
                    (chip.parent as? ViewGroup)?.removeView(chip)
                    row.addView(chip, index)
                }
            }
        }

        render = {
            val nextSummary = "已选 ${pendingTags.size} 个 · 点击切换"
            if (summary.text.toString() != nextSummary) {
                summary.show(nextSummary, summary.text.takeIf { summary.isShown && it.isNotEmpty() },
                    duration = AppCore.prefs.animationDurationMillis.toLong())
            }
            val conflict = AgendaTags.validationError(pendingTags)
            updateInlineFeedback(content, selectionError, conflict.orEmpty())
            val query = search.text.toString().trim()
            val filtered = tags.filter { it.contains(query, ignoreCase = true) }
            val defaults = filtered.filter { it in AgendaTags.BUILT_IN }
            val custom = filtered.filter { it !in AgendaTags.BUILT_IN }
            // 切换选择仅更新现有胶囊，保留动画、焦点和滚动位置。
            if (renderedTags != filtered) {
                val animate = renderedTags != null && groups.isLaidOut && groups.isShown &&
                    ValueAnimator.areAnimatorsEnabled()
                if (animate) {
                    TransitionManager.beginDelayedTransition(groups, TransitionSet()
                        .addTransition(ChangeBounds())
                        .addTransition(Fade())
                        .setDuration(MotionTiming.duration(180)))
                }
                renderedTags = filtered
                chips.clear()
                val tones = AgendaBadge.colors(activity, tags)
                fun updateGroup(title: String, labels: List<String>, customGroup: Boolean,
                    heading: DataValueText, row: WrappingRow) {
                    heading.visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
                    row.visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
                    if (labels.isNotEmpty()) heading.show("$title · ${labels.size}",
                        heading.text.takeIf { animate && heading.isShown && it.isNotEmpty() })
                    val desired = labels.map { tag ->
                        val chip = chipViews.getOrPut(tag) {
                            AgendaTagChip(activity, tag, tones.getValue(tag), tag in pendingTags,
                                onSelect = { toggle(tag) }, textSizeSp = 14f,
                                unavailableReason = AgendaTags.unavailableReason(tag, pendingTags),
                                onLongPress = if (customGroup) ({ delete(tag) }) else null)
                        }
                        chips[tag] = chip
                        chip
                    }
                    syncChips(row, desired)
                }
                updateGroup("默认标签", defaults, false, defaultHeading, defaultRow)
                updateGroup("自建标签", custom, true, customHeading, customRow)
                emptyLabel.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            }
            chips.forEach { (tag, chip) ->
                chip.updateState(tag in pendingTags, AgendaTags.unavailableReason(tag, pendingTags))
                if (tag !in AgendaTags.BUILT_IN) {
                    val count = usage.getOrDefault(tag, 0)
                    val status = when {
                        count > 0 -> "$count 项日程使用"
                        tag in formTags -> "当前日程使用"
                        else -> "长按删除标签"
                    }
                    chip.contentDescription = "${chip.contentDescription}，$status"
                }
            }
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
            val error = TextView(activity).apply {
                setAppTextSize(13f)
                setTextColor(activity.getColor(R.color.countdown_next))
                visibility = View.GONE
            }
            form.addView(input); form.addView(error)
            adding = GlassDialog.show(activity, "新增标签", content = form, positive = "添加",
                dismissOnOutside = false, dismissOnPositive = false, onPositive = {
                    val tag = input.text.toString().trim()
                    if (tag.isBlank() || '|' in tag) {
                        updateInlineFeedback(form, error,
                            if (tag.isBlank()) "请输入标签名" else "标签不能含 |")
                    } else if (AgendaTags.unavailableReason(tag, pendingTags) != null) {
                        updateInlineFeedback(form, error, AgendaTags.unavailableReason(tag, pendingTags).orEmpty())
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
                                    if (tag !in pendingTags) pendingTags = AgendaTags.toggle(pendingTags, tag)
                                    adding?.let(GlassDialog::dismiss); adding = null
                                    search.setText("")
                                    reload()
                                }.onFailure {
                                    updateInlineFeedback(form, error, localWriteFailure(it, "标签保存失败"))
                                }
                            }
                        }
                    }
                })
        }
        // 先选标签，只有主动点搜索框时才唤起输入法。
        // 焦点放在首行，避免小屏收紧视口时系统把整段长正文滚到顶部留白之外。
        render()
        summary.isFocusableInTouchMode = true
        summary.requestFocus()
        picker = GlassDialog.show(activity, "选择标签", content = content,
            neutral = "新建", neutralColor = R.color.accent, dismissOnNeutral = false, onNeutral = { createTag() },
            negative = "取消", positive = "完成", dismissOnPositive = false, onPositive = {
                if (AgendaTags.validationError(pendingTags) == null) {
                    picker?.let(GlassDialog::dismiss)
                    onSelected(pendingTags.toList())
                } else {
                    render()
                    selectionError.requestRectangleOnScreen(android.graphics.Rect(0, 0,
                        selectionError.width, selectionError.height))
                }
            },
            dismissOnOutside = false, maxHeightRatio = .56f, fixedHeight = true)
        reload()
    }
}
