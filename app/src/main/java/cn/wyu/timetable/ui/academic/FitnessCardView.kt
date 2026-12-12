package cn.wyu.timetable.ui.academic

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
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
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.setAppTextSize

/** 总成绩与评级上下对应，室内、室外项目分组排成双列，滚动复用槽位。 */
internal class FitnessCardView(context: Context) : LinearLayout(context) {
    private data class Slot(val root: LinearLayout, val name: TextView, val value: DataValueText, val details: DataValueText, val fill: GradientDrawable)
    private val palette = ThemePalette(context)
    private val fill = GradientDrawable().apply { cornerRadius = dp(16).toFloat() }
    private val title = label(16, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
    private val grade = valueLabel(12, R.color.on_surface_muted).apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD) }
    private val total = valueLabel(24, R.color.accent).apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD) }
    private val caption = label(12, R.color.on_surface_muted).apply { gravity = Gravity.END }
    private val basicTitle = label(13, R.color.accent).apply { text = "室内项目"; setTypeface(typeface, Typeface.BOLD) }
    private val projectTitle = label(13, R.color.accent).apply { text = "室外项目"; setTypeface(typeface, Typeface.BOLD) }
    private val basics = Metrics()
    private val projects = Metrics()
    private val notes = label(12, R.color.on_surface_muted)
    var boundContent: FitnessCardContent? = null
        private set
    private var resultTone = R.color.accent

    init {
        orientation = VERTICAL; background = fill
        setPadding(dp(13), dp(10), dp(13), dp(9))
        val result = LinearLayout(context).apply {
            orientation = VERTICAL; addView(total); addView(caption, LayoutParams(-1, -2).apply { topMargin = dp(1) })
            addView(grade, LayoutParams(-1, -2).apply { topMargin = dp(1) })
        }
        addView(AcademicCardHeader(context, title, title, result), LayoutParams(-1, -2))
        addView(basicTitle, LayoutParams(-1, -2).apply { topMargin = dp(7) }); addView(basics, LayoutParams(-1, -2))
        addView(projectTitle, LayoutParams(-1, -2).apply { topMargin = dp(7) }); addView(projects, LayoutParams(-1, -2))
        addView(notes, LayoutParams(-1, -2).apply { topMargin = dp(7) })
    }

    fun bind(data: FitnessCardContent, t: Float, from: Boolean, to: Boolean,
        before: FitnessCardContent? = null) {
        if (boundContent == data) { retheme(t, from, to); return }
        boundContent = data
        resultTone = AcademicCardColors.fitness(data.total, data.grade)
        title.text = data.title
        total.show(data.total, before?.total)
        caption.text = data.totalCaption
        grade.show(data.grade, before?.grade)
        grade.visibility = if (data.grade.isBlank()) GONE else VISIBLE
        basicTitle.visibility = if (data.indoor.isEmpty()) GONE else VISIBLE
        projectTitle.visibility = if (data.outdoor.isEmpty()) GONE else VISIBLE
        notes.text = data.notes; notes.visibility = if (data.notes.isBlank()) GONE else VISIBLE
        basics.bind(data.indoor, before?.indoor); projects.bind(data.outdoor, before?.outdoor)
        contentDescription = listOf(data.title, "${data.totalCaption} ${data.total}", data.grade,
            (data.indoor + data.outdoor).joinToString("，") { "${it.name} ${it.value} ${it.details}" }, data.notes).filter { it.isNotBlank() }.joinToString("，")
        retheme(t, from, to)
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        if (boundContent == null) return
        val text = palette.color(R.color.on_surface, t, from, to)
        val muted = palette.color(R.color.on_surface_muted, t, from, to)
        val accent = palette.color(R.color.accent, t, from, to)
        val inset = palette.color(R.color.academic_inset, t, from, to)
        val tone = palette.color(resultTone, t, from, to)
        title.setTextColor(text)
        total.setTextColor(tone); grade.setTextColor(tone)
        caption.setTextColor(muted); notes.setTextColor(muted)
        basicTitle.setTextColor(accent); projectTitle.setTextColor(accent)
        fill.setColor(palette.color(R.color.surface, t, from, to))
        fill.setStroke(dp(1), palette.color(R.color.card_outline, t, from, to))
        basics.retheme(text, muted, inset, t, from, to)
        projects.retheme(text, muted, inset, t, from, to)
    }

    private inner class Metrics : ViewGroup(context) {
        private val slots = mutableListOf<Slot>()
        private var columns = 2
        fun bind(values: List<FitnessMetric>, previous: List<FitnessMetric>?) {
            val old = previous?.groupBy { it.name }.orEmpty()
            while (slots.size < values.size) {
                val name = label(12, R.color.on_surface_muted)
                val value = valueLabel(17, R.color.on_surface).apply { setTypeface(typeface, Typeface.BOLD) }
                val detail = valueLabel(12, R.color.on_surface_muted).apply { setLineSpacing(dp(2).toFloat(), 1f) }
                val inset = GradientDrawable().apply { cornerRadius = dp(12).toFloat() }
                val cell = LinearLayout(context).apply {
                    orientation = VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)); background = inset
                    addView(name); addView(value, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                    addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                }
                slots += Slot(cell, name, value, detail, inset)
                addView(cell, ViewGroup.LayoutParams(-1, -2))
            }
            slots.forEachIndexed { index, slot ->
                val item = values.getOrNull(index)
                slot.root.visibility = if (item == null) GONE else VISIBLE
                val before = old[item?.name]?.singleOrNull()
                slot.name.text = item?.name.orEmpty()
                slot.value.show(durationText(item?.value.orEmpty()), before?.value?.let(::durationText))
                slot.details.show(item?.details.orEmpty(), before?.details)
                slot.details.visibility = if (item?.details.isNullOrBlank()) GONE else VISIBLE
                slot.details.tag = item?.details?.takeIf { "等级" in it }
                    ?.let { AcademicCardColors.fitness("", it.substringAfter("等级")) } ?: R.color.on_surface_muted
            }
        }

        fun retheme(text: Int, muted: Int, inset: Int, t: Float, from: Boolean, to: Boolean) {
            for (slot in slots) {
                if (slot.root.visibility == GONE) continue
                slot.name.setTextColor(muted)
                slot.value.setTextColor(text)
                val detailTone = slot.details.tag as Int
                slot.details.setTextColor(if (detailTone == R.color.on_surface_muted) muted else palette.color(detailTone, t, from, to))
                slot.fill.setColor(inset)
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            columns = if (width < dp(260) || resources.configuration.fontScale > 1.2f) 1 else 2
            val cellWidth = (width - dp(5) * (columns - 1)) / columns
            val visible = slots.filter { it.root.visibility != GONE }
            var height = 0
            visible.chunked(columns).forEach { row ->
                row.forEach { it.root.measure(MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)) }
                height += row.maxOf { it.root.measuredHeight } + dp(5)
            }
            setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            var y = dp(5)
            slots.filter { it.root.visibility != GONE }.chunked(columns).forEach { row ->
                val height = row.maxOf { it.root.measuredHeight }
                row.forEachIndexed { index, slot ->
                    val x = index * (slot.root.measuredWidth + dp(5))
                    slot.root.layout(x, y, x + slot.root.measuredWidth, y + height)
                }
                y += height + dp(5)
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
    private fun valueLabel(size: Int, color: Int) = DataValueText(context).apply {
        setAppTextSize(size.toFloat()); tag = color; setTextColor(context.getColor(color)); includeFontPadding = false
    }
    private fun label(size: Int, color: Int) = TextView(context).apply { setAppTextSize(size.toFloat()); tag = color; setTextColor(context.getColor(color)); includeFontPadding = false }
    private fun dp(value: Int) = Glass.dp(context, value)
}
