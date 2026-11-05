package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.R
import cn.wyu.timetable.data.SemesterExamOverview
import cn.wyu.timetable.data.SemesterExamOverview.State
import cn.wyu.timetable.net.SemesterDiscovery
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** 沿用日志阅读窗口的固定宽高、玻璃材质及滚动区域。 */
internal object SemesterExamsDialog {
    fun show(activity: Activity, overview: SemesterExamOverview, origin: DialogOrigin? = DialogOrigin.current): Dialog {
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            minimumWidth = (activity.resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(activity, 40)
        }
        fun label(value: String, size: Float = 14f, muted: Boolean = false) = TextView(activity).apply {
            text = value; textSize = size
            setTextColor(activity.getColor(if (muted) R.color.on_surface_muted else R.color.on_surface))
        }
        val groups = overview.exams.groupBy { overview.state(it, now) }
        val remaining = groups[State.UPCOMING].orEmpty().size
        val active = groups[State.ACTIVE].orEmpty().size
        content.addView(label("${overview.exams.size} 场考试 · $remaining 场待考" + if (active > 0) " · $active 场进行中" else "", 16f).apply {
            setTypeface(typeface, Typeface.BOLD)
            setPadding(Glass.dp(activity, 4), 0, 0, Glass.dp(activity, 8))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        if (overview.exams.isEmpty()) content.addView(label("本学期暂无考试安排", muted = true))
        var detail: Dialog? = null
        State.entries.forEach { state ->
            val exams = groups[state].orEmpty()
            if (exams.isEmpty()) return@forEach
            content.addView(label("${state.label} · ${exams.size}", muted = true).apply {
                setTypeface(typeface, Typeface.BOLD)
                setPadding(Glass.dp(activity, 4), Glass.dp(activity, 14), 0, Glass.dp(activity, 6))
            })
            exams.forEach { exam ->
                val examTag = overview.tags[exam.id] ?: exam.intrinsicTag ?: if (exam.deferred) "缓考" else null
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(Glass.dp(activity, 14), Glass.dp(activity, 12), Glass.dp(activity, 14), Glass.dp(activity, 12))
                    setBackgroundResource(R.drawable.glass_row)
                    isFocusable = true
                    contentDescription = "查看考试 ${exam.name}"
                }
                val date = runCatching { LocalDate.parse(exam.date) }.getOrNull()
                val days = date?.let { ChronoUnit.DAYS.between(today, it) }
                val status = when (state) {
                    State.ACTIVE -> "正在考试"
                    State.COMPLETED -> "已结束"
                    State.UNSCHEDULED -> "时间待定"
                    State.UPCOMING -> when(days) { 0L -> "今天"; 1L -> "明天"; null -> "待考"; else -> "$days 天后" }
                }
                row.addView(label(status + examTag?.let { " · $it" }.orEmpty(), 12f, state == State.COMPLETED).apply {
                    if (state != State.COMPLETED) setTextColor(activity.getColor(R.color.accent))
                })
                row.addView(label(exam.name.ifBlank { "未命名考试" }, 16f).apply { setTypeface(typeface, Typeface.BOLD) })
                val dateLabel = date?.format(DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)) ?: exam.date.ifBlank { "日期待定" }
                row.addView(label("$dateLabel  ${exam.startTime.ifBlank { "待定" }}–${exam.endTime.ifBlank { "待定" }}", muted = true))
                row.addView(label(exam.location.ifBlank { "地点待定" } + exam.seat.takeIf { it.isNotBlank() }?.let { " · 座位 $it" }.orEmpty(), muted = true))
                row.setOnDialogClickListener {
                    if (detail?.isShowing == true) return@setOnDialogClickListener
                    detail = GlassDialog.show(activity, "考试详情", content = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        minimumWidth = content.minimumWidth
                        listOf(exam.name, "$dateLabel  ${exam.startTime}–${exam.endTime}", exam.location.ifBlank { "地点待定" },
                            exam.seat.takeIf { it.isNotBlank() }?.let { "座位号：$it" },
                            examTag ?: exam.kind.takeIf { it.isNotBlank() }).filterNotNull().filter { it.isNotBlank() }.forEachIndexed { i, text ->
                            addView(label(text, if (i == 0) 18f else 15f, i != 0).apply {
                                setPadding(0, Glass.dp(activity, 6), 0, Glass.dp(activity, 6))
                                if (i == 0) setTypeface(typeface, Typeface.BOLD)
                            })
                        }
                    }, negative = null, fixedHeight = true)
                }
                AnchoredTouch.install(row, cornerDp = 14)
                content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 6) })
            }
        }
        return GlassDialog.show(activity, "考试", message = SemesterDiscovery.synthesizeLabel(overview.semester),
            content = content, negative = null, fixedHeight = true, origin = origin)
    }
}
