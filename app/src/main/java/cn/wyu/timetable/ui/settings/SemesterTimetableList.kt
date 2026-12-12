package cn.wyu.timetable.ui.settings

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.R
import cn.wyu.timetable.data.SemesterInfo
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.RefreshTime
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.setAppTextSize

/** 设置页的学期列表，复用已有行并在插入新行前通知页面。 */
internal class SemesterTimetableList(
    context: Context,
    private val color: (Int) -> Int,
    private val onRowsAppearing: (List<View>) -> Unit,
    private val onOpenSemester: (String) -> Unit,
    private val rethemeNewRow: (LinearLayout) -> Unit
) : LinearLayout(context) {
    init { orientation = VERTICAL }

    private data class SemesterRow(val row: LinearLayout, val divider: View, val title: TextView, val action: Button,
        val summary: TextView, var info: SemesterInfo? = null)
    private val semesterRows = mutableMapOf<String, SemesterRow>()
    private val emptySemesters = TextView(context).apply { setAppTextSize(13f) }

    fun render(list: List<SemesterInfo>, signedIn: Boolean) {
        semesterRows.keys.retainAll(list.mapTo(mutableSetOf()) { it.code })
        val children: List<View> = if (list.isEmpty()) {
            val message = if (signedIn) "暂无课表" else "请先登录再展示课表"
            if (emptySemesters.text != message) emptySemesters.text = message
            emptySemesters.setTextColor(color(R.color.on_surface_muted))
            listOf(emptySemesters)
        } else buildList {
            list.forEachIndexed { index, info ->
                val entry = semesterRows.getOrPut(info.code) { createSemesterRow(info.code) }
                if (entry.info != info) {
                    val label = info.label.ifBlank { info.code }
                    entry.title.text = label
                    entry.action.contentDescription = "课表：$label"
                    entry.summary.text = buildString {
                        if (info.courseCount > 0 || info.lastSyncAt > 0) append("共 ${info.courseCount} 门") else append("未同步")
                        if (info.lastSyncAt > 0) append(" · ${RefreshTime.text(info.lastSyncAt)}")
                    }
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
        if (list.isNotEmpty() && isShown && alpha == 1f) {
            val newRows = children.filter { it.parent !== this }
            if (newRows.isNotEmpty()) onRowsAppearing(newRows)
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
        val title = TextView(context).apply { setAppTextSize(15f); setTextColor(color(R.color.on_surface)) }
        val action = Button(context).apply {
            text = "课表"
            setOnClickListener { onOpenSemester(code) }
        }
        val summary = TextView(context).apply { setAppTextSize(12f); setTextColor(color(R.color.on_surface_muted)) }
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
