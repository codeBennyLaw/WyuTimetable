package cn.wyu.timetable.widget

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetThemeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun fixedAppModesOverrideOppositeHostResourcesForEveryWidgetSurfaceAndLabel() {
        val saved = AppCore.prefs.themeMode
        try {
            for (appMode in listOf("light", "dark")) for (hostNight in listOf(false, true)) {
                AppCore.prefs.themeMode = appMode
                instrumentation.runOnMainSync {
                    val config = Configuration(context.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            if (hostNight) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    }
                    val host = context.createConfigurationContext(config)
                    val night = appMode == "dark"
                    val expectedConfig = Configuration(config).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                            if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                    }
                    val expected = context.createConfigurationContext(expectedConfig)
                    val palette = WidgetTheme.resolve(context)
                    val shell = RemoteViews(context.packageName, palette.containerLayout).apply {
                        palette.applyContainer(this)
                    }.apply(host, FrameLayout(host))
                    assertEquals(expected.getColor(R.color.on_surface), shell.findViewById<TextView>(R.id.widget_title).currentTextColor)
                    assertEquals(expected.getColor(R.color.accent), shell.findViewById<TextView>(R.id.widget_meta).currentTextColor)
                    assertEquals(expected.getColor(R.color.on_surface_muted), shell.findViewById<TextView>(R.id.widget_empty).currentTextColor)
                    val background = sample(shell.findViewById(R.id.widget_root), Color.WHITE)
                    assertTrue("背景不能跟随相反的桌面模式", if (night) Color.red(background) < 100 else Color.red(background) > 200)
                    assertTrue(ColorUtils.calculateContrast(shell.findViewById<TextView>(R.id.widget_title).currentTextColor, background) >= 4.5)
                    val row = RemoteViews(context.packageName, palette.courseLayout).apply {
                        palette.applyCourse(this)
                    }.apply(host, FrameLayout(host))
                    listOf(R.id.widget_course_name to R.color.on_surface,
                        R.id.widget_course_when to R.color.accent, R.id.widget_course_clock to R.color.on_surface_muted,
                        R.id.widget_course_place to R.color.on_surface_muted).forEach { (id, color) ->
                        assertEquals(expected.getColor(color), row.findViewById<TextView>(id).currentTextColor)
                    }
                    val card = sample(row.findViewById(R.id.widget_course_card), background)
                    assertTrue("列表卡片背景应与组件一致", if (night) Color.red(card) < 100 else Color.red(card) > 200)
                    val header = RemoteViews(context.packageName, palette.headerLayout).apply {
                        palette.applyHeader(this)
                    }.apply(host, FrameLayout(host)) as TextView
                    assertEquals(expected.getColor(R.color.accent), header.currentTextColor)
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
