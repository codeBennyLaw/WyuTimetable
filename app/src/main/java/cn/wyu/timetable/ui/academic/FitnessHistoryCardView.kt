package cn.wyu.timetable.ui.academic

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.data.FitnessHistoryPeriod
import cn.wyu.timetable.data.FitnessHistoryEntry
import cn.wyu.timetable.data.FitnessProjectHistory
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.setAppTextSize

/** 项目标题留在原处，展开后沿时间纵向阅读全部成绩，不把历史铺成无限宽表。 */
internal class FitnessHistoryCardView(context: Context) : LinearLayout(context) {
    private class Entry(val reveal: AcademicRevealFrame, val period: DataValueText,
        val value: DataValueText, val details: DataValueText, val detailFrame: AcademicRevealFrame)
    private val palette = ThemePalette(context)
    private val fill = GradientDrawable().apply { cornerRadius = dp(16).toFloat() }
    private val title = text(16).apply { setTypeface(typeface, Typeface.BOLD) }
    private val arrow = ImageView(context).apply {
        setImageResource(R.drawable.glass_chevron)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val history = LinearLayout(context).apply { orientation = VERTICAL }
    private val body = AcademicRevealFrame(context).apply { addView(history, LayoutParams(-1, -2)) }
    private val entries = linkedMapOf<FitnessHistoryPeriod, Entry>()
    private val header: LinearLayout
    private var expanded = false
    var onToggle: ((String) -> Unit)? = null
    var boundContent: FitnessProjectHistory? = null
        private set

    init {
        orientation = VERTICAL; background = fill
        setPadding(dp(13), dp(10), dp(13), dp(8))
        header = LinearLayout(context).apply {
            gravity = Gravity.CENTER; minimumHeight = dp(48); isFocusable = true
            setBackgroundResource(R.drawable.information_row)
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LayoutParams(-2, -2, 1f))
                addView(arrow, LayoutParams(dp(20), dp(20)).apply { marginStart = dp(6) })
            }, LayoutParams(-2, -2))
            setOnClickListener { boundContent?.let { onToggle?.invoke(it.key) } }
        }
        addView(header, LayoutParams(-1, -2))
        addView(body, LayoutParams(-1, -2))
        body.onRevealChanged = {
            // 箭头与历史内容共用进度，反向点击和页面离开时都同步收尾。
            arrow.rotation = 180f * body.revealFraction
            val spacing = (dp(8) * body.revealFraction).toInt()
            val params = body.layoutParams as LayoutParams
            if (params.topMargin != spacing) { params.topMargin = spacing; body.layoutParams = params }
        }
    }

    fun bind(content: FitnessProjectHistory, open: Boolean, t: Float, from: Boolean, to: Boolean) {
        if (boundContent == content && expanded == open) { retheme(t, from, to); return }
        val previous = boundContent.takeIf { it?.key == content.key }
        val animate = previous != null && isShown
        if (previous == null) {
            entries.clear(); history.removeAllViews()
        }
        boundContent = content
        title.show(content.name, previous?.name)
        val oldEntries = previous?.entries?.associateBy { it.period }.orEmpty()
        content.entries.asReversed().forEachIndexed { index, item ->
            val cell = entries.getOrPut(item.period) { createEntry().also { history.addView(it.reveal, LayoutParams(-1, -2)) } }
            if (history.indexOfChild(cell.reveal) != index) {
                history.removeView(cell.reveal); history.addView(cell.reveal, index)
            }
            val before = oldEntries[item.period]
            cell.period.show(periodLabel(item), before?.let(::periodLabel))
            cell.value.show(FitnessValueText.format(item.result?.value ?: "—"),
                before?.result?.value?.let(FitnessValueText::format))
            cell.details.show(item.result?.details.orEmpty(), before?.result?.details)
            cell.detailFrame.reveal(!item.result?.details.isNullOrBlank(), animate && open && before != null)
            cell.reveal.reveal(true, animate && open && before == null)
        }
        val remaining = content.entries.mapTo(hashSetOf()) { it.period }
        entries.filterKeys { it !in remaining }.forEach { (period, cell) ->
            cell.reveal.onRevealChanged = {
                if (cell.reveal.revealFraction == 0f) {
                    cell.reveal.onRevealChanged = null
                    entries.remove(period); history.removeView(cell.reveal)
                }
            }
            cell.reveal.reveal(false, animate && open)
        }
        setExpanded(open, animate)
        retheme(t, from, to)
    }

    fun setExpanded(value: Boolean, animate: Boolean) {
        expanded = value
        body.reveal(value, animate)
        ViewCompat.setStateDescription(header, if (value) "已展开历史" else "已收起历史")
        header.contentDescription = "${boundContent?.name.orEmpty()}，${if (value) "收起历史" else "展开全部历史"}"
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        val text = palette.color(R.color.on_surface, t, from, to)
        val muted = palette.color(R.color.on_surface_muted, t, from, to)
        title.setTextColor(text)
        arrow.imageTintList = android.content.res.ColorStateList.valueOf(palette.color(R.color.accent, t, from, to))
        entries.values.forEach { it.period.setTextColor(muted); it.value.setTextColor(text); it.details.setTextColor(muted) }
        fill.setColor(palette.color(R.color.surface, t, from, to))
        fill.setStroke(dp(1), palette.color(R.color.card_outline, t, from, to))
    }

    private fun createEntry(): Entry {
        val period = text(12)
        val value = text(16).apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD) }
        val details = text(11).apply { gravity = Gravity.END }
        val detailFrame = AcademicRevealFrame(context).apply { addView(details, LayoutParams(-1, -2)) }
        val result = LinearLayout(context).apply { orientation = VERTICAL; addView(value); addView(detailFrame) }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(48); setPadding(0, dp(6), 0, dp(6))
            addView(period, LayoutParams(0, -2, 1f))
            addView(result, LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
        }
        return Entry(AcademicRevealFrame(context).apply { addView(row, LayoutParams(-1, -2)) }, period, value, details, detailFrame)
    }

    private fun periodLabel(entry: FitnessHistoryEntry): String = listOf(entry.period.title, entry.period.date,
        "第${entry.period.occurrence}次".takeIf { entry.period.occurrence > 1 }.orEmpty()).filter(String::isNotBlank).joinToString("\n")
    private fun text(size: Int) = DataValueText(context).apply { setAppTextSize(size.toFloat()); includeFontPadding = false }
    private fun dp(value: Int) = Glass.dp(context, value)
}
