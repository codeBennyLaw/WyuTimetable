package cn.wyu.timetable.ui

import android.app.Activity
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.wyu.timetable.R
import cn.wyu.timetable.update.ReleaseUpdates
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 启动检查与手动检查共用同一份更新信息。 */
object UpdatePrompt {
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun show(activity: Activity, update: ReleaseUpdates.Update, onDownload: () -> Unit) {
        var downloadRequested = false
        val published = update.publishedAt?.atZone(ZoneId.systemDefault())?.format(dateFormat) ?: "暂无"
        val notes = TextView(activity).apply {
            text = update.notes.trim().removePrefix("${update.version} 更新").trim().take(600)
                .ifBlank { "可以下载新版本了。" }
            textSize = 14f
            setTextColor(ContextCompat.getColor(activity, R.color.on_surface_muted))
        }
        GlassDialog.show(
            activity, "发现新版本",
            message = "最新版本：${update.version}\n更新时间：$published",
            content = notes,
            positive = "下载更新", onPositive = { downloadRequested = true }, negative = "稍后",
            onDismissed = { if (downloadRequested && !activity.isFinishing && !activity.isDestroyed) onDownload() }
        )
    }
}
