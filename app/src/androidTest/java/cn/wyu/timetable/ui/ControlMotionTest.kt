package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Matrix
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/** 从实际窗口输入验证按钮和数值控件的平面反馈与点击语义。 */
@RunWith(AndroidJUnit4::class)
class ControlMotionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private var dialog: Dialog? = null
    private var host: FrameLayout? = null
    private var downAt = 0L
    private var startX = 0f
    private var startY = 0f

    @Before fun setUp() {
        main {
            listOf("appFontPercent", "examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
            }
            AppCore.prefs.appFontPercent = 100
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        Thread.sleep(650L)
    }

    @After fun tearDown() = main {
        dialog?.dismiss()
        host?.let { (it.parent as ViewGroup).removeView(it) }
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        activity.finish()
    }

    @Test fun settingsActionHeightsMatchAndButtonDragDoesNotClick() {
        lateinit var settings: SettingsPage
        main {
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            settings = field(activity, "settingsPage") as SettingsPage
            (text(settings, "胶囊提示")!!.parent as View).performClick()
        }
        Thread.sleep(800L)
        lateinit var button: Button
        var clicks = 0
        main {
            val test = field(settings, "testLiveButton") as Button
            val restore = field(settings, "restoreLiveButton") as Button
            val login = field(settings, "loginButton") as Button
            assertEquals(dp(48f).toInt(), test.height)
            assertEquals(login.height, test.height)
            assertEquals(restore.height, test.height)
            button = Button(activity).apply { text = "按钮"; setOnClickListener { clicks++ } }
            Widgets.styleButton(button)
            attach(button)
        }
        Thread.sleep(200L)
        down(button, 0.3f)
        move(-45f, -70f)
        Thread.sleep(300L)
        main {
            assertTrue(button.translationX < 0f)
            assertTrue(button.translationY < -dp(2f))
            assertFlat(button)
        }
        up(-45f, -70f)
        Thread.sleep(1_100L)
        main { assertEquals(0, clicks); assertResting(button) }
        down(button)
        up()
        main { assertEquals(1, clicks) }
    }

    @Test fun dialogActionsFollowFingerAndConfirmOnlyOnTap() {
        var confirmed = 0
        lateinit var button: TextView
        main {
            dialog = GlassDialog.show(activity, "按钮反馈", message = "选择操作", positive = "确定",
                onPositive = { confirmed++ })
        }
        Thread.sleep(500L)
        main { button = text(dialog!!.window!!.decorView, "确定")!! }
        down(button)
        move(-35f, -55f)
        Thread.sleep(300L)
        main { assertTrue(button.translationY < 0f); assertFlat(button) }
        up(-35f, -55f)
        Thread.sleep(1_100L)
        main { assertTrue(dialog!!.isShowing); assertEquals(0, confirmed); assertResting(button) }
        down(button)
        up()
        Thread.sleep(400L)
        main { assertEquals(1, confirmed); assertFalse(dialog!!.isShowing) }
    }

    @Test fun sliderDropletStaysFlatAndReturnsToTheExactSelectedValue() {
        lateinit var slider: GlassSeekBar
        lateinit var input: SeekBar
        lateinit var bead: View
        main {
            slider = GlassSeekBar(activity).apply { max = 100; progress = 20 }
            Widgets.styleSlider(slider)
            attach(slider)
            input = field(slider, "input") as SeekBar
            bead = field(slider, "droplet") as View
        }
        Thread.sleep(250L)
        down(input, 0.2f)
        var targetDx = 0f
        main { targetDx = input.width * 0.55f / activity.resources.displayMetrics.density }
        move(targetDx, -8f)
        Thread.sleep(300L)
        main {
            assertEquals(75, slider.progress)
            assertTrue(bead.scaleY > 1.04f)
            assertFlat(bead)
            assertTrue(kotlin.math.hypot(bead.translationX, bead.translationY) <= dp(2.75f))
            assertClearOptics(bead)
            slider.setGlassColors(activity.getColor(cn.wyu.timetable.R.color.accent),
                activity.getColor(cn.wyu.timetable.R.color.grid_line))
            assertEquals(75, slider.progress)
            assertFlat(bead)
            assertClearOptics(bead)
        }
        up(targetDx, -8f)
        Thread.sleep(1_100L)
        main {
            assertEquals(75, slider.progress)
            assertResting(bead)
            val center = dp(12f) + (slider.width - dp(24f)) * 0.75f
            assertEquals(center, bead.left + bead.width / 2f, 1f)
            assertClearOptics(bead)
            slider.setSliderEnabled(false)
        }
        down(input, 0.4f)
        up()
        main { assertEquals("禁用后触摸不应改变数值", 75, slider.progress) }
    }

    @Test fun switchDropletTracksItsValueWithoutTiltAndCancelKeepsSelection() {
        lateinit var toggle: GlassSwitch
        lateinit var bead: View
        lateinit var input: View
        lateinit var track: View
        main {
            toggle = GlassSwitch(activity, "开关")
            Widgets.styleSwitch(toggle)
            attach(toggle)
            bead = field(toggle, "droplet") as View
            input = field(toggle, "input") as View
            track = field(toggle, "track") as View
        }
        Thread.sleep(250L)
        down(bead)
        move(24f, -2f)
        Thread.sleep(300L)
        main {
            assertFlat(bead)
            assertClearOptics(bead)
            assertEquals(track.left + dp(22f), bead.left.toFloat(), 1f)
        }
        up(24f, -2f)
        Thread.sleep(1_100L)
        main { assertTrue(toggle.isChecked); assertResting(bead) }
        down(bead)
        move(-24f, 0f)
        pointer(MotionEvent.ACTION_CANCEL, -24f, 0f)
        Thread.sleep(1_100L)
        main {
            assertTrue(toggle.isChecked)
            assertResting(bead)
            assertEquals(track.left + dp(22f), bead.left.toFloat(), 1f)
            input.performClick(); input.performClick()
        }
        Thread.sleep(500L)
        main { assertTrue(toggle.isChecked); assertEquals(track.left + dp(22f), bead.left.toFloat(), 1f) }
    }

    private fun attach(view: View) {
        host = FrameLayout(activity).apply {
            clipChildren = false; clipToPadding = false
            elevation = dp(40f)
            isClickable = true
            setBackgroundColor(activity.getColor(cn.wyu.timetable.R.color.app_bg))
            addView(view, FrameLayout.LayoutParams(dp(280f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        (activity.window.decorView as ViewGroup).addView(host,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300f).toInt(), Gravity.CENTER))
    }

    private fun assertFlat(view: View) {
        assertEquals(0f, view.rotationX, 0f); assertEquals(0f, view.rotationY, 0f)
        val values = FloatArray(9)
        view.matrix.getValues(values)
        listOf(Matrix.MSKEW_X, Matrix.MSKEW_Y, Matrix.MPERSP_0, Matrix.MPERSP_1).forEach {
            assertEquals(0f, values[it], 0.0001f)
        }
    }

    private fun assertResting(view: View) {
        assertFlat(view)
        assertEquals(0f, view.translationX, 0.25f); assertEquals(0f, view.translationY, 0.25f)
        assertEquals(1f, view.scaleX, 0.002f); assertEquals(1f, view.scaleY, 0.002f)
    }

    private fun assertClearOptics(view: View) {
        val renderer = field(view, "glass")!!
        assertNotNull(field(field(renderer, "impl")!!, "liquidShader"))
        val config = field(renderer, "config") as com.qmdeve.liquidglass.Config
        assertEquals(0f, config.BLUR_RADIUS, 0f)
        assertTrue(config.REFRACTION_HEIGHT > 0f)
        assertTrue(config.DISPERSION >= 0.30f)
    }

    private fun down(view: View, fraction: Float = 0.5f) {
        main {
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            startX = at[0] + view.width * fraction
            startY = at[1] + view.height / 2f
        }
        downAt = SystemClock.uptimeMillis()
        pointer(MotionEvent.ACTION_DOWN)
    }
    private fun move(dx: Float, dy: Float) = pointer(MotionEvent.ACTION_MOVE, dx, dy)
    private fun up(dx: Float = 0f, dy: Float = 0f) = pointer(MotionEvent.ACTION_UP, dx, dy)
    private fun pointer(action: Int, dx: Float = 0f, dy: Float = 0f) {
        MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, startX + dp(dx), startY + dp(dy), 0).also {
            it.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(it); it.recycle()
        }
    }
    private fun text(view: View, value: String): TextView? {
        if (view is TextView && view.text.toString() == value) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) text(view.getChildAt(i), value)?.let { return it }
        return null
    }
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun dp(value: Float) = value * activity.resources.displayMetrics.density
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
