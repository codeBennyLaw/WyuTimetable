package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import com.qmdeve.liquidglass.widget.LiquidGlassView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 检查静止窗口的实际遍历次数，以及没有定时重绘后的跨窗口采样。 */
@RunWith(AndroidJUnit4::class)
class GlassFrameBudgetTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var source: FrameLayout
    private lateinit var dialog: Dialog
    private lateinit var panel: View
    private var previousScene: ViewGroup? = null
    private val saved = mutableMapOf<String, String>()
    private var sourceFrames = 0
    private var hostFrames = 0
    private val sourceObserver = ViewTreeObserver.OnPreDrawListener { sourceFrames++; true }
    private val hostObserver = ViewTreeObserver.OnPreDrawListener { hostFrames++; true }

    @Before fun setUp() {
        main {
            for (key in listOf("examCheckedDate", "scheduleCheckedDate", "themeMode")) saved[key] = AppCore.prefs.getString(key)
            for (key in listOf("examCheckedDate", "scheduleCheckedDate"))
                AppCore.prefs.putString(key, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            AppCore.prefs.themeMode = "light"
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            previousScene = Glass.scene()
            source = FrameLayout(activity).apply { setBackgroundColor(Color.RED) }
            activity.addContentView(source, ViewGroup.LayoutParams(-1, -1))
            Glass.setScene(source)
            val body = View(activity).apply {
                minimumWidth = (activity.resources.displayMetrics.widthPixels * .7f).toInt()
                minimumHeight = Glass.dp(activity, 160)
            }
            dialog = GlassDialog.show(activity, "采样", content = body, negative = null)
            panel = (descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View)
        }
        await { panel.width > 0 && panel.alpha == 1f && panel.scaleX == 1f }
        Thread.sleep(350)
    }

    @After fun tearDown() = main {
        if (::source.isInitialized && source.viewTreeObserver.isAlive)
            source.viewTreeObserver.removeOnPreDrawListener(sourceObserver)
        if (::panel.isInitialized && panel.viewTreeObserver.isAlive)
            panel.viewTreeObserver.removeOnPreDrawListener(hostObserver)
        if (::dialog.isInitialized) dialog.dismiss()
        previousScene?.let(Glass::setScene)
        if (::source.isInitialized) (source.parent as? ViewGroup)?.removeView(source)
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        if (::activity.isInitialized) activity.finish()
    }

    @Test fun restingDialogDoesNotScheduleContinuousFrames() {
        main {
            source.viewTreeObserver.addOnPreDrawListener(sourceObserver)
            panel.viewTreeObserver.addOnPreDrawListener(hostObserver)
            sourceFrames = 0; hostFrames = 0
        }
        Thread.sleep(1000)
        main {
            instrumentation.sendStatus(2, Bundle().apply {
                putInt("sourceFramesIn1000ms", sourceFrames)
                putInt("dialogFramesIn1000ms", hostFrames)
            })
            if (InstrumentationRegistry.getArguments().getString("recordBaseline") != "true") {
                assertTrue("静止背景不应被弹窗持续唤醒：$sourceFrames", sourceFrames <= 4)
                assertTrue("静止弹窗不应持续重绘：$hostFrames", hostFrames <= 4)
            }
        }
    }

    @Test fun sourceChangesAndHostOnlyMovementBothRefreshTheSample() {
        assertTrue("验证实际着色器采样", LiquidGlassView.activeGlassSurfaces() > 0)
        val red = sample()
        main { source.setBackgroundColor(Color.BLUE) }
        Thread.sleep(120)
        val blue = sample()
        assertTrue("背景变化应传播到另一窗口的玻璃：$red / $blue",
            Color.red(red) > Color.red(blue) + 20 && Color.blue(blue) > Color.blue(red) + 20)
        main {
            source.background = null
            source.addView(object : View(activity) {
                private val paint = Paint()
                override fun onDraw(canvas: Canvas) {
                    paint.color = Color.RED
                    canvas.drawRect(0f, 0f, width / 2f, height.toFloat(), paint)
                    paint.color = Color.BLUE
                    canvas.drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), paint)
                }
            }, ViewGroup.LayoutParams(-1, -1))
            panel.translationX = -Glass.dp(activity, 80).toFloat()
        }
        Thread.sleep(120)
        val left = sample()
        main {
            panel.translationX = Glass.dp(activity, 80).toFloat()
            // 只唤醒弹窗窗口，不唤醒页面窗口。
            panel.invalidate()
        }
        Thread.sleep(120)
        val right = sample()
        assertTrue("只有面板移动时也应使用最新坐标：$left / $right",
            Color.red(left) > Color.red(right) + 20 && Color.blue(right) > Color.blue(left) + 20)
    }

    @Test @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    fun clippedOrTransparentGlassStopsCapturingAndResumesWithLiveContent() {
        class CountingSource : FrameLayout(activity) {
            var captures = 0
            override fun draw(canvas: Canvas) { captures++; super.draw(canvas) }
        }
        lateinit var counting: CountingSource
        lateinit var viewport: FrameLayout
        lateinit var glass: LiquidGlassView
        main {
            dialog.dismiss()
            // 此采样源不参与窗口自身绘制，计数只来自真实玻璃采样。
            counting = CountingSource().apply { setBackgroundColor(Color.RED); layout(0, 0, 2000, 3000) }
            viewport = FrameLayout(activity)
            glass = LiquidGlassView(activity).apply {
                setBlurRadius(0f); setRefractionOffset(4f); setTintAlpha(0f)
                bind(counting)
            }
            viewport.addView(glass, FrameLayout.LayoutParams(120, 120).apply { leftMargin = 300; topMargin = 100 })
            activity.addContentView(viewport, FrameLayout.LayoutParams(600, 700).apply { leftMargin = 50; topMargin = 150 })
        }
        try {
            await { counting.captures > 0 }
            for (transparent in listOf(false, true)) {
                main {
                    if (transparent) viewport.alpha = 0f else viewport.clipBounds = Rect(0, 0, 200, 700)
                }
                Thread.sleep(80)
                main { counting.captures = 0; counting.setBackgroundColor(Color.BLUE); glass.invalidate() }
                Thread.sleep(120)
                main {
                    assertEquals("被裁掉或透明的玻璃不应重新采样", 0, counting.captures)
                    viewport.clipBounds = null; viewport.alpha = 1f; glass.invalidate()
                }
                await { counting.captures > 0 }
                Thread.sleep(80)
                val location = IntArray(2)
                main { glass.getLocationOnScreen(location) }
                val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
                val pixel = bitmap.getPixel(location[0] + glass.width / 2, location[1] + glass.height / 2)
                bitmap.recycle()
                assertTrue("重新露出首帧使用最新背景而非旧采样", Color.blue(pixel) > Color.red(pixel) + 40)
                main { counting.setBackgroundColor(Color.RED) }
            }
        } finally {
            main { (viewport.parent as? ViewGroup)?.removeView(viewport) }
        }
    }

    @Test fun systemBackHonorsCancelProtectionAndThenLeavesSettingsDirectly() {
        main {
            dialog.dismiss()
            MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
                .apply { isAccessible = true }.invoke(activity, BottomPillBar.Tab.SETTINGS, null)
            dialog = GlassDialog.show(activity, "防误触", message = "填写中的内容", positive = "保存")
        }
        fun back() = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
        back()
        Thread.sleep(100)
        main {
            assertTrue("有取消入口的弹窗不能被系统返回误关", dialog.isShowing)
            descendants(dialog.window!!.decorView).filterIsInstance<android.widget.TextView>()
                .single { it.text == "取消" }.performClick()
        }
        await { !dialog.isShowing }
        back()
        await { ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity) == Stage.STOPPED }
        main {
            assertEquals(BottomPillBar.Tab.SETTINGS, MainActivity::class.java.getDeclaredField("tab")
                .apply { isAccessible = true }.get(activity))
            assertFalse(activity.isFinishing || activity.isDestroyed)
        }
    }

    private fun sample(): Int {
        var x = 0; var y = 0
        main {
            val location = IntArray(2)
            panel.getLocationOnScreen(location)
            x = location[0] + panel.width / 2
            y = location[1] + panel.height / 2
        }
        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
        val pixel = bitmap.getPixel(x, y)
        bitmap.recycle()
        return pixel
    }
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < until) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            Thread.sleep(20)
        }
        fail("等待玻璃面板稳定超时")
    }
}
