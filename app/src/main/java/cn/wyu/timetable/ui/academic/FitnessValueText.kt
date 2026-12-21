package cn.wyu.timetable.ui.academic

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan

/** 按次卡片和项目历史共用分秒字符的排版。 */
internal object FitnessValueText {
    fun format(value: String): CharSequence {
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
    private val DURATION = Regex("\\d{2,}'\\d{2}(?:\\.\\d+)?″")
}
