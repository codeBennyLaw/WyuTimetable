package cn.wyu.timetable.ui.academic

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.data.FitnessComparisonContent
import cn.wyu.timetable.data.FitnessMetric
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.setAppTextSize

/** 固定左侧项目，右侧各次测试共同横向滚动；同一项目整行按最高单元格对齐。 */
internal class FitnessComparisonView(context: Context) : ViewGroup(context) {
    private data class Row(val name: String, val section: Boolean, val values: List<FitnessMetric?>)
    private class Cell(val root: LinearLayout, val value: DataValueText, val details: DataValueText,
        val fill: GradientDrawable)
    private val palette = ThemePalette(context)
    private val left = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val table = LinearLayout(context)
    private val scroll = object : HorizontalScrollView(context) {
        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            onPositionChanged?.invoke(l)
        }
    }.apply {
        isHorizontalScrollBarEnabled = true
        isFillViewport = true
        addView(table, LayoutParams(-2, -2))
    }
    private val cells = mutableListOf<List<Cell>>()
    private val columns = mutableListOf<LinearLayout>()
    private var rows = emptyList<Row>()
    private var fixedWidth = 0
    private var pendingScroll: Int? = null
    var onPositionChanged: ((Int) -> Unit)? = null
    var boundContent: FitnessComparisonContent? = null
        private set

    init {
        addView(left, LayoutParams(-2, -2)); addView(scroll, LayoutParams(-1, -2))
    }

    fun restoreScroll(position: Int) { pendingScroll = position; requestLayout() }

    fun bind(content: FitnessComparisonContent, t: Float, from: Boolean, to: Boolean) {
        val previous = boundContent
        if (previous == content) { retheme(t, from, to); return }
        val nextRows = buildList {
            add(Row("项目", false, content.columns.map { column -> FitnessMetric("", column.title,
                listOf(column.date, "第${column.occurrence}次".takeIf { column.occurrence > 1 }.orEmpty())
                    .filter(String::isNotBlank).joinToString(" · ")) }))
            content.groups.forEach { group ->
                add(Row(group.title, true, List(content.columns.size) { null }))
                group.rows.forEach { add(Row(it.name, false, it.results)) }
            }
        }
        val rebuild = previous?.columns != content.columns || rows.map { it.name to it.section } != nextRows.map { it.name to it.section }
        if (rebuild) {
            cells.clear(); columns.clear(); left.removeAllViews(); table.removeAllViews()
            repeat(content.columns.size) {
                columns += LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also {
                    table.addView(it, LinearLayout.LayoutParams(-2, -2))
                }
            }
            nextRows.forEachIndexed { rowIndex, row ->
                cells += List(content.columns.size + 1) { columnIndex ->
                    cell(rowIndex == 0 || row.section, columnIndex == 0).also { cell ->
                        (if (columnIndex == 0) left else columns[columnIndex - 1])
                            .addView(cell.root, LinearLayout.LayoutParams(-1, -2))
                    }
                }
            }
        }
        boundContent = content
        nextRows.forEachIndexed { rowIndex, row ->
            cells[rowIndex].forEachIndexed { columnIndex, cell ->
                val metric = row.values.getOrNull(columnIndex - 1)
                val old = rows.getOrNull(rowIndex)?.values?.getOrNull(columnIndex - 1).takeUnless { rebuild }
                val value = if (columnIndex == 0) row.name else if (row.section) "" else metric?.value ?: "—"
                cell.value.visibility = if (value.isEmpty()) GONE else VISIBLE
                cell.value.show(FitnessValueText.format(value), old?.value?.let(FitnessValueText::format))
                val details = if (columnIndex == 0) "" else metric?.details.orEmpty()
                cell.details.visibility = if (details.isBlank()) GONE else VISIBLE
                cell.details.show(details, old?.details)
                cell.root.contentDescription = if (columnIndex == 0) row.name else
                    listOf(content.columns[columnIndex - 1].title, row.name, value, details).filter(String::isNotBlank).joinToString("，")
            }
        }
        rows = nextRows
        retheme(t, from, to)
        requestLayout()
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        val text = palette.color(R.color.on_surface, t, from, to)
        val muted = palette.color(R.color.on_surface_muted, t, from, to)
        val accent = palette.color(R.color.accent, t, from, to)
        val base = palette.color(R.color.surface, t, from, to)
        val inset = palette.color(R.color.academic_inset, t, from, to)
        cells.forEachIndexed { rowIndex, row ->
            val section = rows.getOrNull(rowIndex)?.section == true
            row.forEachIndexed { columnIndex, cell ->
                cell.value.setTextColor(when { section -> accent; columnIndex == 0 -> muted; else -> text })
                cell.details.setTextColor(muted)
                cell.fill.setColor(if (section || rowIndex == 0 || rowIndex % 2 == 0) inset else base)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        fixedWidth = minOf((dp(88) * resources.configuration.fontScale).toInt(), width / 3)
        val viewport = (width - fixedWidth).coerceAtLeast(0)
        val columnWidth = maxOf((dp(108) * resources.configuration.fontScale).toInt(), viewport / maxOf(1, columns.size))
        columns.forEach { column ->
            if (column.layoutParams.width != columnWidth) column.layoutParams.width = columnWidth
        }
        cells.forEachIndexed { rowIndex, row ->
            var height = dp(if (rows[rowIndex].section) 28 else 46)
            row.forEachIndexed { index, cell ->
                cell.root.measure(MeasureSpec.makeMeasureSpec(if (index == 0) fixedWidth else columnWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                height = maxOf(height, cell.root.measuredHeight)
            }
            row.forEach { it.root.layoutParams.height = height }
        }
        val wrap = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        left.measure(MeasureSpec.makeMeasureSpec(fixedWidth, MeasureSpec.EXACTLY), wrap)
        scroll.measure(MeasureSpec.makeMeasureSpec(viewport, MeasureSpec.EXACTLY), wrap)
        setMeasuredDimension(width, resolveSize(maxOf(left.measuredHeight, scroll.measuredHeight), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        left.layout(0, 0, fixedWidth, left.measuredHeight)
        scroll.layout(fixedWidth, 0, width, scroll.measuredHeight)
        pendingScroll?.let { scroll.scrollTo(it, 0); pendingScroll = null }
    }

    private fun cell(heading: Boolean, label: Boolean): Cell {
        val value = DataValueText(context).apply {
            setAppTextSize(if (label || heading) 12f else 16f)
            includeFontPadding = false
            if (!label || heading) setTypeface(typeface, Typeface.BOLD)
        }
        val details = DataValueText(context).apply { setAppTextSize(11f); includeFontPadding = false }
        val fill = GradientDrawable()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(7)); background = fill
            addView(value, LinearLayout.LayoutParams(-1, -2))
            addView(details, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            ViewCompat.setAccessibilityHeading(this, heading)
        }
        return Cell(root, value, details, fill)
    }

    private fun dp(value: Int) = Glass.dp(context, value)
}
