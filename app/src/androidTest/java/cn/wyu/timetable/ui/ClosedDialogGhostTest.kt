package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.DialogBackdrop
import cn.wyu.timetable.ui.dialog.DialogFrostedColumn
import cn.wyu.timetable.ui.dialog.DialogOrigin
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 用实际缓存页和 GPU 窗口检查：关闭的红色弹窗不得在切页或迟到采样时重新出现。 */
@RunWith(AndroidJUnit4::class)
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
class ClosedDialogGhostTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var dock: BottomPillBar
    private lateinit var content: FrameLayout
    private val opened = mutableListOf<Dialog>()
    private val saved = mutableMapOf<String, String>()
    private val boards = mutableMapOf<View, Drawable>()
    private val abandonedBackdrops = mutableListOf<DialogBackdrop>()

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate", "themeMode").forEach { saved[it] = AppCore.prefs.getString(it) }
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
            AppCore.prefs.themeMode = "light"
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { dock = field(activity, "pill") as BottomPillBar; content = field(activity, "content") as FrameLayout }
    }

    @After fun tearDown() = main {
        opened.asReversed().forEach(Dialog::dismiss)
        abandonedBackdrops.forEach(DialogBackdrop::release)
        boards.forEach { (page, board) -> page.overlay.remove(board) }
        activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
        AgendaPage.discardPrewarm()
    }

    @Test fun detachedDialogCannotReenterALateHardwareCapture() {
        select(BottomPillBar.Tab.TIMETABLE)
        installBoard(page(BottomPillBar.Tab.TIMETABLE))
        val baseline = windowFrame()
        val dialog = open(page(BottomPillBar.Tab.TIMETABLE))
        lateinit var retained: View
        lateinit var replay: View
        main {
            retained = field(dialog, "scene") as View
            // 模拟子层的迟到背景租约，退场后的父窗口也不能重画这块暗层。
            abandonedBackdrops += DialogBackdrop.acquire(retained).also { it.follow(1f) }
            replay = object : View(activity) {
                override fun onDraw(canvas: Canvas) { retained.draw(canvas) }
            }
            activity.addContentView(replay, ViewGroup.LayoutParams(-1, -1))
        }
        await { replay.width > 0 }
        val before = windowFrame()
        try { assertTrue("关闭前确实能采到红色弹窗", redPixels(before) > 100) } finally { before.recycle() }
        main { dialog.dismiss(); replay.invalidate() }
        await { !dialog.isShowing }
        val after = windowFrame()
        try {
            assertEquals("已关闭窗口被迟到的硬件采样引用时也必须为空", 0, redPixels(after))
            val area = sampleArea()
            for (y in area.top.toInt() until area.bottom.toInt() step 19) for (x in area.left.toInt() until area.right.toInt() step 19) {
                assertTrue("已关闭父窗口不能重画遗留的子层暗幕",
                    kotlin.math.abs(Color.green(baseline.getPixel(x, y)) - Color.green(after.getPixel(x, y))) <= 20)
            }
        } finally { baseline.recycle(); after.recycle(); main { (replay.parent as ViewGroup).removeView(replay) } }
    }

    @Test fun allCachedTabsStayCleanAfterAnimatedDirectAndNestedDismissals() {
        BottomPillBar.Tab.entries.forEach { select(it); installBoard(page(it)) }
        for (tab in BottomPillBar.Tab.entries) for (mode in 0..4) {
            select(tab)
            val baseline = windowFrame()
            val parent = open(page(tab))
            if (mode == 2 || mode == 4) {
                val child = open(panel(parent))
                if (mode == 2) {
                    main { GlassDialog.dismiss(child) }
                    await { !child.isShowing }
                }
            }
            val other = BottomPillBar.Tab.entries[(tab.ordinal + 1) % BottomPillBar.Tab.entries.size]
            main {
                if (mode == 1 || mode == 4) parent.dismiss() else GlassDialog.dismiss(parent)
                if (mode == 3) dock.onTab!!.invoke(other)
            }
            await { !parent.isShowing && !GlassDialog.hasOpenDialogs(activity) }
            select(other)
            select(tab)
            val returned = windowFrame()
            try {
                assertEquals("$tab/$mode：切回后不能出现红色弹窗残影", 0, redPixels(returned))
                var changed = 0
                var points = 0
                val area = sampleArea()
                for (y in area.top.toInt() until area.bottom.toInt() step 13) {
                    for (x in area.left.toInt() until area.right.toInt() step 13) {
                        points++
                        val a = baseline.getPixel(x, y); val b = returned.getPixel(x, y)
                        if (maxOf(kotlin.math.abs(Color.red(a) - Color.red(b)),
                            kotlin.math.abs(Color.green(a) - Color.green(b)),
                            kotlin.math.abs(Color.blue(a) - Color.blue(b))) > 20) changed++
                    }
                }
                assertTrue("$tab/$mode：背景不应残留模糊或暗层，$changed/$points", changed <= points / 100)
            } finally { baseline.recycle(); returned.recycle() }
        }
    }

    @Test fun switchingTabsClearsUnownedBlurAndRejectsLateBackdropCallbacks() {
        BottomPillBar.Tab.entries.forEach { select(it); installBoard(page(it)) }
        for (tab in BottomPillBar.Tab.entries) {
            select(tab)
            val before = windowFrame()
            lateinit var abandoned: DialogBackdrop
            main { abandoned = DialogBackdrop.acquire(activity.window.decorView); abandonedBackdrops += abandoned; abandoned.follow(1f) }
            val blurred = windowFrame()
            val area = sampleArea()
            fun changed(frame: Bitmap): Int {
                var count = 0
                for (y in area.top.toInt() until area.bottom.toInt() step 17) for (x in area.left.toInt() until area.right.toInt() step 17) {
                    if (kotlin.math.abs(Color.green(frame.getPixel(x, y)) - Color.green(before.getPixel(x, y))) > 20) count++
                }
                return count
            }
            assertTrue("已制造真实的模糊/暗层，确认不是空测", changed(blurred) > 100)
            blurred.recycle()
            select(BottomPillBar.Tab.entries[(tab.ordinal + 1) % BottomPillBar.Tab.entries.size])
            select(tab)
            main { abandoned.follow(1f) }
            val restored = windowFrame()
            try { assertEquals("$tab：无窗口时遗留模糊必须清空，迟到回调也不能重新加暗", 0, changed(restored)) }
            finally { main { abandoned.release() }; before.recycle(); restored.recycle() }
        }
    }

    @Test fun idleCleanupDoesNotRemoveAnOpenDialogsBackground() {
        select(BottomPillBar.Tab.TIMETABLE)
        installBoard(page(BottomPillBar.Tab.TIMETABLE))
        open(page(BottomPillBar.Tab.TIMETABLE))
        val before = windowFrame()
        main { GlassDialog.clearInactiveBackdrop(activity) }
        val after = windowFrame()
        val area = sampleArea()
        try {
            for (y in area.top.toInt() until area.bottom.toInt() step 23) for (x in area.left.toInt() until area.right.toInt() step 23) {
                val a = before.getPixel(x, y); val b = after.getPixel(x, y)
                assertTrue("仍有弹窗时不能撤掉正在使用的模糊/暗层", kotlin.math.abs(Color.green(a) - Color.green(b)) <= 20)
            }
        } finally { before.recycle(); after.recycle() }
    }

    private fun installBoard(view: View) = main {
        if (boards.containsKey(view)) return@main
        val board = object : Drawable() {
            private val paint = Paint()
            override fun draw(canvas: Canvas) {
                for (x in 0 until bounds.width() step 12) {
                    paint.color = if (x / 12 % 2 == 0) Color.rgb(20, 130, 190) else Color.rgb(180, 230, 250)
                    canvas.drawRect(x.toFloat(), 0f, (x + 12).toFloat(), bounds.height().toFloat(), paint)
                }
            }
            override fun setAlpha(alpha: Int) = Unit
            override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
            @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
        }.apply { setBounds(0, 0, view.width, view.height) }
        view.overlay.add(board)
        boards[view] = board
    }

    private fun open(source: View): Dialog {
        lateinit var dialog: Dialog
        main {
            dialog = GlassDialog.show(activity, "残影标记", content = FrameLayout(activity).apply { minimumHeight = 700 },
                origin = DialogOrigin(source) { RectF(30f, 100f, 180f, 200f) }, negative = null)
            descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().setBackgroundColor(Color.rgb(240, 10, 30))
            opened += dialog
        }
        await { val view = panel(dialog); view.alpha == 1f && view.clipBounds == null }
        return dialog
    }

    private fun select(tab: BottomPillBar.Tab) {
        main { dock.onTab!!.invoke(tab) }
        await { val view = page(tab); view.width > 0 && view.visibility == View.VISIBLE && view.alpha == 1f && view.clipBounds == null &&
            (field(activity, "pageTransition") as PageTransitions).isTransitioning.not() }
    }

    private fun page(tab: BottomPillBar.Tab) = field(activity, when (tab) {
        BottomPillBar.Tab.TIMETABLE -> "timetablePage"
        BottomPillBar.Tab.AGENDA -> "morePage"
        BottomPillBar.Tab.SETTINGS -> "settingsPage"
    }) as View
    private fun sampleArea(): RectF {
        lateinit var area: RectF
        main {
            val location = IntArray(2); content.getLocationInWindow(location)
            area = RectF(location[0] + content.width * .15f, location[1] + content.height * .3f,
                location[0] + content.width * .85f, location[1] + content.height * .65f)
        }
        return area
    }
    private fun redPixels(frame: Bitmap): Int {
        val area = sampleArea()
        var red = 0
        for (y in area.top.toInt() until area.bottom.toInt() step 5) for (x in area.left.toInt() until area.right.toInt() step 5) {
            val pixel = frame.getPixel(x, y)
            if (Color.red(pixel) > 100 && Color.green(pixel) < 70 && Color.blue(pixel) < 100) red++
        }
        return red
    }
    private fun windowFrame(): Bitmap {
        val done = CountDownLatch(1)
        lateinit var frame: Bitmap
        var status = -1
        main {
            val decor = activity.window!!.decorView
            frame = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            val handler = Handler(Looper.getMainLooper())
            decor.viewTreeObserver.registerFrameCommitCallback {
                handler.post { PixelCopy.request(activity.window!!, frame, { status = it; done.countDown() }, handler) }
            }
            decor.invalidate()
        }
        assertTrue(done.await(5, TimeUnit.SECONDS)); assertEquals(PixelCopy.SUCCESS, status)
        return frame
    }
    private fun panel(dialog: Dialog) = descendants(dialog.window!!.decorView).filterIsInstance<DialogFrostedColumn>().single().parent as View
    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
    private fun field(value: Any, name: String) = value.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(value)
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 12000
        while (SystemClock.uptimeMillis() < deadline) { var ready = false; main { ready = condition() }; if (ready) return; Thread.sleep(15) }
        fail("等待关窗或切页完成超时")
    }
}
