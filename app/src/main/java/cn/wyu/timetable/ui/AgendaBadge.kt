package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import cn.wyu.timetable.R
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.StableTagColors
import org.json.JSONObject

/** 日程和标签弹窗共用的胶囊文字、圆角、描边和底色。 */
internal object AgendaBadge {
    data class Tone(val resource: Int?, val color: Int)

    fun markers(context: Context, labels: Map<String, List<String>>): Map<String, List<Tone>> {
        val colors = colors(context, labels.values.flatten())
        return labels.mapValues { (_, tags) -> tags.map { Tone(resource(it), colors.getValue(it)) } }
    }

    private val tones = listOf(
        "考试" to R.color.countdown_next, "缓考" to R.color.countdown_holiday,
        "已缓考" to R.color.course_6, "补考" to R.color.course_7,
        "日程" to R.color.course_9, "课程" to R.color.accent,
        "线上" to R.color.course_2, "实验" to R.color.course_3,
        "调课" to R.color.course_4, "重修" to R.color.course_5,
        "免听" to R.color.course_8
    )

    fun resource(label: String): Int? = tones.firstOrNull { it.first == label }?.second

    @Synchronized
    fun colors(context: Context, tags: List<String>): Map<String, Int> {
        val stored = AppCore.prefs.getString("agendaTagColors", "{}")
        val json = JSONObject(stored.ifBlank { "{}" })
        val saved = json.keys().asSequence().associateWith { json.getInt(it) }
        val theme = ThemePalette(context)
        val reserved = tones.flatMap { (_, resource) ->
            listOf(theme.color(resource, 1f, false, false), theme.color(resource, 1f, true, true))
        }.toSet()
        val library = AppCore.prefs.getString("agendaTags").split('|')
        val assigned = StableTagColors.assign(saved,
            (library + tags).filter { resource(it) == null }, reserved)
        if (assigned != saved) AppCore.prefs.putString("agendaTagColors", JSONObject(assigned).toString())
        return tags.distinct().associateWith { label -> resource(label)?.let(context::getColor) ?: assigned.getValue(label) }
    }

    fun surface(context: Context, color: Int) = GradientDrawable().apply {
        cornerRadius = Glass.dp(context, 8).toFloat()
        tint(this, context, color)
    }

    fun retheme(label: TextView, color: Int, backdrop: Int) {
        label.setTextColor(readableText(color, backdrop))
        tint(label.background as GradientDrawable, label.context, color)
    }

    /** 降低浅色背景上的文字亮度，或提亮深色背景上的文字；胶囊颜色仍使用标签原色。 */
    fun readableText(color: Int, backdrop: Int, fillAlpha: Int = 44): Int {
        val background = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(color, fillAlpha), backdrop)
        val minContrast = 4.5
        if (ColorUtils.calculateContrast(color, background) >= minContrast) return color
        val endpoint = if (ColorUtils.calculateContrast(Color.BLACK, background) >= minContrast)
            Color.BLACK else Color.WHITE
        var low = 0
        var high = 255
        while (low < high) {
            val middle = (low + high) / 2
            val candidate = ColorUtils.blendARGB(color, endpoint, middle / 255f)
            if (ColorUtils.calculateContrast(candidate, background) >= minContrast) high = middle
            else low = middle + 1
        }
        return ColorUtils.blendARGB(color, endpoint, high / 255f)
    }

    private fun tint(shape: GradientDrawable, context: Context, color: Int) {
        shape.setColor(Color.argb(44, Color.red(color), Color.green(color), Color.blue(color)))
        shape.setStroke(Glass.dp(context, 1), Color.argb(92, Color.red(color), Color.green(color), Color.blue(color)))
    }

    fun label(context: Context, value: String, color: Int) = label(TextView(context), value, color)

    fun <T : TextView> label(view: T, value: String, color: Int): T = view.apply {
        text = value; setAppTextSize(11f)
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

    fun create(context: Context, value: String, color: Int, backdrop: Int = context.getColor(R.color.app_bg)) =
        create(TextView(context), value, color, backdrop)

    fun <T : TextView> create(view: T, value: String, color: Int, backdrop: Int = view.context.getColor(R.color.app_bg)): T =
        label(view, value, readableText(color, backdrop)).apply { background = surface(context, color) }
}
