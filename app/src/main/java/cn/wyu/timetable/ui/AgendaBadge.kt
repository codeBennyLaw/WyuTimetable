package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import cn.wyu.timetable.R

/** 日程和标签弹窗共用的胶囊文字、圆角、描边和底色。 */
internal object AgendaBadge {
    private val tones = listOf(
        "考试" to R.color.countdown_next, "缓考" to R.color.countdown_holiday,
        "已缓考" to R.color.course_6, "补考" to R.color.course_7,
        "日程" to R.color.course_9, "课程" to R.color.accent,
        "线上" to R.color.course_2, "实验" to R.color.course_3,
        "调课" to R.color.course_4, "重修" to R.color.course_5,
        "免听" to R.color.course_8
    )

    fun tone(label: String, used: Set<Int> = emptySet()): Int =
        tones.firstOrNull { it.first == label }?.second?.takeIf { it !in used }
            ?: (tones.map { it.second } + listOf(R.color.course_10, R.color.course_11, R.color.course_12))
                .firstOrNull { it !in used } ?: R.color.course_10

    fun manualTones(tags: List<String>): Map<String, Int> {
        val used = mutableSetOf<Int>()
        return tags.distinct().associateWith { label -> tone(label, used).also(used::add) }
    }

    fun surface(context: Context, color: Int) = GradientDrawable().apply {
        cornerRadius = Glass.dp(context, 8).toFloat()
        setColor(Color.argb(44, Color.red(color), Color.green(color), Color.blue(color)))
        setStroke(Glass.dp(context, 1), Color.argb(92, Color.red(color), Color.green(color), Color.blue(color)))
    }

    fun label(context: Context, value: String, color: Int) = TextView(context).apply {
        text = value; textSize = 11f
        setSingleLine()
        ellipsize = android.text.TextUtils.TruncateAt.END
        contentDescription = value
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        includeFontPadding = false
        minHeight = Glass.dp(context, 22)
        setPadding(Glass.dp(context, 7), Glass.dp(context, 2), Glass.dp(context, 7), Glass.dp(context, 2))
        setTextColor(color)
    }

    fun create(context: Context, value: String, color: Int) = label(context, value, color).apply {
        background = surface(context, color)
    }
}
