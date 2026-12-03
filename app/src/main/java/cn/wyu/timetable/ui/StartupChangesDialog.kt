package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import cn.wyu.timetable.R
import cn.wyu.timetable.sync.StartupChanges
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 一轮教务检查只使用一个窗口，课程与考试在同一滚动正文内分区阅读。 */
internal object StartupChangesDialog {
    fun show(activity: Activity, changes: StartupChanges, onUpdate: () -> Boolean, onIgnore: () -> Unit): Dialog {
        require(changes.hasChanges)
        val combined = listOf(changes.schedule != null, changes.examSnapshots.isNotEmpty()).count { it } +
            changes.academic.map { it.kind }.distinct().size > 1
        val title = when {
            combined -> "教务信息有变化"
            changes.schedule != null -> "课表安排有变化"
            changes.academic.isNotEmpty() -> "${changes.academic.first().label}信息有变化"
            else -> "考试安排有变化"
        }
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun section(name: String, lines: List<String>) {
            if (content.childCount > 0) {
                content.addView(android.view.View(activity).apply {
                    setBackgroundColor(activity.getColor(R.color.on_surface_muted))
                    alpha = .18f
                    importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(-1, Glass.dp(activity, 1)).apply {
                    topMargin = Glass.dp(activity, 16)
                    bottomMargin = Glass.dp(activity, 16)
                })
            }
            content.addView(TextView(activity).apply {
                text = "$name · ${lines.size} 项变化"
                setAppTextSize(15f)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(activity.getColor(R.color.accent))
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
            })
            val preview = lines.take(12) + if (lines.size > 12) listOf("另有 ${lines.size - 12} 项变化") else emptyList()
            preview.forEach { line ->
                content.addView(TextView(activity).apply {
                    text = line
                    setAppTextSize(14f)
                    setTextColor(activity.getColor(R.color.on_surface_muted))
                    setLineSpacing(Glass.dp(activity, 2).toFloat(), 1f)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 8) })
            }
        }
        changes.schedule?.let { section("课表课程", it.lines) }
        if (changes.examSnapshots.isNotEmpty()) section("考试安排", changes.examSnapshots.flatMap { it.changes.summary().lines() })
        changes.academic.forEach { section(it.label, it.lines) }
        lateinit var dialog: Dialog
        var updating = false
        dialog = GlassDialog.show(activity, title, content = content,
            positive = if (combined) "全部更新" else "更新", dismissOnPositive = false,
            onPositive = {
                if (!updating) {
                    updating = true
                    if (onUpdate()) GlassDialog.dismiss(dialog)
                    else {
                        updating = false
                        Toast.makeText(activity, "同步任务正在进行，请稍后更新", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            negative = "忽略", onNegative = onIgnore,
            dismissOnOutside = false, dismissOnBack = false, origin = null)
        dialog.setCancelable(false)
        return dialog
    }
}
