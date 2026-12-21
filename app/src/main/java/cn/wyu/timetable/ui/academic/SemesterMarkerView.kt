package cn.wyu.timetable.ui.academic

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.TextView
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
internal class SemesterMarkerView(context: Context) : FrameLayout(context) {
    private val palette = ThemePalette(context)
    private val fill = GradientDrawable().apply { cornerRadius = dp(7).toFloat() }
    private val year = text()
    private val term = text().apply { setTypeface(typeface, Typeface.BOLD) }
    private val origin = text().apply { text = "申报" }
    private var marker: SemesterMarker? = null

    init {
        val row = WrappingRow(context, gapDp = 6, fillWidth = false).apply {
            background = fill; setPadding(dp(7), dp(4), dp(7), dp(4))
            addView(year); addView(term); addView(origin)
        }
        addView(row, LayoutParams(-2, -2))
    }

    fun bind(value: SemesterMarker?) {
        marker = value
        visibility = if (value == null) GONE else VISIBLE
        if (value == null) return
        val match = Regex("(20\\d{2})-(20\\d{2})学年(.+)").matchEntire(value.label)
        year.text = match?.let { "${it.groupValues[1]}–${it.groupValues[2]}" } ?: value.label
        term.text = match?.groupValues?.get(3).orEmpty()
        term.visibility = if (term.text.isEmpty()) GONE else VISIBLE
        origin.visibility = if (value.inferred) VISIBLE else GONE
        contentDescription = value.description
    }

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

    private fun text() = TextView(context).apply { setAppTextSize(11f); includeFontPadding = false }
    private fun dp(value: Int) = Glass.dp(context, value)
}
