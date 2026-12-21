package cn.wyu.timetable.ui.academic

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AgendaBadge
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.WrappingRow
import cn.wyu.timetable.ui.ThemePalette
import cn.wyu.timetable.ui.dialog.setOnDialogLongClickListener
import cn.wyu.timetable.ui.setAppTextSize
import java.time.LocalDate

/** 标题完整占一行；安排、结果和课程属性分层阅读，卡片自身采用平面底色。 */
internal class AcademicCardView(context: Context, private val source: ViewGroup,
    private val onAgenda: (LocalDate) -> Unit) : LinearLayout(context) {
    private val palette = ThemePalette(context)
    private val fill = GradientDrawable().apply { cornerRadius = dp(16).toFloat() }
    private val title = DataValueText(context).apply { setAppTextSize(16f); includeFontPadding = false }.apply { setTypeface(typeface, Typeface.BOLD) }
    private val badge = AgendaBadge.create(context, "", context.getColor(R.color.accent))
    private val badges = WrappingRow(context).apply { addView(badge) }
    private val stateTags = mutableListOf<TextView>()
    private val hero = DataValueText(context).apply { setAppTextSize(24f); includeFontPadding = false }.apply { gravity = Gravity.END; setTypeface(typeface, Typeface.BOLD); maxWidth = dp(150) }
    private val heroCaption = DataValueText(context).apply { setAppTextSize(12f); includeFontPadding = false }.apply { gravity = Gravity.END }
    private val result = LinearLayout(context).apply {
        orientation = VERTICAL; gravity = Gravity.END
        addView(hero); addView(heroCaption, LayoutParams(-1, -2).apply { topMargin = dp(2) })
    }
    private val footer = DataValueText(context).apply { setAppTextSize(12f); includeFontPadding = false }.apply { setLineSpacing(dp(2).toFloat(), 1f) }
    private val semesterMarker = SemesterMarkerView(context)
    private val footerDetails = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(semesterMarker, LayoutParams(-1, -2))
        addView(footer, LayoutParams(-1, -2))
    }
    private val footerBar = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false; clipToPadding = false
    }
    // 考试与成绩合并后，时间、考场、座位、绩点和学分各占一行。
    private val fieldLabels = List(5) { label(12) }
    private val fieldValues = List(fieldLabels.size) { DataValueText(context).apply { setAppTextSize(14f); includeFontPadding = false }.apply { setLineSpacing(dp(2).toFloat(), 1f) } }
    private val fieldRows = List(fieldLabels.size) { LinearLayout(context).apply { gravity = Gravity.TOP } }
    private val divider = View(context)
    private val fields = LinearLayout(context).apply { orientation = VERTICAL }
    var boundContent: AcademicCardContent? = null
        private set
    private var agendaDate: LocalDate? = null
    private var agendaButton: AcademicFilterChip? = null
    private var agendaSlot: FrameLayout? = null

    init {
        orientation = VERTICAL; setPadding(dp(13), dp(10), dp(13), dp(8)); background = fill
        clipChildren = false; clipToPadding = false
        outlineProvider = null
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        semesterMarker.onRevealChanged = ::updateFooterVisibility
        val primary = LinearLayout(context).apply {
            orientation = VERTICAL; addView(title, LayoutParams(-1, -2))
            addView(badges, LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        addView(AcademicCardHeader(context, primary, title, result), LayoutParams(-1, -2))
        addView(divider, LayoutParams(-1, dp(1)).apply { topMargin = dp(7) })
        fieldRows.forEachIndexed { index, row ->
            row.addView(fieldLabels[index], LayoutParams(dp(56), -2).apply { marginEnd = dp(5) })
            row.addView(fieldValues[index], LayoutParams(0, -2, 1f))
            fields.addView(row, LayoutParams(-1, -2).apply { topMargin = dp(if (index == 0) 5 else 4) })
        }
        addView(fields, LayoutParams(-1, -2))
        footerBar.addView(footerDetails, LayoutParams(0, -2, 1f))
        addView(footerBar, LayoutParams(-1, -2).apply { topMargin = dp(5) })
    }

    fun bind(content: AcademicCardContent, t: Float, from: Boolean, to: Boolean,
        before: AcademicCardContent? = null) {
        if (boundContent == content) { retheme(t, from, to); return }
        boundContent = content
        badge.animate().cancel()
        badge.alpha = 1f
        title.show(content.title, before?.title)
        badge.text = content.badge
        hero.show(resultText(content.hero), before?.hero?.let(::resultText))
        badge.visibility = if (content.badge.isBlank()) GONE else VISIBLE
        badges.visibility = if (content.badge.isBlank() && content.tags.isEmpty()) GONE else VISIBLE
        heroCaption.show(content.heroCaption, before?.heroCaption)
        footer.show(content.footer, before?.footer)
        footer.visibility = if (content.footer.isBlank()) GONE else VISIBLE
        semesterMarker.bind(content.semester, before?.semester, animate = before != null && isShown)
        hero.visibility = if (content.hero.isBlank()) GONE else VISIBLE
        heroCaption.visibility = if (content.heroCaption.isBlank()) GONE else VISIBLE
        result.visibility = if (content.hero.isBlank() && content.heroCaption.isBlank()) GONE else VISIBLE
        while (stateTags.size < content.tags.size) {
            stateTags += AgendaBadge.create(context, "", context.getColor(R.color.accent)).also { badges.addView(it) }
        }
        stateTags.forEachIndexed { index, tag ->
            val value = content.tags.getOrNull(index)
            tag.visibility = if (value == null) GONE else VISIBLE
            tag.animate().cancel()
            tag.alpha = 1f
            if (value != null) {
                tag.text = value; tag.contentDescription = value
                if (before != null && value !in before.tags && isShown && android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    tag.alpha = 0f
                    tag.animate().alpha(1f).setDuration(cn.wyu.timetable.ui.MotionTiming.duration(170)).start()
                }
            }
        }
        divider.visibility = if (content.fields.isEmpty()) GONE else VISIBLE
        fields.visibility = divider.visibility
        val originalTime = before?.fields?.firstOrNull { it.first == "时间" }?.second
        val timeChanged = originalTime != null && originalTime != content.fields.firstOrNull { it.first == "时间" }?.second
        fieldValues.forEachIndexed { index, view ->
            val item = content.fields.getOrNull(index)
            fieldRows[index].visibility = if (item == null) GONE else VISIBLE
            fieldLabels[index].apply {
                this.text = item?.first.orEmpty()
                val target = dp((48 * resources.configuration.fontScale).toInt())
                if (layoutParams.width != target) layoutParams = (layoutParams as LayoutParams).apply { width = target }
            }
            val previous = before?.let { original -> original.fields.firstOrNull { it.first == item?.first }?.second.orEmpty() }
            view.show(item?.second.orEmpty(), previous, delay = if (timeChanged) cn.wyu.timetable.ui.MotionTiming.duration(85) else 0L)
        }
        agendaDate = content.agendaDate
        if (agendaDate != null) {
            val button = agendaButton ?: AcademicFilterChip(context, source, 13, raiseThrough = this) {
                agendaDate?.let(onAgenda)
            }.also { button ->
                button.text = "日程"
                agendaSlot = FrameLayout(context).apply {
                    setPadding(dp(5), dp(1), dp(5), dp(1)); clipChildren = false; clipToPadding = false
                    addView(button, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
                }.also { footerBar.addView(it, LayoutParams(-2, -2).apply { marginStart = dp(4) }) }
                agendaButton = button
            }
            agendaSlot?.visibility = VISIBLE
            button.contentDescription = "查看日程：${content.title}，$agendaDate"
        } else agendaSlot?.visibility = GONE
        updateFooterVisibility()
        contentDescription = listOf(content.badge, content.tags.joinToString("，"), content.title, content.hero, content.heroCaption,
            content.fields.joinToString("，") { "${it.first}：${it.second}" }, content.semester?.description.orEmpty(), content.footer).joinToString("，")
        retheme(t, from, to)
        if (before != null && before.badge != content.badge && badge.visibility == VISIBLE &&
            isShown && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            badge.animate().cancel()
            badge.alpha = .55f
            badge.animate().alpha(1f).setDuration(cn.wyu.timetable.ui.MotionTiming.duration(170)).start()
        }
    }

    private fun updateFooterVisibility() {
        val content = boundContent ?: return
        val onlyMarker = content.footer.isBlank() && content.agendaDate == null
        val fraction = if (onlyMarker) semesterMarker.occupiedFraction else 1f
        val spacing = (dp(5) * fraction).toInt()
        val params = footerBar.layoutParams as LayoutParams
        if (params.topMargin != spacing) { params.topMargin = spacing; footerBar.layoutParams = params }
        val footerParams = footer.layoutParams as LayoutParams
        val gap = if (content.footer.isBlank()) 0 else (dp(3) * semesterMarker.occupiedFraction).toInt()
        if (footerParams.topMargin != gap) {
            footerParams.topMargin = gap; footer.layoutParams = footerParams
        }
        footerBar.visibility = if (onlyMarker && fraction == 0f) GONE else VISIBLE
    }

    fun setScoreEditor(edit: (() -> Unit)?) {
        hero.setOnLongClickListener(null)
        hero.isLongClickable = edit != null
        if (edit != null) hero.setOnDialogLongClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            edit()
            true
        }
        hero.contentDescription = if (edit == null) null else "${hero.text}，长按编辑分数"
    }

    fun retheme(t: Float, from: Boolean, to: Boolean) {
        val content = boundContent ?: return
        val text = palette.color(R.color.on_surface, t, from, to)
        val muted = palette.color(R.color.on_surface_muted, t, from, to)
        val surface = when {
            content.active -> R.color.academic_active_surface
            content.muted -> R.color.academic_archived_surface
            else -> R.color.surface
        }
        val surfaceColor = palette.color(surface, t, from, to)
        val background = ColorUtils.compositeColors(surfaceColor, palette.color(R.color.app_bg, t, from, to))
        val outline = if (content.active) R.color.academic_active_outline else R.color.card_outline
        title.setTextColor(text)
        hero.setTextColor(palette.color(content.color, t, from, to))
        heroCaption.setTextColor(muted); footer.setTextColor(muted)
        semesterMarker.retheme(t, from, to)
        if (badge.visibility == VISIBLE)
            AgendaBadge.retheme(badge, palette.color(AcademicCardColors.badge(content.badge, content.color), t, from, to), background)
        content.tags.forEachIndexed { index, tag ->
            val color = AgendaBadge.resource(tag) ?: AcademicCardColors.badge(tag, R.color.accent)
            AgendaBadge.retheme(stateTags[index], palette.color(color, t, from, to), background)
        }
        for (index in content.fields.indices.take(fieldRows.size)) {
            fieldLabels[index].setTextColor(muted)
            fieldValues[index].setTextColor(text)
        }
        fill.setColor(surfaceColor)
        fill.setStroke(dp(1), palette.color(outline, t, from, to))
        divider.setBackgroundColor(palette.color(R.color.card_divider, t, from, to))
        if (agendaDate != null) agendaButton?.retheme(t, from, to)
    }

    private fun resultText(value: String): CharSequence {
        if (value != "待公布" && value != "未评教") return value
        return android.text.SpannableString(value).apply {
            setSpan(android.text.style.RelativeSizeSpan(.6f), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun label(size: Int) = TextView(context).apply { setAppTextSize(size.toFloat()); includeFontPadding = false }
    private fun dp(value: Int) = Glass.dp(context, value)
}
