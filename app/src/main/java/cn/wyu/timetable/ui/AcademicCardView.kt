package cn.wyu.timetable.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.R
import java.time.LocalDate

internal data class AcademicCardContent(val title: String, val badge: String, val hero: String,
    val heroCaption: String, val color: Int, val fields: List<Pair<String, String>>, val footer: String,
    val muted: Boolean = false, val agendaDate: LocalDate? = null, val tags: List<String> = emptyList())

/** 固定复用状态、主信息及四个明细槽位，滚动时不重建卡片内部视图。 */
internal class AcademicCardView(context: Context, private val source: ViewGroup,
    private val onAgenda: (LocalDate) -> Unit) : LinearLayout(context) {
    private val palette = ThemePalette(context)
    private val fill = GradientDrawable().apply { cornerRadius = dp(20).toFloat() }
    private val badgeFill = GradientDrawable().apply { cornerRadius = dp(9).toFloat() }
    private val badge = label(12).apply { setPadding(dp(8), dp(4), dp(8), dp(4)); background = badgeFill }
    private val badges = TagFlowLayout(context).apply { addView(badge) }
    private val stateTags = mutableListOf<TextView>()
    private val title = label(17).apply { setTypeface(typeface, Typeface.BOLD) }
    private val hero = label(24).apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD); maxWidth = dp(118) }
    private val heroCaption = label(11).apply { gravity = Gravity.END }
    private val footer = label(12)
    private val footerBar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private var agendaDate: LocalDate? = null
    private var agendaButton: AcademicFilterChip? = null
    private var agendaSlot: FrameLayout? = null
    private val fieldLabels = List(4) { label(11) }
    private val fieldValues = List(4) { label(14) }
    private val fieldSlots = List(4) { index -> LinearLayout(context).apply {
        orientation = VERTICAL
        addView(fieldLabels[index]); addView(fieldValues[index], LayoutParams(-1, -2).apply { topMargin = dp(3) })
    } }
    private val fieldRows = List(2) { row -> LinearLayout(context).apply {
        addView(fieldSlots[row * 2], LayoutParams(0, -2, 1f))
        addView(fieldSlots[row * 2 + 1], LayoutParams(0, -2, 1f).apply { marginStart = dp(14) })
    } }

    init {
        orientation = VERTICAL; setPadding(dp(16), dp(15), dp(16), dp(15))
        background = fill
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        addView(LinearLayout(context).apply {
            gravity = Gravity.TOP
            addView(LinearLayout(context).apply {
                orientation = VERTICAL; addView(badges, LayoutParams(-1, -2))
                addView(title, LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }, LayoutParams(0, -2, 1f))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.END
                addView(hero); addView(heroCaption, LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }, LayoutParams(-2, -2).apply { marginStart = dp(12) })
        })
        fieldRows.forEach { addView(it, LayoutParams(-1, -2).apply { topMargin = dp(14) }) }
        footerBar.addView(footer, LayoutParams(0, -2, 1f))
        addView(footerBar, LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    fun bind(content: AcademicCardContent, t: Float, from: Boolean, to: Boolean) {
        title.text = content.title; badge.text = content.badge; hero.text = content.hero
        heroCaption.text = content.heroCaption; footer.text = content.footer
        val accent = palette.color(content.color, t, from, to)
        val text = palette.color(R.color.on_surface, t, from, to)
        val muted = palette.color(R.color.on_surface_muted, t, from, to)
        title.setTextColor(if (content.muted) muted else text)
        badge.setTextColor(accent); hero.setTextColor(accent)
        badgeFill.setColor((accent and 0x00ffffff) or 0x18000000)
        while (stateTags.size < content.tags.size) {
            stateTags += AgendaBadge.create(context, "", accent).also { badges.addView(it) }
        }
        stateTags.forEachIndexed { index, tag ->
            val value = content.tags.getOrNull(index)
            tag.visibility = if (value == null) GONE else VISIBLE
            if (value != null) {
                val color = palette.color(AgendaBadge.resource(value) ?: R.color.accent, t, from, to)
                tag.text = value; tag.contentDescription = value; tag.setTextColor(color)
                tag.background = AgendaBadge.surface(context, color)
            }
        }
        heroCaption.setTextColor(muted); footer.setTextColor(muted)
        val surface = palette.color(R.color.surface, t, from, to)
        fill.setColor(if (content.muted) ThemePalette.blend(surface, palette.color(R.color.app_bg, t, from, to), .25f) else surface)
        fill.setStroke(dp(1), palette.color(R.color.grid_line, t, from, to))
        fieldSlots.forEachIndexed { index, slot ->
            val item = content.fields.getOrNull(index)
            slot.visibility = if (item == null) GONE else VISIBLE
            fieldLabels[index].text = item?.first.orEmpty(); fieldLabels[index].setTextColor(muted)
            fieldValues[index].text = item?.second.orEmpty(); fieldValues[index].setTextColor(if (content.muted) muted else text)
        }
        fieldRows.forEachIndexed { index, row -> row.visibility = if (content.fields.size > index * 2) VISIBLE else GONE }
        agendaDate = content.agendaDate
        if (agendaDate != null) {
            val button = agendaButton ?: AcademicFilterChip(context, source, 13) {
                agendaDate?.let(onAgenda)
            }.also { button ->
                button.text = "日程"
                agendaSlot = FrameLayout(context).apply {
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    clipChildren = false; clipToPadding = false
                    addView(button, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
                }.also { footerBar.addView(it, LayoutParams(-2, -2).apply { marginStart = dp(4) }) }
                agendaButton = button
            }
            agendaSlot?.visibility = VISIBLE
            button.contentDescription = "查看日程：${content.title}，$agendaDate"
            button.retheme(t, from, to)
        } else agendaSlot?.visibility = GONE
        contentDescription = listOf(content.badge, content.tags.joinToString("，"), content.title, content.hero, content.heroCaption,
            content.fields.joinToString("，") { "${it.first}：${it.second}" }, content.footer).joinToString("，")
    }

    private fun label(size: Int) = TextView(context).apply { textSize = size.toFloat(); includeFontPadding = false }
    private fun dp(value: Int) = Glass.dp(context, value)
}
