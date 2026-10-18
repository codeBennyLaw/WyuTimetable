package cn.wyu.timetable.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import cn.wyu.timetable.BuildConfig
import cn.wyu.timetable.R
import cn.wyu.timetable.update.ReleaseUpdates
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executor

/** 目录只展示版本；点开一个版本才创建它的 Markdown 视图。 */
internal object ReleaseNotesDialog {
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun show(activity: Activity, first: ReleaseUpdates.NotesPage, io: Executor,
        loadPage: (Int) -> ReleaseUpdates.NotesPage = { ReleaseUpdates.releaseNotes(it) }): Dialog {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = (activity.resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(activity, 40)
        }
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val status = TextView(activity).apply {
            textSize = 13f
            setTextColor(activity.getColor(R.color.on_surface_muted))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content.addView(status)
        content.addView(rows)
        val more = Button(activity).apply {
            Widgets.styleButton(this)
            minHeight = Glass.dp(activity, 48)
            contentDescription = "加载更早版本"
        }
        content.addView(more, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 12) })
        val seen = mutableSetOf<String>()
        var nextPage = first.nextPage
        var busy = false
        var details: Dialog? = null
        lateinit var dialog: Dialog

        fun append(page: ReleaseUpdates.NotesPage) {
            page.notes.forEach { release ->
                val key = if (release.id > 0) "id:${release.id}" else "tag:${release.version}"
                if (!seen.add(key)) return@forEach
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(Glass.dp(activity, 14), Glass.dp(activity, 12), Glass.dp(activity, 14), Glass.dp(activity, 12))
                    setBackgroundResource(R.drawable.glass_row)
                    minimumHeight = Glass.dp(activity, 64)
                    isClickable = true
                    isFocusable = true
                    contentDescription = "查看 ${release.version} 更新日志"
                }
                row.addView(TextView(activity).apply {
                    val badge = when {
                        release.version.removePrefix("v") == BuildConfig.VERSION_NAME -> " · 当前版本"
                        seen.size == 1 -> " · 最新发布"
                        else -> ""
                    }
                    text = release.version + badge
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(activity.getColor(R.color.on_surface))
                })
                row.addView(TextView(activity).apply {
                    val published = release.publishedAt?.atZone(ZoneId.systemDefault())?.format(dateFormat)
                    text = listOfNotNull(published, "查看更新详情 ›").joinToString(" · ")
                    textSize = 12f
                    setTextColor(activity.getColor(R.color.on_surface_muted))
                })
                row.setOnClickListener {
                    if (details?.isShowing == true) return@setOnClickListener
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    details = GlassDialog.show(activity, "${release.version} 更新日志",
                        content = ReleaseMarkdown.create(activity, release.notes), positive = "关闭", negative = null)
                }
                AnchoredTouch.install(row, cornerDp = 14)
                rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 8) })
            }
            nextPage = page.nextPage
            status.text = if (seen.isEmpty() && nextPage == null) "暂无更新日志" else "点选版本查看完整更新说明"
            status.setTextColor(activity.getColor(R.color.on_surface_muted))
            more.text = "加载更早版本"
            more.visibility = if (nextPage != null) View.VISIBLE else View.GONE
            more.isEnabled = true
        }

        more.setOnClickListener {
            val page = nextPage ?: return@setOnClickListener
            if (busy) return@setOnClickListener
            busy = true
            more.isEnabled = false
            more.text = "加载中…"
            io.execute {
                val result = runCatching { loadPage(page) }
                activity.runOnUiThread {
                    busy = false
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    result.onSuccess(::append).onFailure {
                        status.text = "加载失败，已加载的版本仍可查看"
                        status.setTextColor(activity.getColor(R.color.countdown_next))
                        more.text = "重试加载更早版本"
                        more.isEnabled = true
                    }
                }
            }
        }
        append(first)
        dialog = GlassDialog.show(activity, "更新日志", content = content, positive = "关闭", negative = null,
            fixedHeight = true, onDismissed = { details?.dismiss() })
        return dialog
    }
}
