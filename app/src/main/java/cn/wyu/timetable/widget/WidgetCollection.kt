package cn.wyu.timetable.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import cn.wyu.timetable.R
import java.util.UUID

internal object WidgetCollection {
    fun publish(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        theme: WidgetTheme,
        service: Class<out RemoteViewsService>,
        items: List<WidgetData.Item>,
        title: String,
        meta: String,
        emptyText: String,
        agendaDate: String? = null
    ) {
        if (ids.isEmpty()) return
        val open = WidgetUpdater.openApp(context, agendaDate = agendaDate)
        val openRow = WidgetUpdater.openApp(context, forCollection = true)
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, theme.containerLayout).apply {
                bind(context, this, id, theme, items, service)
                setEmptyView(R.id.widget_list, R.id.widget_empty)
                setTextViewText(R.id.widget_empty, emptyText)
                setTextViewText(R.id.widget_title, title)
                setTextViewText(R.id.widget_meta, meta)
                setOnClickPendingIntent(R.id.widget_header, open)
                setOnClickPendingIntent(R.id.widget_empty, open)
                setPendingIntentTemplate(R.id.widget_list, openRow)
                theme.applyContainer(this)
            }
            manager.updateAppWidget(id, views)
        }
        if (Build.VERSION.SDK_INT < 31) manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
    }

    private fun bind(context: Context, container: RemoteViews, id: Int, theme: WidgetTheme,
             items: List<WidgetData.Item>, service: Class<out RemoteViewsService>) {
        if (Build.VERSION.SDK_INT >= 31) {
            // 外框和列表同包提交，不经过桌面的旧服务连接或行缓存。
            val collection = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(false)
                .setViewTypeCount(6) // 三种主题，每种最多使用分组与课程两种布局。
            items.forEachIndexed { index, item -> collection.addItem(index.toLong(), row(context, theme, item)) }
            container.setRemoteAdapter(R.id.widget_list, collection.build())
        } else {
            container.setRemoteAdapter(R.id.widget_list, serviceIntent(context, id, theme, items, service))
        }
    }

    fun serviceIntent(context: Context, id: Int, theme: WidgetTheme, items: List<WidgetData.Item>,
                      service: Class<out RemoteViewsService>): Intent = Intent(context, service).apply {
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        putExtra(WidgetData.EXTRA_SNAPSHOT, WidgetData.encodeSnapshot(items))
        theme.attachTo(this)
        // Extras 不参与 Intent 的连接身份比较；回到用过的主题也必须创建新连接。
        data = Uri.parse("wyutimetable://widget/${service.simpleName}/$id/${theme.key}/${UUID.randomUUID()}")
    }

    fun row(context: Context, theme: WidgetTheme, item: WidgetData.Item): RemoteViews = when (item) {
        is WidgetData.Item.Header -> RemoteViews(context.packageName, theme.headerLayout).apply {
            setTextViewText(R.id.widget_header_text, item.label)
            theme.applyHeader(this)
            setOnClickFillInIntent(R.id.widget_header_text, openDate(item.date))
        }
        is WidgetData.Item.CourseRow -> RemoteViews(context.packageName, theme.courseLayout).apply {
            setTextViewText(R.id.widget_course_when, item.labels.ifBlank { item.time })
            setTextViewText(R.id.widget_course_clock, item.clockRange)
            setViewVisibility(R.id.widget_course_clock, if (item.clockRange.isBlank()) View.GONE else View.VISIBLE)
            setTextViewText(R.id.widget_course_name, item.name)
            setTextViewText(R.id.widget_course_place, item.location)
            setViewVisibility(R.id.widget_course_place, if (item.location.isBlank()) View.GONE else View.VISIBLE)
            theme.applyCourse(this)
            setOnClickFillInIntent(R.id.widget_course_root, openDate(item.date))
        }
    }

    private fun openDate(date: String) = Intent().apply {
        if (date.isNotBlank()) {
            putExtra(WidgetUpdater.EXTRA_AGENDA_DATE, date)
            data = Uri.parse("wyutimetable://agenda/$date")
        }
    }
}
