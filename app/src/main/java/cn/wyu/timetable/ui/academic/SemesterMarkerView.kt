package cn.wyu.timetable.ui.academic

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.WrappingRow
import cn.wyu.timetable.ui.setAppTextSize

internal data class SemesterMarker(val code: String, val label: String, val inferred: Boolean = false) {
    val description: String get() = (if (inferred) "申报学期：" else "学期：") + label
}

/** 学年与学期分段阅读；大字号下自然换行，颜色之外仍有完整文字区分。 */
internal class SemesterMarkerView(context: Context) : AcademicRevealFrame(context) {
    // 先留出完整位置再显出文字；退场沿相反顺序进行，不让字形被布局高度切掉。
    override val motionInterpolator get() = LinearInterpolator()
    override fun sizeFraction(value: Float) = markerSpace(value)
    override fun contentAlpha(value: Float) = markerOpacity(value)
    private val palette = ThemePalette(context)
    private val fill = GradientDrawable().apply { cornerRadius = dp(7).toFloat() }
    private val year = text()
    private val term = text().apply { setTypeface(typeface, Typeface.BOLD) }
    private val origin = text().apply { text = "申报" }
    private val termFrame = inline(term)
    private val originFrame = inline(origin)
    private var marker: SemesterMarker? = null
    private var targetMarker: SemesterMarker? = null

    init {
        val row = WrappingRow(context, gapDp = 0, fillWidth = false).apply {
            background = fill; setPadding(dp(7), dp(4), dp(7), dp(4))
            addView(year); addView(termFrame); addView(originFrame)
        }
        addView(row, LayoutParams(-2, -2))
    }

    fun bind(value: SemesterMarker?, before: SemesterMarker? = null, animate: Boolean = false) {
        if (animate && targetMarker != before) reveal(before != null, false)
        targetMarker = value
        val displayed = value ?: before ?: marker
        marker = displayed
        if (displayed != null) {
            val previous = before.takeIf { animate }
            year.show(yearLabel(displayed), previous?.let(::yearLabel))
            term.show(termLabel(displayed), previous?.let(::termLabel))
            val inlineMotion = animate && before != null && value != null
            termFrame.reveal(term.text.isNotEmpty(), inlineMotion)
            originFrame.reveal(displayed.inferred, inlineMotion)
        }
        contentDescription = value?.description
        reveal(value != null, animate)
    }

    private fun parts(value: SemesterMarker) = LABEL.matchEntire(value.label)
    private fun yearLabel(value: SemesterMarker): String = parts(value)?.let {
        "${it.groupValues[1]}–${it.groupValues[2]}"
    } ?: value.label
    private fun termLabel(value: SemesterMarker): String = parts(value)?.groupValues?.get(3).orEmpty()

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        val value = marker ?: return
        val tone = palette.color(when (value.code.takeLast(2)) {
            "02" -> R.color.semester_second
            "03" -> R.color.semester_summer
            else -> R.color.accent
        }, t, from, to)
        year.setTextColor(palette.color(R.color.on_surface, t, from, to))
        term.setTextColor(tone)
        origin.setTextColor(palette.color(R.color.on_surface_muted, t, from, to))
        fill.setColor(ColorUtils.compositeColors(ColorUtils.setAlphaComponent(tone, 18),
            palette.color(R.color.academic_inset, t, from, to)))
        fill.setStroke(dp(1), ColorUtils.setAlphaComponent(tone, 64))
    }

    private fun text() = DataValueText(context).apply { setAppTextSize(11f); includeFontPadding = false }
    private fun inline(child: DataValueText) = object : AcademicRevealFrame(context, horizontal = true) {
        override val motionInterpolator get() = LinearInterpolator()
        override fun sizeFraction(value: Float) = markerSpace(value)
        override fun contentAlpha(value: Float) = markerOpacity(value)
    }.apply {
        setPadding(dp(6), 0, 0, 0)
        addView(child, LayoutParams(-2, -2))
    }
    private fun dp(value: Int) = Glass.dp(context, value)
    private companion object { val LABEL = Regex("(20\\d{2})-(20\\d{2})学年(.+)") }
}

private fun markerSpace(progress: Float) = smoothPhase(progress / .45f)
private fun markerOpacity(progress: Float) = smoothPhase((progress - .45f) / .55f)
private fun smoothPhase(value: Float): Float {
    val fraction = value.coerceIn(0f, 1f)
    return fraction * fraction * (3f - 2f * fraction)
}
