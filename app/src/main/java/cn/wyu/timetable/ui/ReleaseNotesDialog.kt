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
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** 目录只展示版本；点开一个版本才创建它的 Markdown 视图。 */
internal object ReleaseNotesDialog {
    fun show(activity: Activity, first: ReleaseUpdates.NotesPage, io: Executor,
        origin: DialogOrigin? = DialogOrigin.current,
        loadPage: (Int) -> ReleaseUpdates.NotesPage = { ReleaseUpdates.releaseNotes(it) }): Dialog {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            minimumWidth = (activity.resources.displayMetrics.widthPixels * .92f).toInt() - Glass.dp(activity, 40)
        }
        val rows = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val status = TextView(activity).apply {
            textSize = 13f
            setTextColor(activity.getColor(R.color.on_surface_muted))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        content.addView(status)
        content.addView(rows)
        val retry = Button(activity).apply {
            Widgets.styleButton(this)
            minHeight = Glass.dp(activity, 48)
            text = "重试加载"
            visibility = View.GONE
        }
        content.addView(retry, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 12) })
        val seen = mutableSetOf<String>()
        var nextPage = first.nextPage
        var busy = false
        val closed = AtomicBoolean(false)
        var details: Dialog? = null
        lateinit var dialog: Dialog

        fun append(page: ReleaseUpdates.NotesPage) {
            page.notes.forEach { release ->
                val key = if (release.id > 0) "id:${release.id}" else "tag:${release.version}"
                if (!seen.add(key)) return@forEach
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(Glass.dp(activity, 14), Glass.dp(activity, 6), Glass.dp(activity, 14), Glass.dp(activity, 6))
                    setBackgroundResource(R.drawable.glass_row)
                    minimumHeight = Glass.dp(activity, 48)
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
                    text = release.version + badge + " ›"
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(activity.getColor(R.color.on_surface))
                })
                row.addView(TextView(activity).apply {
                    text = ReleaseTime.format(release.publishedAt)
                    textSize = 12f
                    setTextColor(activity.getColor(R.color.on_surface_muted))
                })
                row.setOnDialogClickListener {
                    if (details?.isShowing == true) return@setOnDialogClickListener
                    it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    details = GlassDialog.show(activity, "${release.version} 更新日志",
                        message = "发布时间：${ReleaseTime.format(release.publishedAt)}",
                        content = ReleaseMarkdown.create(activity, release.notes).apply {
                            minimumWidth = content.minimumWidth
                        }, positive = "关闭", negative = null, fixedHeight = true)
                }
                AnchoredTouch.install(row, cornerDp = 14)
                rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Glass.dp(activity, 8) })
            }
            nextPage = page.nextPage
            status.text = when {
                nextPage != null -> "正在加载全部版本…（已加载 ${seen.size} 个）"
                seen.isEmpty() -> "暂无更新日志"
                else -> "共 ${seen.size} 个版本 · 点选查看更新说明"
            }
            status.setTextColor(activity.getColor(R.color.on_surface_muted))
            retry.visibility = View.GONE
        }

        fun loadRemaining() {
            val page = nextPage ?: return
            if (busy || closed.get()) return
            busy = true
            retry.visibility = View.GONE
            status.text = "正在加载全部版本…（已加载 ${seen.size} 个）"
            status.setTextColor(activity.getColor(R.color.on_surface_muted))
            io.execute {
                if (closed.get()) return@execute
                val result = runCatching { loadPage(page) }
                activity.runOnUiThread {
                    busy = false
                    if (closed.get() || !dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    result.onSuccess {
                        append(it)
                        loadRemaining()
                    }.onFailure {
                        status.text = "加载失败，已加载的版本仍可查看"
                        status.setTextColor(activity.getColor(R.color.countdown_next))
                        retry.visibility = View.VISIBLE
                    }
                }
            }
        }
        retry.setOnDialogClickListener { loadRemaining() }
        append(first)
        dialog = GlassDialog.show(activity, "更新日志", content = content, origin = origin, positive = "关闭", negative = null,
            fixedHeight = true, onDismissed = { closed.set(true); details?.dismiss() })
        loadRemaining()
        return dialog
    }
}
