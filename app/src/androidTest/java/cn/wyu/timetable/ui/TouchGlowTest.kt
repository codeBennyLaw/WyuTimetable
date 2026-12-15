package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import cn.wyu.timetable.TimetableApplication
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.GlassActionFrame
import cn.wyu.timetable.ui.dialog.GlassDialog

@RunWith(AndroidJUnit4::class)
class TouchGlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private var dialog: Dialog? = null
    private val saved = mutableMapOf<String, String>()

    @Before fun setUp() {
        main {
            listOf("themeMode", "examCheckedDate", "scheduleCheckedDate").forEach { saved[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() = main {
        dialog?.dismiss()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        activity.finish()
        TimetableApplication.applyTheme(AppCore.prefs.themeMode)
        AgendaPage.discardPrewarm()
    }

    @Test fun glowIsBroadAndContinuouslyFadesAwayFromTheFingerIncludingOutsideTheButton() {
        lateinit var view: View
        lateinit var glow: TouchGlow
        main {
            view = View(activity).apply { layout(0, 0, dp(240), dp(64)) }
            glow = TouchGlow(view, 24)
            glow.show(dp(80).toFloat(), dp(32).toFloat())
        }
        Thread.sleep(160)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        fun alpha(x: Int) = Color.alpha(bitmap.getPixel(dp(x), dp(32)))
        main {
            glow.draw(Canvas(bitmap))
            assertTrue("触点中心最亮", alpha(80) >= 70)
            val profile = listOf(80, 110, 140, 170, 200).map(::alpha)
            assertTrue("光圈向外持续衰减: $profile", profile.zipWithNext().all { (a, b) -> a > b })
            assertTrue("遮住中心后60dp处仍有可见光带", alpha(140) >= 30)
            assertTrue("外侧90dp处仍有柔和衰减", alpha(170) > 10)
            assertEquals("远端保持透明，不能整块发光", 0, alpha(230))
            assertEquals("圆角外不绘制光圈", 0, Color.alpha(bitmap.getPixel(0, 0)))
            bitmap.eraseColor(Color.TRANSPARENT)
            glow.move(dp(-24).toFloat(), dp(32).toFloat())
            glow.draw(Canvas(bitmap))
            val outsideCenter = alpha(0)
            assertTrue("移出边界后中心继续跟手，不固定在边缘", outsideCenter in 1..79)
            assertEquals("光圈经过圆角时仍按轮廓裁切", 0, Color.alpha(bitmap.getPixel(0, 0)))
            assertEquals(0, alpha(180))
            glow.reset()
            bitmap.eraseColor(Color.TRANSPARENT)
            glow.draw(Canvas(bitmap))
            assertEquals("取消或卸载后不残留高光", 0, alpha(0))
            bitmap.recycle()
        }
    }

    @Test fun actualButtonsLightOnlyAroundTheFingerFollowDraggingAndFadeAfterReleaseInBothThemes() {
        for ((mode, ripple) in listOf("light" to false, "dark" to false, "light" to true, "dark" to true)) {
            val label = "$mode-${if (ripple) "row" else "button"}"
            lateinit var button: TextView
            lateinit var content: LinearLayout
            var clicks = 0
            main {
                AppCore.prefs.themeMode = mode
                TimetableApplication.applyTheme(mode)
                activity.applyThemeInPlace(mode == "dark")
            }
            await { Glass.isNight(activity) == (mode == "dark") }
            main {
                button = (if (ripple) TextView(activity).apply {
                    setBackgroundResource(R.drawable.glass_row)
                    isFocusable = true
                    AnchoredTouch.install(this)
                } else Button(activity).apply { Widgets.styleButton(this) }).apply {
                    contentDescription = "跟手光圈测试按钮"
                    setOnClickListener { clicks++ }
                }
                content = LinearLayout(activity).apply {
                    minimumWidth = dp(300)
                    setBackgroundColor(if (mode == "dark") Color.rgb(44, 48, 52) else Color.rgb(210, 215, 220))
                    addView(button, LinearLayout.LayoutParams(-1, dp(56)))
                }
                Widgets.retheme(content, ThemePalette(activity), 1f, mode != "dark", mode == "dark")
                dialog = GlassDialog.show(activity, "按钮光圈", content = content, positive = "关闭",
                    negative = null)
            }
            await {
                var ancestor: View? = button
                var settled = button.width > 0 && button.hasWindowFocus()
                while (ancestor != null) {
                    settled = settled && ancestor.alpha >= .999f && abs(ancestor.scaleX - 1f) < .001f && abs(ancestor.scaleY - 1f) < .001f
                    ancestor = ancestor.parent as? View
                }
                settled
            }
            Thread.sleep(150)
            val before = capture("touch-glow-$label-before")
            val location = IntArray(2)
            main { button.getLocationOnScreen(location) }
            val moving = (button.parent as? GlassActionFrame) ?: button
            val leftX = location[0] + dp(60).toFloat()
            val rightX = location[0] + button.width - dp(60).toFloat()
            val y = location[1] + button.height / 2f
            val farX = location[0] + button.width - dp(16).toFloat()
            val down = SystemClock.uptimeMillis()
            fun event(action: Int, x: Float) {
                MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).also {
                    it.source = InputDevice.SOURCE_TOUCHSCREEN
                    instrumentation.sendPointerSync(it)
                    it.recycle()
                }
            }
            fun difference(frame: Bitmap, x: Float): Int {
                val a = before.getPixel(x.toInt(), y.toInt())
                val b = frame.getPixel(x.toInt(), y.toInt())
                return abs(Color.red(a) - Color.red(b)) + abs(Color.green(a) - Color.green(b)) + abs(Color.blue(a) - Color.blue(b))
            }
            event(MotionEvent.ACTION_DOWN, leftX)
            await { button.isPressed && moving.scaleX > 1.015f }
            Thread.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 100)
            var frame = capture("touch-glow-$label-pressed")
            assertTrue("$mode 按压点应明显变亮", difference(frame, leftX) > 15)
            assertTrue("$label 按压不应令远端整体变亮: ${difference(frame, farX)}", difference(frame, farX) <= 6)
            frame.recycle()
            // 主题过渡不能重新创建整块增亮的 pressed 底色。
            main { Widgets.retheme(content, ThemePalette(activity), 1f, mode != "dark", mode == "dark") }
            event(MotionEvent.ACTION_MOVE, rightX)
            await { moving.translationX > .5f }
            Thread.sleep(350)
            frame = capture("touch-glow-$label-moved")
            assertTrue("$mode 光圈应移动到新触点", difference(frame, rightX) > 15)
            assertTrue("$mode 原触点应恢复底色", difference(frame, leftX) <= 6)
            frame.recycle()
            event(MotionEvent.ACTION_UP, rightX)
            Thread.sleep(60)
            frame = capture("touch-glow-$label-fading")
            assertTrue("$label 松手时不能重新出现整行水波纹", difference(frame, leftX) <= 6)
            frame.recycle()
            Thread.sleep(1000)
            frame = capture("touch-glow-$label-released")
            assertTrue("$mode 松开后光圈应消失", difference(frame, rightX) <= 6)
            frame.recycle()
            before.recycle()
            main { assertEquals("拖动取消不应触发点击", 0, clicks) }
            event(MotionEvent.ACTION_DOWN, leftX)
            event(MotionEvent.ACTION_UP, leftX)
            main {
                assertEquals("普通点击功能保留", 1, clicks)
                dialog!!.dismiss()
            }
        }
    }

    @Test fun fieldsKeepNativeLongPressSelectionClipboardAndTypingWithVisualFeedback() {
        lateinit var field: EditText
        var selecting = false
        main {
            field = EditText(activity).apply {
                setSingleLine(true)
                setText("alpha beta gamma")
                showSoftInputOnFocus = false
                customSelectionActionModeCallback = object : ActionMode.Callback {
                    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean { selecting = true; return true }
                    override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
                    override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
                    override fun onDestroyActionMode(mode: ActionMode) { selecting = false }
                }
                Widgets.styleField(this)
                Widgets.styleField(this) // 重复应用样式也不能替换原生编辑行为或重复安装反馈。
                minimumWidth = dp(300)
            }
            dialog = GlassDialog.show(activity, "输入框交互", content = field, positive = "关闭", negative = null)
        }
        await { field.width > 0 && field.hasWindowFocus() }
        val frame = field.parent as GlassFieldFrame
        val material = frame.material
        Thread.sleep(500)
        val location = IntArray(2)
        var x = 0f
        var y = 0f
        main {
            field.getLocationOnScreen(location)
            x = location[0] + field.paddingLeft + field.paint.measureText("alpha be")
            y = location[1] + field.height / 2f
        }
        val down = SystemClock.uptimeMillis()
        fun event(action: Int, dx: Int = 0, dy: Int = 0) = pointer(down, action, x + dp(dx), y + dp(dy))
        event(MotionEvent.ACTION_DOWN)
        await { field.selectionStart != field.selectionEnd && frame.scaleX > 1.01f }
        event(MotionEvent.ACTION_MOVE, 30)
        await { frame.translationX > .1f }
        main {
            val materialLocation = IntArray(2)
            material.getLocationOnScreen(materialLocation)
            field.getLocationOnScreen(location)
            assertArrayEquals("原生文字和玻璃一起跟手", materialLocation, location)
        }
        event(MotionEvent.ACTION_UP, 30)
        await { selecting && abs(frame.translationX) < .2f && abs(frame.scaleX - 1f) < .001f }
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        main {
            val originalClip = clipboard.primaryClip
            try {
                val selected = field.text.substring(minOf(field.selectionStart, field.selectionEnd), maxOf(field.selectionStart, field.selectionEnd))
                assertTrue("长按选字仍由系统完成", selected.isNotEmpty())
                assertTrue(field.onTextContextMenuItem(android.R.id.copy))
                assertEquals(selected, clipboard.primaryClip!!.getItemAt(0).coerceToText(context).toString())
                clipboard.setPrimaryClip(ClipData.newPlainText("输入框测试", "minute precision"))
                field.selectAll()
                assertTrue(field.onTextContextMenuItem(android.R.id.paste))
                assertEquals("minute precision", field.text.toString())
                field.setSelection(field.length())
                assertTrue(field.onCreateInputConnection(EditorInfo())!!.commitText(" retained", 1))
                assertEquals("minute precision retained", field.text.toString())
            } finally {
                if (originalClip == null) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(originalClip)
            }
        }
    }

    @Test fun longPressOnAnEmptyFieldKeepsVerticalDraggingOutOfTheScrollView() {
        lateinit var field: EditText
        lateinit var scroll: ScrollView
        main {
            field = EditText(activity).apply { showSoftInputOnFocus = false; Widgets.styleField(this) }
            val form = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                minimumWidth = dp(300)
                addView(field, LinearLayout.LayoutParams(-1, dp(56)))
                addView(View(activity), LinearLayout.LayoutParams(-1, dp(800)))
            }
            dialog = GlassDialog.show(activity, "新增课程", content = form, positive = "保存")
            scroll = field.parent.parent.parent.parent as ScrollView
        }
        await { field.isShown && field.hasWindowFocus() && (scroll.parent.parent as View).let {
            it.scaleX == 1f && it.translationX == 0f && it.translationY == 0f && it.alpha == 1f } }
        val frame = field.parent as GlassFieldFrame
        val position = IntArray(2)
        main {
            Widgets.styleField(field)
            assertNull("重复设置样式不应盖住玻璃", field.background)
            assertTrue(frame.material is com.qmdeve.liquidglass.widget.LiquidGlassView)
            field.getLocationOnScreen(position)
        }
        val down = SystemClock.uptimeMillis()
        val x = position[0] + field.width * .7f
        val y = position[1] + field.height / 2f
        pointer(down, MotionEvent.ACTION_DOWN, x, y)
        try {
            await { frame.scaleX > 1.005f }
            Thread.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 100)
            for (dy in listOf(20, 50, 100)) pointer(down, MotionEvent.ACTION_MOVE, x, y - dp(dy))
            await { frame.translationY < -dp(8) }
            main { assertEquals("长按拖动空输入框不能滚动正文", 0, scroll.scrollY) }
        } finally { pointer(down, MotionEvent.ACTION_CANCEL, x, y - dp(100)) }
        await { frame.translationY == 0f && frame.scaleY == 1f }
    }

    @Test fun swipingAFieldBeforeLongPressStillScrollsTheFormAndCancelsFeedback() {
        lateinit var field: EditText
        lateinit var scroll: ScrollView
        main {
            field = EditText(activity).apply {
                setText("可滑动表单")
                showSoftInputOnFocus = false
                Widgets.styleField(this)
            }
            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                minimumWidth = dp(300)
                addView(field, LinearLayout.LayoutParams(-1, dp(56)))
                addView(View(activity), LinearLayout.LayoutParams(-1, dp(800)))
            }
            dialog = GlassDialog.show(activity, "输入框滑动", content = content, positive = "关闭", negative = null)
            fun find(view: View): ScrollView? = if (view is ScrollView) view else if (view is ViewGroup)
                (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it)) } else null
            scroll = find(dialog!!.window!!.decorView)!!
        }
        await { field.width > 0 && field.hasWindowFocus() && (scroll.parent.parent as View).scaleX >= .999f }
        Thread.sleep(200)
        val position = IntArray(2)
        main { field.getLocationOnScreen(position) }
        val x = position[0] + field.width * .8f
        val y = position[1] + field.height / 2f
        val down = SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, x, y)
        for (dy in listOf(10, 25, 45, 65)) {
            pointer(down, MotionEvent.ACTION_MOVE, x, y - dp(dy))
            Thread.sleep(30)
        }
        pointer(down, MotionEvent.ACTION_UP, x, y - dp(65))
        await { scroll.scrollY > dp(10) }
        Thread.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 200)
        main {
            val frame = field.parent as GlassFieldFrame
            assertEquals("父容器接管滑动后玻璃回到原位", 1f, frame.scaleX, .001f)
            assertEquals(0f, frame.translationY, .2f)
        }
    }

    private fun pointer(down: Long, action: Int, x: Float, y: Float) {
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).also {
            it.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(it)
            it.recycle()
        }
    }

    private fun capture(name: String): Bitmap = instrumentation.uiAutomation.takeScreenshot()!!.also { bitmap ->
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun dp(value: Int) = Glass.dp(context, value)
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(30)
        }
        fail("等待触摸画面稳定超时")
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
