package cn.wyu.timetable.widget

import android.content.res.Configuration
import android.content.res.Resources
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import android.widget.RemoteViewsService
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetThemeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before fun init() { AppCore.init(context) }

    @Test fun appModesKeepEverySurfaceAndLabelConsistentAcrossOppositeHostResources() {
        val saved = AppCore.prefs.themeMode
        try {
            for (appMode in listOf("light", "dark", "system")) for (hostNight in listOf(false, true)) {
                AppCore.prefs.themeMode = appMode
                instrumentation.runOnMainSync {
                    val config = Configuration(context.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            if (hostNight) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    }
                    val host = context.createConfigurationContext(config)
                    val night = if (appMode == "system") hostNight else appMode == "dark"
                    val expectedConfig = Configuration(config).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    }
                    val expected = context.createConfigurationContext(expectedConfig)
                    val (textColor, accentColor, mutedColor) = when (appMode) {
                        "light" -> Triple(R.color.widget_on_surface_light, R.color.widget_accent_light, R.color.widget_on_surface_muted_light)
                        "dark" -> Triple(R.color.widget_on_surface_dark, R.color.widget_accent_dark, R.color.widget_on_surface_muted_dark)
                        else -> Triple(R.color.on_surface, R.color.accent, R.color.on_surface_muted)
                    }
                    val palette = WidgetTheme.resolve(context)
                    val shell = RemoteViews(context.packageName, palette.containerLayout).apply(host, FrameLayout(host))
                    assertEquals(expected.getColor(textColor), shell.findViewById<TextView>(R.id.widget_title).currentTextColor)
                    assertEquals(expected.getColor(accentColor), shell.findViewById<TextView>(R.id.widget_meta).currentTextColor)
                    assertEquals(expected.getColor(mutedColor), shell.findViewById<TextView>(R.id.widget_empty).currentTextColor)
                    val background = sample(shell.findViewById(R.id.widget_root), Color.WHITE)
                    assertTrue("背景不能跟随相反的桌面模式", if (night) Color.red(background) < 100 else Color.red(background) > 200)
                    assertTrue(ColorUtils.calculateContrast(shell.findViewById<TextView>(R.id.widget_title).currentTextColor, background) >= 4.5)
                    val row = RemoteViews(context.packageName, palette.courseLayout).apply(host, FrameLayout(host))
                    listOf(R.id.widget_course_name to textColor,
                        R.id.widget_course_when to accentColor, R.id.widget_course_clock to mutedColor,
                        R.id.widget_course_place to mutedColor).forEach { (id, color) ->
                        assertEquals(expected.getColor(color), row.findViewById<TextView>(id).currentTextColor)
                    }
                    val card = sample(row.findViewById(R.id.widget_course_card), background)
                    assertTrue("列表卡片背景应与组件一致", if (night) Color.red(card) < 100 else Color.red(card) > 200)
                    val header = RemoteViews(context.packageName, palette.headerLayout).apply(host, FrameLayout(host)) as TextView
                    assertEquals(expected.getColor(accentColor), header.currentTextColor)
                }
            }
        } finally { AppCore.prefs.themeMode = saved }
    }

    @Test fun delayedCollectionKeepsTheThemeOfItsContainerEvenAfterPreferencesChange() {
        val saved = AppCore.prefs.themeMode
        try {
            for (service in listOf<RemoteViewsService>(WeekWidgetService(), UpcomingWidgetService())) {
                ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
                    .apply { isAccessible = true }.invoke(service, context)
                for (mode in listOf("light", "dark", "light", "dark", "system")) {
                    AppCore.prefs.themeMode = mode
                    val theme = WidgetTheme.resolve(context)
                    val items = listOf(WidgetData.Item.Header("明天"), WidgetData.Item.CourseRow("1-2节", "同步测试课程", "测试教室"))
                    val intent = WidgetCollection.serviceIntent(context, 1, theme, items, service.javaClass)
                    val next = WidgetCollection.serviceIntent(context, 1, theme, items, service.javaClass)
                    assertFalse("切回相同主题也不能复用旧连接", intent.filterEquals(next))
                    // 外框已经投递，桌面尚未绑定服务，此时用户又切了一次主题。
                    AppCore.prefs.themeMode = if (mode == "light") "dark" else "light"
                    val factory = service.onGetViewFactory(intent)
                    factory.onDataSetChanged()
                    assertEquals(items.size, factory.count)
                    assertEquals(theme.headerLayout, factory.getViewAt(0).layoutId)
                    assertEquals(theme.courseLayout, factory.getViewAt(1).layoutId)
                    AppCore.prefs.themeMode = mode
                    factory.onDataSetChanged()
                    assertEquals(theme.courseLayout, factory.getViewAt(1).layoutId)
                    factory.onDestroy()
                }
            }
        } finally { AppCore.prefs.themeMode = saved }
    }

    @Test fun repeatedThemeUpdatesRecolorExistingHierarchiesWithoutReinflatingThem() {
        val saved = AppCore.prefs.themeMode
        try {
            instrumentation.runOnMainSync {
                AppCore.prefs.themeMode = "light"
                val initial = WidgetTheme.resolve(context)
                val shell = RemoteViews(context.packageName, initial.containerLayout).apply(context, FrameLayout(context))
                val row = WidgetCollection.row(context, initial, WidgetData.Item.CourseRow("1-2节", "课程", "教室"))
                    .apply(context, FrameLayout(context))
                for (mode in listOf("dark", "light", "dark", "light", "dark")) {
                    AppCore.prefs.themeMode = mode
                    val theme = WidgetTheme.resolve(context)
                    RemoteViews(context.packageName, theme.containerLayout).apply { theme.applyContainer(this) }
                        .reapply(context, shell)
                    WidgetCollection.row(context, theme, WidgetData.Item.CourseRow("1-2节", "课程", "教室"))
                        .reapply(context, row)
                    val night = mode == "dark"
                    val expected = context.getColor(if (night) R.color.widget_on_surface_dark else R.color.widget_on_surface_light)
                    assertEquals(expected, shell.findViewById<TextView>(R.id.widget_title).currentTextColor)
                    assertEquals(expected, row.findViewById<TextView>(R.id.widget_course_name).currentTextColor)
                    val background = sample(shell.findViewById(R.id.widget_root), Color.WHITE)
                    val card = sample(row.findViewById(R.id.widget_course_card), background)
                    assertTrue(if (night) Color.red(background) < 120 && Color.red(card) < 120
                        else Color.red(background) > 200 && Color.red(card) > 200)
                }
            }
        } finally { AppCore.prefs.themeMode = saved }
    }

    @Test fun systemModeUsesSystemConfigurationEvenIfTheCallingContextHasTheOppositeTheme() {
        val saved = AppCore.prefs.themeMode
        try {
            AppCore.prefs.themeMode = "system"
            val night = (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val config = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (night) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
            }
            assertEquals(night, WidgetTheme.resolve(context.createConfigurationContext(config)).night)
        } finally { AppCore.prefs.themeMode = saved }
    }

    @Test fun narrowWidgetHeadersAndCourseRowsGrowWithLargeLauncherText() {
        val saved = AppCore.prefs.themeMode
        try {
            instrumentation.runOnMainSync {
                val host = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
                    fontScale = 2f
                })
                val density = host.resources.displayMetrics.density
                val width = View.MeasureSpec.makeMeasureSpec((200 * density).toInt(), View.MeasureSpec.EXACTLY)
                val naturalHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                for (mode in listOf("system", "light", "dark")) {
                    AppCore.prefs.themeMode = mode
                    val theme = WidgetTheme.resolve(context)
                    val shell = RemoteViews(context.packageName, theme.containerLayout).apply {
                        setTextViewText(R.id.widget_title, "本周完整课表")
                        setTextViewText(R.id.widget_meta, "12.04")
                    }.apply(host, FrameLayout(host))
                    shell.measure(width, View.MeasureSpec.makeMeasureSpec((230 * density).toInt(), View.MeasureSpec.EXACTLY))
                    val header = shell.findViewById<View>(R.id.widget_header)
                    val title = shell.findViewById<TextView>(R.id.widget_title)
                    assertEquals(2, title.lineCount)
                    assertTrue(title.measuredHeight <= header.measuredHeight)
                    assertTrue(header.measuredHeight > 36 * density)

                    val row = WidgetCollection.row(context, theme, WidgetData.Item.CourseRow("第1至第4节",
                        "操作系统", "综合实验大楼", clockRange = "08:15–11:45")).apply(host, FrameLayout(host))
                    row.measure(width, naturalHeight)
                    val card = row.findViewById<View>(R.id.widget_course_card)
                    val clock = row.findViewById<TextView>(R.id.widget_course_clock)
                    val period = row.findViewById<TextView>(R.id.widget_course_when)
                    assertTrue(clock.measuredHeight + period.measuredHeight + card.paddingTop + card.paddingBottom <= card.measuredHeight)
                    assertTrue(card.measuredHeight > 54 * density)
                }
            }
        } finally { AppCore.prefs.themeMode = saved }
    }

    private fun sample(view: View, backdrop: Int): Int {
        val bitmap = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(backdrop)
        view.background.setBounds(0, 0, bitmap.width, bitmap.height)
        view.background.draw(canvas)
        val pixel = bitmap.getPixel(120, 80)
        bitmap.recycle()
        return pixel
    }
}
