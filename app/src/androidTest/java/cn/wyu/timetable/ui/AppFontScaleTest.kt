package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.Course
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.TimetableApplication
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.ui.timetable.TimetableGridView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import cn.wyu.timetable.ui.timetable.WeekPager
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 覆盖独立字号配置、真实滑条输入及压缩后的课卡命中。 */
@RunWith(AndroidJUnit4::class)
class AppFontScaleTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private lateinit var systemScale: String
    private lateinit var animationScale: String

    @Before fun setUp() {
        systemScale = shell("settings get system font_scale").trim()
        animationScale = shell("settings get global animator_duration_scale").trim()
        shell("settings put global animator_duration_scale 1.0")
        main {
            listOf("appFontPercent", "themeMode", "animationDurationMillis", "examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            AppCore.prefs.appFontPercent = 100
            AppCore.prefs.animationDurationMillis = 300
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        shell("settings put system font_scale 1.0")
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        Thread.sleep(650L)
    }

    @After fun tearDown() {
        main {
            activity.finish()
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            TimetableApplication.applyTheme(AppCore.prefs.themeMode)
        }
        shell(if (systemScale == "null") "settings delete system font_scale"
            else "settings put system font_scale $systemScale")
        shell(if (animationScale == "null") "settings delete global animator_duration_scale"
            else "settings put global animator_duration_scale $animationScale")
    }

    @Test fun systemFontChangesLeavePageCanvasAndDialogsAtTheAppSize() {
        var headingSize = 0f
        var rowHeight = 0f
        main {
            val page = field(activity, "timetablePage")!!
            headingSize = (field(page, "weekLine") as TextView).textSize
            rowHeight = field((field(page, "pager") as WeekPager).currentGrid, "rowHeight") as Float
        }
        for (scale in listOf(2f, 0.85f)) {
            shell("settings put system font_scale $scale")
            Thread.sleep(900L)
            resumed()
            main {
                assertEquals(1f, activity.resources.configuration.fontScale, 0f)
                val page = field(activity, "timetablePage")!!
                assertEquals(headingSize, (field(page, "weekLine") as TextView).textSize, 0.01f)
                assertEquals(rowHeight, field((field(page, "pager") as WeekPager).currentGrid, "rowHeight") as Float, 0.01f)
                val dialog = GlassDialog.show(activity, title = "字号预览", message = "示例文字", positive = "完成")
                assertEquals(1f, dialog.context.resources.configuration.fontScale, 0f)
                val message = text(dialog.window!!.decorView, "示例文字")!!
                val expected = 14f * activity.resources.displayMetrics.density
                assertEquals(expected, message.textSize, 0.01f)
                dialog.dismiss()
            }
        }
    }

    @Test fun appTextUsesItsOwnScaleEvenInContextsWithDifferentSystemFontMetrics() {
        main {
            for (systemFontScale in listOf(.85f, 2f)) {
                val configuration = Configuration(activity.resources.configuration).apply { fontScale = systemFontScale }
                val context = activity.createConfigurationContext(configuration)
                assertEquals(systemFontScale, context.resources.configuration.fontScale, 0f)
                val density = context.resources.displayMetrics.density
                for (percent in listOf(100, 130)) {
                    AppCore.prefs.appFontPercent = percent
                    val pixelsPerUnit = density * (percent / 100f)
                    val label = TextView(context).apply { setAppTextSize(16f) }
                    assertEquals(16f * pixelsPerUnit, label.textSize, .01f)
                    val input = android.widget.EditText(context).apply { Widgets.styleField(this) }
                    assertEquals(15f * pixelsPerUnit, input.textSize, .01f)
                    val dockLabel = TextView(context).apply { setAppAutoSize(10..15) }
                    assertEquals((15f * pixelsPerUnit).roundToInt(), dockLabel.autoSizeMaxTextSize)
                    val grid = TimetableGridView(context)
                    val header = field(grid, "headerPaint") as android.graphics.Paint
                    assertEquals(13f * pixelsPerUnit, header.textSize, .01f)
                }
            }
        }
    }

    @Test fun legacyFontPreferenceIsCappedAtTheCurrentSliderMaximum() {
        val previous = activity
        main {
            AppCore.prefs.putInt("appFontPercent", 150)
            activity.recreate()
        }
        awaitRecreated(previous)
        main {
            assertEquals(130, AppCore.prefs.appFontPercent)
            assertEquals(1.3f, activity.resources.configuration.fontScale, 0f)
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            val settings = field(activity, "settingsPage") as SettingsPage
            val slider = field(field(settings, "appearance")!!, "fontSizeSlider") as GlassSeekBar
            assertEquals(10, slider.max)
            assertEquals(slider.max, slider.progress)
            assertEquals("应用字号：130%", (field(field(settings, "appearance")!!, "fontSizeLabel") as TextView).text.toString())
        }
    }

    @Test fun sliderAboveThemeButtonsPreviewsThenAppliesAndKeepsSizeAfterThemeAndRecreation() {
        lateinit var settings: SettingsPage
        lateinit var input: SeekBar
        var oldPreview = 0f
        val previewFrames = mutableListOf<Float>()
        lateinit var preview: TextView
        val previewObserver = ViewTreeObserver.OnPreDrawListener {
            previewFrames += preview.textSize
            true
        }
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            settings = field(activity, "settingsPage") as SettingsPage
            val slider = field(field(settings, "appearance")!!, "fontSizeSlider") as GlassSeekBar
            input = field(slider, "input") as SeekBar
            preview = field(field(settings, "appearance")!!, "fontSizePreview") as TextView
            oldPreview = preview.textSize
            preview.viewTreeObserver.addOnPreDrawListener(previewObserver)
        }
        Thread.sleep(250L)
        main { (text(settings, "个性化")!!.parent as View).performClick() }
        Thread.sleep(300L)
        main {
            val slider = field(field(settings, "appearance")!!, "fontSizeSlider") as View
            slider.requestRectangleOnScreen(android.graphics.Rect(0, 0, slider.width, slider.height), true)
        }
        Thread.sleep(100L)
        val origin = IntArray(2)
        var startX = 0f
        var endX = 0f
        var y = 0f
        main {
            input.getLocationOnScreen(origin)
            startX = origin[0] + input.width * 4f / input.max
            endX = origin[0] + input.width * 9f / input.max
            y = origin[1] + input.height / 2f
            val themeY = IntArray(2)
            text(settings, "浅色")!!.getLocationOnScreen(themeY)
            assertTrue("字号滑条应在主题按钮上方", origin[1] + input.height <= themeY[1])
        }
        val down = SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, startX, y)
        instrumentation.waitForIdleSync()
        Thread.sleep(32L)
        pointer(down, MotionEvent.ACTION_MOVE, endX, y)
        Thread.sleep(150L)
        main {
            assertEquals(100, AppCore.prefs.appFontPercent)
            assertEquals(9, input.progress)
            assertTrue((field(field(settings, "appearance")!!, "fontSizeLabel") as TextView).text.contains("125%"))
            assertTrue((field(field(settings, "appearance")!!, "fontSizePreview") as TextView).textSize > oldPreview)
            val target = AppFontScale.textSizePx(activity, 16f, 125)
            assertTrue("预览应经过中间字号，不能直接跳到目标", previewFrames.any {
                it > oldPreview + 0.01f && it < target - 0.01f
            })
            preview.viewTreeObserver.removeOnPreDrawListener(previewObserver)
        }
        val old = activity
        val appliedSizes = mutableListOf<Float>()
        val sliderPositions = mutableListOf<Int>()
        val alphas = mutableListOf<Float>()
        lateinit var label: TextView
        var originalSize = 0f
        val root = field(old, "rootView") as View
        val sizeObserver = ViewTreeObserver.OnPreDrawListener {
            appliedSizes += label.textSize
            alphas += root.alpha
            input.getLocationOnScreen(origin)
            sliderPositions += origin[1]
            true
        }
        main {
            label = field(field(settings, "appearance")!!, "fontSizeLabel") as TextView
            originalSize = label.textSize
            root.viewTreeObserver.addOnPreDrawListener(sizeObserver)
        }
        try {
            pointer(down, MotionEvent.ACTION_UP, endX, y)
            Thread.sleep(650L)
            resumed()
            main {
                assertSame("调字号不能重建页面", old, activity)
                assertSame(settings, field(activity, "settingsPage"))
                val target = AppFontScale.textSizePx(activity, 13f, 125)
                assertTrue("正文应连续缩放，不能直接切换字号", appliedSizes.any {
                    it > originalSize + 0.01f && it < target - 0.01f
                })
                assertEquals(target, label.textSize, 0.01f)
                assertTrue("不能用页面透明度动画替代字号缩放", alphas.isNotEmpty() && alphas.all { it == 1f })
                assertTrue("字号变化时滑条应固定在原处", sliderPositions.max() - sliderPositions.min() <= 2)
                val page = field(activity, "timetablePage")!!
                val grid = (field(page, "pager") as WeekPager).currentGrid
                assertEquals(AppFontScale.textSizePx(activity, 13f, 125),
                    (field(grid, "headerPaint") as android.graphics.Paint).textSize, 0.01f)
                val dialog = GlassDialog.show(activity, "字号预览", message = "原位缩放", positive = "完成")
                assertEquals(1.25f, dialog.context.resources.configuration.fontScale, 0f)
                assertEquals(AppFontScale.textSizePx(activity, 14f, 125),
                    text(dialog.window!!.decorView, "原位缩放")!!.textSize, 0.01f)
                dialog.dismiss()
            }
        } finally {
            main { if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnPreDrawListener(sizeObserver) }
        }
        main {
            assertEquals(125, AppCore.prefs.appFontPercent)
            assertEquals(1.25f, activity.resources.configuration.fontScale, 0f)
            assertEquals(BottomPillBar.Tab.SETTINGS, field(activity, "tab"))
            settings = field(activity, "settingsPage") as SettingsPage
            assertEquals(9, (field(field(settings, "appearance")!!, "fontSizeSlider") as GlassSeekBar).progress)
            assertTrue("应用字号后保留设置页滚动位置", settings.scrollY > 0)
            AppCore.db.readableDatabase.rawQuery("SELECT value FROM app_prefs WHERE key = 'appFontPercent'", null).use {
                assertTrue(it.moveToFirst()); assertEquals("125", it.getString(0))
            }
            text(settings, "深色")!!.performClick()
        }
        Thread.sleep(900L)
        main {
            assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_YES,
                activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
        }
        shell("settings put system font_scale 2.0")
        Thread.sleep(900L)
        resumed()
        main { assertEquals(1.25f, activity.resources.configuration.fontScale, 0f) }
        val themed = activity
        main { activity.recreate() }
        awaitRecreated(themed)
        main {
            assertEquals(1.25f, activity.resources.configuration.fontScale, 0f)
            val restored = field(activity, "settingsPage") as SettingsPage
            assertEquals(9, (field(field(restored, "appearance")!!, "fontSizeSlider") as GlassSeekBar).progress)
        }
    }

    @Test fun disabledAnimationsApplyKeyboardFontChangesWithoutLeavingThePageTransparent() {
        shell("settings put global animator_duration_scale 0")
        Thread.sleep(500L)
        val old = activity
        main {
            assertFalse(ValueAnimator.areAnimatorsEnabled())
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            val page = field(activity, "settingsPage") as SettingsPage
            (text(page, "个性化")!!.parent as View).performClick()
            val input = field(field(field(page, "appearance")!!, "fontSizeSlider")!!, "input") as SeekBar
            input.requestFocus()
            input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
            input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT))
        }
        Thread.sleep(400L)
        resumed()
        main {
            assertSame(old, activity)
            assertEquals(105, AppCore.prefs.appFontPercent)
            assertEquals(1.05f, activity.resources.configuration.fontScale, 0f)
            assertEquals(1f, (field(activity, "rootView") as View).alpha, 0f)
            val page = field(activity, "settingsPage") as SettingsPage
            assertEquals(AppFontScale.textSizePx(activity, 16f, 105),
                (field(field(page, "appearance")!!, "fontSizePreview") as TextView).textSize, 0.01f)
        }
    }

    @Test fun rapidFontReversalsKeepPageInputAndReturnToTheOriginalSize() {
        val original = activity
        lateinit var page: SettingsPage
        lateinit var input: SeekBar
        lateinit var label: TextView
        lateinit var username: android.widget.EditText
        var originalSize = 0f
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            page = field(activity, "settingsPage") as SettingsPage
            (text(page, "个性化")!!.parent as View).performClick()
            input = field(field(field(page, "appearance")!!, "fontSizeSlider")!!, "input") as SeekBar
            label = field(field(page, "appearance")!!, "fontSizeLabel") as TextView
            username = field(page, "username") as android.widget.EditText
            username.setText("字号缩放时保留尚未提交的输入")
            originalSize = label.textSize
            input.requestFocus()
        }
        fun change(key: Int, times: Int) = main {
            repeat(times) {
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
        }
        change(KeyEvent.KEYCODE_DPAD_RIGHT, 10)
        Thread.sleep(80L)
        change(KeyEvent.KEYCODE_DPAD_LEFT, input.max)
        Thread.sleep(80L)
        change(KeyEvent.KEYCODE_DPAD_RIGHT, 4)
        Thread.sleep(650L)
        resumed()
        main {
            assertSame(original, activity)
            assertSame(page, field(activity, "settingsPage"))
            assertEquals("字号缩放时保留尚未提交的输入", username.text.toString())
            assertEquals(100, AppCore.prefs.appFontPercent)
            assertEquals(1f, activity.resources.configuration.fontScale, 0f)
            assertEquals(originalSize, label.textSize, 0.01f)
            val timetable = field(activity, "timetablePage")!!
            val grid = (field(timetable, "pager") as WeekPager).currentGrid
            assertEquals(AppFontScale.textSizePx(activity, 13f, 100),
                (field(grid, "headerPaint") as android.graphics.Paint).textSize, 0.01f)
        }
    }

    @Test fun compressedCardsKeepTheirWidthAndUseTheNewRectsForTaps() {
        main {
            val grid = TimetableGridView(activity)
            val courses = listOf(Course(1, 1, 2, "软件工程", "教师", "北主楼101"),
                Course(2, 4, 4, "实验", "", "实验室"), Course(3, 5, 8, "课程", "", ""))
            grid.setCourses(courses)
            grid.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            grid.layout(0, 0, grid.measuredWidth, grid.measuredHeight)
            val density = activity.resources.displayMetrics.density
            val hits = field(grid, "cardHits") as List<*>
            var clicked: Course? = null
            grid.onCourseClick = { clicked = it }
            hits.forEachIndexed { index, hit ->
                val rect = field(hit!!, "rect") as RectF
                val periods = courses[index].periodEnd - courses[index].periodStart + 1
                assertEquals((periods * 86f - 6f) * density * 0.875f, rect.height(), 0.01f)
                assertEquals((field(grid, "dayWidth") as Float) - 6f * density, rect.width(), 0.01f)
                val now = SystemClock.uptimeMillis()
                listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
                    MotionEvent.obtain(now, now, action, rect.centerX(), rect.centerY(), 0).also {
                        grid.dispatchTouchEvent(it); it.recycle()
                    }
                }
                assertEquals(courses[index].name, clicked?.name)
            }
        }
    }

    @Test fun animationSpeedSliderSavesNineTouchPositionsAndKeyboardChangesAcrossRestart() {
        var settings = openPersonalization()
        var slider = field(field(settings, "appearance")!!, "animationSpeedSlider") as GlassSeekBar
        var input = field(slider, "input") as SeekBar
        main {
            assertEquals(8, input.max)
            assertEquals(4, input.progress)
            assertTrue(slider.showSteps)
            assertTrue(slider.height >= Glass.dp(activity, 48))
            val theme = IntArray(2).also { text(settings, "浅色")!!.getLocationOnScreen(it) }
            val label = IntArray(2).also { (field(field(settings, "appearance")!!, "animationSpeedLabel") as TextView).getLocationOnScreen(it) }
            assertTrue("动画速度位于深浅模式下方", label[1] >= theme[1] + text(settings, "浅色")!!.height)
        }
        val dragPoint = IntArray(2)
        var dragWidth = 0
        var dragY = 0f
        main { input.getLocationOnScreen(dragPoint); dragWidth = input.width; dragY = dragPoint[1] + input.height / 2f }
        val dragStart = SystemClock.uptimeMillis()
        pointer(dragStart, MotionEvent.ACTION_DOWN, dragPoint[0] + dragWidth / 2f, dragY)
        pointer(dragStart, MotionEvent.ACTION_MOVE, dragPoint[0] + dragWidth * .75f, dragY)
        waitUntil { input.progress == 6 && text(settings, "动画速度：400ms") != null }
        main { assertEquals("拖动中只预览", 300, AppCore.prefs.animationDurationMillis) }
        pointer(dragStart, MotionEvent.ACTION_UP, dragPoint[0] + dragWidth * .75f, dragY)
        waitUntil { AppCore.prefs.animationDurationMillis == 400 }
        for (index in listOf(8) + (0..8)) {
            val point = IntArray(2)
            var x = 0f; var y = 0f
            main { input.getLocationOnScreen(point); x = point[0] + 1f + (input.width - 2f) * index / 8f; y = point[1] + input.height / 2f }
            val down = SystemClock.uptimeMillis()
            pointer(down, MotionEvent.ACTION_DOWN, x, y)
            pointer(down, MotionEvent.ACTION_UP, x, y)
            waitUntil {
                AppCore.prefs.animationDurationMillis == 100 + index * 50 &&
                    text(settings, "动画速度：${100 + index * 50}ms") != null
            }
        }
        main {
            input.requestFocus()
            input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
            input.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT))
            assertEquals(450, AppCore.prefs.animationDurationMillis)
            assertEquals("动画速度：450ms", input.contentDescription.toString())
            activity.finish()
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        settings = openPersonalization()
        slider = field(field(settings, "appearance")!!, "animationSpeedSlider") as GlassSeekBar
        input = field(slider, "input") as SeekBar
        main { assertEquals(7, input.progress); assertNotNull(text(settings, "动画速度：450ms")) }
    }

    @Test fun rapidThemeReversalSettlesOnTheLastSelectedMode() {
        val settings = openPersonalization()
        fun select(night: Boolean) {
            text(settings, if (night) "深色" else "浅色")!!.performClick()
        }
        for (night in listOf(true, false)) {
            main { select(!night) }
            waitUntil { field(activity, "themeAnimator") == null }
            main {
                select(night)
                assertTrue((field(activity, "themeAnimator") as ValueAnimator).isRunning)
                select(!night)
                select(night)
            }
            assertSettingsThemeSettled(settings, night)
        }
    }

    @Test fun configurationChangesRespectAnExplicitTheme() {
        val settings = openPersonalization()
        for (night in listOf(true, false)) {
            main { text(settings, if (night) "深色" else "浅色")!!.performClick() }
            assertSettingsThemeSettled(settings, night)
            main {
                val opposite = if (night) Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
                activity.onConfigurationChanged(Configuration(activity.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or opposite
                })
            }
            assertSettingsThemeSettled(settings, night)
        }
    }

    @Test fun followSystemUpdatesExistingSettingsWhenSystemNightModeChanges() {
        val original = shell("cmd uimode night").substringAfter("Night mode: ").trim()
        val settings = openPersonalization()
        try {
            main { text(settings, "跟随系统")!!.performClick() }
            for (night in listOf(true, false)) {
                val value = if (night) "yes" else "no"
                shell("cmd uimode night $value")
                waitUntil {
                    field(activity, "themeAnimator") == null && field(activity, "displayedNight") == night
                }
                assertSettingsThemeSettled(settings, night, "跟随系统")
            }
        } finally {
            shell("cmd uimode night $original")
        }
    }

    private fun assertSettingsThemeSettled(settings: SettingsPage, night: Boolean,
        label: String = if (night) "深色" else "浅色") {
        waitUntil { field(activity, "themeAnimator") == null }
        main {
            assertSame(settings, field(activity, "settingsPage"))
            assertTrue(text(settings, label)!!.isSelected)
            val palette = ThemePalette(activity)
            val root = field(activity, "rootView") as View
            val card = text(settings, "个性化")!!.parent.parent as View
            assertEquals("背景应与当前勾选的主题一致", palette.color(R.color.app_bg, 1f, night, night),
                (root.background as ColorDrawable).color)
            assertEquals("已展开的卡片应与当前主题一致", palette.color(R.color.surface, 1f, night, night),
                (card.background as GradientDrawable).color?.defaultColor)
        }
    }

    @Test fun personalizationLayoutRemainsReadableInBothThemesAndLargeAppText() {
        for (mode in listOf("light", "dark")) for (font in listOf(100, PrefsRepository.MAX_FONT_PERCENT)) {
            main {
                activity.finish()
                AppCore.prefs.themeMode = mode
                AppCore.prefs.appFontPercent = font
                TimetableApplication.applyTheme(mode)
            }
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            val settings = openPersonalization()
            main {
                val label = field(field(settings, "appearance")!!, "animationSpeedLabel") as TextView
                val slider = field(field(settings, "appearance")!!, "animationSpeedSlider") as GlassSeekBar
                assertTrue(label.width > 0 && label.layout.getLineBottom(label.lineCount - 1) <= label.height)
                val bounds = android.graphics.Rect()
                assertTrue(slider.getGlobalVisibleRect(bounds))
                assertEquals("新滑条完整留在清晰可操作区", slider.height, bounds.height())
                assertTrue("滑条不超出个性化容器", slider.right <= (slider.parent as View).width)
                val options = listOf("浅色", "深色", "跟随系统").map { requireNotNull(text(settings, it)) }
                val selected = options.single { it.isSelected }
                assertEquals(if (mode == "light") "浅色" else "深色", selected.text)
                assertEquals("当前主题", androidx.core.view.ViewCompat.getStateDescription(selected))
                assertTrue(options.all { it.compoundDrawablesRelative.first()?.bounds?.width() == Glass.dp(activity, 12) })
                val frames = options.map { it.parent as View }.sortedBy { it.left }
                val row = frames.first().parent as View
                assertEquals(row.paddingLeft, frames.first().left)
                assertEquals(row.width - row.paddingRight, frames.last().right)
                assertEquals(1, frames.map { it.top to it.height }.distinct().size)
                assertTrue(frames.maxOf { it.width } - frames.minOf { it.width } <= 1)
                options.forEach { option ->
                    val layout = option.layout
                    assertEquals(option.text.length, layout.getLineEnd(layout.lineCount - 1))
                    assertTrue((0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 })
                    assertTrue(layout.height + option.compoundPaddingTop + option.compoundPaddingBottom <= option.height)
                }
                val footer = listOf("versionFooter", "checkUpdatesButton", "releaseNotesButton")
                    .map { field(settings, it) as TextView }
                val textGaps = footer.zipWithNext { before, after ->
                    val left = IntArray(2).also(after::getLocationInWindow)[0]
                    val right = IntArray(2).also(before::getLocationInWindow)[0] + before.width
                    left + after.paddingLeft - (right - before.paddingRight)
                }
                val spacing = Glass.dp(activity, 8) + 2 * Glass.dp(activity, 4)
                assertEquals(listOf(spacing, spacing), textGaps)
            }
            instrumentation.uiAutomation.takeScreenshot()!!.let { bitmap ->
                try { java.io.File(activity.getExternalFilesDir(null), "410-personalization-$mode-$font.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                } } finally { bitmap.recycle() }
            }
        }
    }

    @Test fun longSwitchLabelCanWrapWithoutEnteringTheSwitchTarget() = main {
        AppCore.prefs.appFontPercent = PrefsRepository.MAX_FONT_PERCENT
        val toggle = GlassSwitch(activity, "允许在课程开始之前显示课表提醒")
        toggle.measure(View.MeasureSpec.makeMeasureSpec(Glass.dp(activity, 180), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        toggle.layout(0, 0, toggle.measuredWidth, toggle.measuredHeight)
        val label = field(toggle, "labelView") as TextView
        val input = field(toggle, "input") as View
        assertTrue(label.lineCount > 1)
        assertTrue(label.layout.height + label.paddingTop + label.paddingBottom <= toggle.height)
        assertTrue(label.right < input.left)
        assertTrue(input.height >= Glass.dp(activity, 44))
    }

    private fun openPersonalization(): SettingsPage {
        lateinit var settings: SettingsPage
        main { (field(activity, "pill") as BottomPillBar).onTab!!(BottomPillBar.Tab.SETTINGS) }
        waitUntil { field(activity, "settingsPage")?.let { (it as View).width > 0 && it.alpha == 1f } == true }
        main {
            settings = field(activity, "settingsPage") as SettingsPage
            (text(settings, "个性化")!!.parent as View).performClick()
        }
        waitUntil {
            val slider = field(field(settings, "appearance")!!, "animationSpeedSlider") as View
            slider.isShown && slider.height > 0 && (slider.parent as View).alpha == 1f
        }
        main {
            val card = text(settings, "个性化")!!.parent.parent as View
            settings.scrollTo(0, (card.top - Glass.dp(activity, 80)).coerceAtLeast(0))
        }
        Thread.sleep(150)
        return settings
    }

    private fun waitUntil(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < until) {
            var done = false; main { done = condition() }
            if (done) return
            Thread.sleep(16)
        }
        fail("等待个性化设置超时")
    }

    private fun pointer(down: Long, action: Int, x: Float, y: Float) {
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).also {
            it.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(it)
            it.recycle()
        }
    }

    private fun resumed() = main {
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<MainActivity>().firstOrNull()?.let { activity = it }
    }

    private fun awaitRecreated(old: MainActivity) {
        val until = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < until) {
            resumed()
            if (activity !== old) { Thread.sleep(300L); return }
            Thread.sleep(50L)
        }
        fail("字号调整后页面未重建")
    }

    private fun text(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) text(view.getChildAt(i), value)?.let { return it }
        return null
    }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
