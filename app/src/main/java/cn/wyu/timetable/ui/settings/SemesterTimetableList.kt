package cn.wyu.timetable.ui.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import cn.wyu.timetable.R
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.RefreshTime
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize
import cn.wyu.timetable.ui.academic.DataValueText

/** 设置页的学期列表，复用已有行并在增删行前通知页面。 */
internal class SemesterTimetableList(
    context: Context,
    private val color: (Int) -> Int,
    private val onRowsChanging: (List<View>) -> Unit,
    private val onOpenSemester: (String) -> Unit,
    private val rethemeNewRow: (LinearLayout) -> Unit
) : LinearLayout(context) {
    init { orientation = VERTICAL }

    private data class SemesterRow(val row: LinearLayout, val divider: View, val title: DataValueText, val action: Button,
        val summary: DataValueText, var info: SemesterInfo? = null)
    private val semesterRows = mutableMapOf<String, SemesterRow>()
    private val emptySemesters = DataValueText(context).apply { setAppTextSize(13f) }

    fun render(list: List<SemesterInfo>, signedIn: Boolean) {
        semesterRows.keys.retainAll(list.mapTo(mutableSetOf()) { it.code })
        val children: List<View> = if (list.isEmpty()) {
            val message = if (signedIn) "暂无课表" else "请先登录再展示课表"
            emptySemesters.show(message, emptySemesters.text.takeIf { emptySemesters.isShown && it.isNotEmpty() })
            emptySemesters.setTextColor(color(R.color.on_surface_muted))
            listOf(emptySemesters)
        } else buildList {
            list.forEachIndexed { index, info ->
                val entry = semesterRows.getOrPut(info.code) { createSemesterRow(info.code) }
                if (entry.info != info) {
                    val label = info.label.ifBlank { info.code }
                    entry.title.show(label, entry.title.text.takeIf { entry.title.isShown && it.isNotEmpty() })
                    entry.action.contentDescription = "课表：$label"
                    val summary = buildString {
                        if (info.courseCount > 0 || info.lastSyncAt > 0) append("共 ${info.courseCount} 门") else append("未同步")
                        if (info.lastSyncAt > 0) append(" · ${RefreshTime.text(info.lastSyncAt)}")
                    }
                    entry.summary.show(summary, entry.summary.text.takeIf { entry.summary.isShown && it.isNotEmpty() })
                    entry.info = info
                }
                val top = Glass.dp(context, if (index == 0) 0 else 10)
                val bottom = Glass.dp(context, if (index == list.lastIndex) 4 else 10)
                if (entry.row.paddingTop != top || entry.row.paddingBottom != bottom) {
                    entry.row.setPadding(0, top, 0, bottom)
                }
                if (index > 0) add(entry.divider)
                add(entry.row)
            }
        }
        val retained = children.toSet()
        if (isShown && alpha == 1f) {
            val newRows = children.filter { it.parent !== this }
            val removed = (0 until childCount).map(::getChildAt).filter { it !in retained }
            if (newRows.isNotEmpty() || removed.isNotEmpty()) onRowsChanging(newRows + removed)
        }
        for (i in childCount - 1 downTo 0) {
            if (getChildAt(i) !in retained) removeViewAt(i)
        }
        children.forEachIndexed { index, child ->
            if (getChildAt(index) !== child) {
                if (child.parent === this) removeView(child)
                addView(child, index)
            }
        }
    }

    private fun createSemesterRow(code: String): SemesterRow {
        val title = DataValueText(context).apply { setAppTextSize(15f); setTextColor(color(R.color.on_surface)) }
        val action = Button(context).apply {
            text = "课表"
            setOnClickListener { onOpenSemester(code) }
        }
        val summary = DataValueText(context).apply { setAppTextSize(12f); setTextColor(color(R.color.on_surface_muted)) }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(summary)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(action, LinearLayout.LayoutParams(-2, -2).apply { marginStart = Glass.dp(context, 10) })
        }
        Widgets.applyTo(row)
        Widgets.glassButtons(row)
        rethemeNewRow(row)
        val divider = View(context).apply {
            setBackgroundColor(color(R.color.card_divider))
            layoutParams = LinearLayout.LayoutParams(-1, 1)
        }
        return SemesterRow(row, divider, title, action, summary)
    }

    fun retheme() {
        emptySemesters.setTextColor(color(R.color.on_surface_muted))
        semesterRows.values.forEach { row ->
            row.divider.setBackgroundColor(color(R.color.card_divider))
            row.title.setTextColor(color(R.color.on_surface))
            row.summary.setTextColor(color(R.color.on_surface_muted))
        }
    }
}
