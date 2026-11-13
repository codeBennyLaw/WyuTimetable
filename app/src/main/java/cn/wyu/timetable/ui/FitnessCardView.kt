package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.R
import cn.wyu.timetable.data.FitnessCardContent
import cn.wyu.timetable.data.FitnessMetric

/** 总成绩与评级上下对应，室内、室外项目分组排成双列，滚动复用槽位。 */
internal class FitnessCardView(context: Context) : LinearLayout(context) {
    private data class Slot(val root: LinearLayout, val name: TextView, val value: TextView, val details: TextView, val fill: GradientDrawable)
    private val palette = ThemePalette(context)
    private val fill = GradientDrawable().apply { cornerRadius = dp(20).toFloat() }
    private val title = label(18, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
    private val grade = label(12, R.color.on_surface_muted).apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD) }
    private val total = label(30, R.color.accent).apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD) }
    private val caption = label(12, R.color.on_surface_muted).apply { gravity = Gravity.END }
    private val basicTitle = label(13, R.color.accent).apply { text = "室内项目"; setTypeface(typeface, Typeface.BOLD) }
    private val projectTitle = label(13, R.color.accent).apply { text = "室外项目"; setTypeface(typeface, Typeface.BOLD) }
    private val basics = Metrics()
    private val projects = Metrics()
    private val notes = label(12, R.color.on_surface_muted)

    init {
        orientation = VERTICAL; background = fill
        setPadding(dp(18), dp(18), dp(18), dp(16))
        val result = LinearLayout(context).apply {
            orientation = VERTICAL; addView(total); addView(caption, LayoutParams(-1, -2).apply { topMargin = dp(3) })
            addView(grade, LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        addView(AcademicCardHeader(context, title, title, result), LayoutParams(-1, -2))
        addView(basicTitle, LayoutParams(-1, -2).apply { topMargin = dp(16) }); addView(basics, LayoutParams(-1, -2))
        addView(projectTitle, LayoutParams(-1, -2).apply { topMargin = dp(16) }); addView(projects, LayoutParams(-1, -2))
        addView(notes, LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    fun bind(data: FitnessCardContent, t: Float, from: Boolean, to: Boolean) {
        title.text = data.title; total.text = data.total; caption.text = data.totalCaption
        grade.text = data.grade; grade.visibility = if (data.grade.isBlank()) GONE else VISIBLE
        basicTitle.visibility = if (data.indoor.isEmpty()) GONE else VISIBLE
        projectTitle.visibility = if (data.outdoor.isEmpty()) GONE else VISIBLE
        notes.text = data.notes; notes.visibility = if (data.notes.isBlank()) GONE else VISIBLE
        fill.setColor(palette.color(R.color.surface, t, from, to)); fill.setStroke(dp(1), palette.color(R.color.grid_line, t, from, to))
        listOf(title, total, caption, grade, basicTitle, projectTitle, notes).forEach { it.setTextColor(palette.color(it.tag as Int, t, from, to)) }
        val tone = palette.color(AcademicCardColors.fitness(data.total, data.grade), t, from, to)
        total.setTextColor(tone); grade.setTextColor(tone)
        basics.bind(data.indoor, t, from, to); projects.bind(data.outdoor, t, from, to)
        contentDescription = listOf(data.title, "${data.totalCaption} ${data.total}", data.grade,
            (data.indoor + data.outdoor).joinToString("，") { "${it.name} ${it.value} ${it.details}" }, data.notes).filter { it.isNotBlank() }.joinToString("，")
    }

    private inner class Metrics : ViewGroup(context) {
        private val slots = mutableListOf<Slot>()
        private var columns = 2
        fun bind(values: List<FitnessMetric>, t: Float, from: Boolean, to: Boolean) {
            while (slots.size < values.size) {
                val name = label(12, R.color.on_surface_muted)
                val value = label(20, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
                val detail = label(12, R.color.on_surface_muted).apply { setLineSpacing(dp(2).toFloat(), 1f) }
                val inset = GradientDrawable().apply { cornerRadius = dp(12).toFloat() }
                val cell = LinearLayout(context).apply {
                    orientation = VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)); background = inset
                    addView(name); addView(value, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                    addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
                }
                slots += Slot(cell, name, value, detail, inset)
                addView(cell, ViewGroup.LayoutParams(-1, -2))
            }
            slots.forEachIndexed { index, slot ->
                val item = values.getOrNull(index)
                slot.root.visibility = if (item == null) GONE else VISIBLE
                slot.name.text = item?.name.orEmpty(); slot.value.text = durationText(item?.value.orEmpty()); slot.details.text = item?.details.orEmpty()
                slot.details.visibility = if (item?.details.isNullOrBlank()) GONE else VISIBLE
                listOf(slot.name, slot.value, slot.details).forEach { it.setTextColor(palette.color(it.tag as Int, t, from, to)) }
                slot.fill.setColor(palette.color(R.color.academic_inset, t, from, to))
                if (item?.details?.contains("等级") == true) slot.details.setTextColor(palette.color(
                    AcademicCardColors.fitness("", item.details.substringAfter("等级")), t, from, to))
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            columns = if (width < dp(260) || resources.configuration.fontScale > 1.2f) 1 else 2
            val cellWidth = (width - dp(8) * (columns - 1)) / columns
            val visible = slots.filter { it.root.visibility != GONE }
            var height = 0
            visible.chunked(columns).forEach { row ->
                row.forEach { it.root.measure(MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
                height += row.maxOf { it.root.measuredHeight } + dp(8)
            }
            setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            var y = dp(8)
            slots.filter { it.root.visibility != GONE }.chunked(columns).forEach { row ->
                val height = row.maxOf { it.root.measuredHeight }
                row.forEachIndexed { index, slot ->
                    val x = index * (slot.root.measuredWidth + dp(8))
                    slot.root.layout(x, y, x + slot.root.measuredWidth, y + height)
                }
                y += height + dp(8)
            }
        }
    }

    private fun durationText(value: String): CharSequence {
        if (!DURATION.matches(value)) return value
        return SpannableString(value).apply {
            setSpan(DurationSpan(value.dropLast(1)), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** 按秒符号的可见轮廓衔接数字，避开部分系统字体为该字符预留的宽左边距。 */
    private class DurationSpan(private val number: String) : ReplacementSpan() {
        private val symbol = "″"
        private val bounds = Rect()
        override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            paint.getTextBounds(symbol, 0, symbol.length, bounds)
            if (fm != null) {
                paint.getFontMetricsInt(fm)
                fm.top = minOf(fm.top, bounds.top); fm.ascent = minOf(fm.ascent, bounds.top)
                fm.bottom = maxOf(fm.bottom, bounds.bottom); fm.descent = maxOf(fm.descent, bounds.bottom)
            }
            return kotlin.math.ceil(paint.measureText(number) + paint.textSize * .035f + bounds.width()).toInt()
        }
        override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
            top: Int, y: Int, bottom: Int, paint: Paint) {
            paint.getTextBounds(symbol, 0, symbol.length, bounds)
            canvas.drawText(number, x, y.toFloat(), paint)
            canvas.drawText(symbol, x + paint.measureText(number) + paint.textSize * .035f - bounds.left, y.toFloat(), paint)
        }
    }
    private companion object { val DURATION = Regex("\\d{2,}'\\d{2}(?:\\.\\d+)?″") }
    private fun label(size: Int, color: Int) = TextView(context).apply { textSize = size.toFloat(); tag = color; setTextColor(context.getColor(color)); includeFontPadding = false }
    private fun dp(value: Int) = Glass.dp(context, value)
}
