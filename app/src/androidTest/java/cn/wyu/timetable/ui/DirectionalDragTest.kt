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
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.R
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import java.time.LocalDate
import java.time.ZoneId
import cn.wyu.timetable.ui.timetable.TimetablePage
import cn.wyu.timetable.ui.agenda.AgendaPage
import cn.wyu.timetable.ui.dialog.GlassDialog

/** 通过真实窗口触摸检查浮动层的跟手、回位和原有导航。 */
@RunWith(AndroidJUnit4::class)
class DirectionalDragTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String, String>()
    private val today get() = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    private var downAt = 0L
    private var startX = 0f
    private var startY = 0f

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, today.toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        Thread.sleep(700L)
    }

    @After fun tearDown() {
        main {
            dialogs().forEach { it.dismiss() }
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            activity.finish()
        }
    }

    @Test fun pullingFromLeftMovesAllDockLayersUpLeftWithoutTiltingOrChangingTab() {
        lateinit var dock: BottomPillBar
        main { dock = field(activity, "pill") as BottomPillBar }
        down(dock, 1f / 6f)
        move(0f, -90f)
        Thread.sleep(350L)
        main {
            val row = field(dock, "row") as View
            assertTrue("左侧上拉应让整个底栏略向左移动", dock.translationX < -dp(0.1f))
            assertTrue(dock.translationY in -dp(12f)..-dp(9f))
            assertEquals(dock.translationX, row.translationX, 0.01f)
            assertEquals(dock.translationY, row.translationY, 0.01f)
            assertEquals(dock.scaleX, row.scaleX, 0.001f)
            assertTrue(dock.capsule.translationY < dock.translationY)
            listOf(dock, dock.capsule, row).forEach(::assertFlat)
        }
        end(MotionEvent.ACTION_UP, 0f, -90f)
        Thread.sleep(1_500L)
        main {
            assertEquals(BottomPillBar.Tab.TIMETABLE, field(activity, "tab"))
            assertResting(dock)
            assertResting(field(dock, "row") as View)
            assertEquals(0f, dock.capsule.translationY, 0.2f)
            assertEquals(dock.left + dp(3f), dock.capsule.translationX, 0.4f)
            assertEquals(1f, dock.capsule.scaleX, 0.002f)
        }
    }

    @Test fun horizontalDockDragStillSelectsAndTapStillReturnsToAgenda() {
        lateinit var dock: BottomPillBar
        main { dock = field(activity, "pill") as BottomPillBar }
        down(dock, 1f / 6f)
        move(72f, 0f)
        Thread.sleep(100L)
        move(144f, 0f)
        Thread.sleep(250L)
        end(MotionEvent.ACTION_UP, 144f, 0f)
        Thread.sleep(1_500L)
        main {
            assertEquals(BottomPillBar.Tab.SETTINGS, field(activity, "tab"))
            assertEquals(dock.left + dp(147f), dock.capsule.translationX, 0.6f)
            assertResting(dock)
            assertFlat(dock.capsule)
        }
        down(dock, 0.5f)
        Thread.sleep(80L)
        end(MotionEvent.ACTION_UP, 0f, 0f)
        Thread.sleep(600L)
        main { assertEquals(BottomPillBar.Tab.AGENDA, field(activity, "tab")) }
    }

    @Test fun todayAndAddButtonsFollowDiagonalDragAndKeepTheirClickActions() {
        main { show(BottomPillBar.Tab.AGENDA, today.plusDays(1)) }
        Thread.sleep(750L)
        lateinit var page: AgendaPage
        lateinit var button: View
        main {
            page = field(activity, "agendaPage") as AgendaPage
            button = field(page, "fab") as View
        }
        checkButtonDragAndCancel(button)
        down(button)
        end(MotionEvent.ACTION_UP, 0f, 0f)
        Thread.sleep(800L)
        main {
            assertEquals(today, field(page, "day"))
            button = field(page, "addButton") as View
        }
        checkButtonDragAndCancel(button)
        main { assertTrue("拖拽取消不应触发编辑器", dialogs().isEmpty()) }
        down(button)
        end(MotionEvent.ACTION_UP, 0f, 0f)
        Thread.sleep(500L)
        main { assertTrue("点击加号仍应打开编辑器", dialogs().isNotEmpty()) }
    }

    @Test fun thisWeekButtonCanMoveBeyondHolderWithoutBeingClippedAndReturnsOnCancel() {
        lateinit var button: View
        main {
            val page = field(activity, "timetablePage") as TimetablePage
            // 不依赖本机是否已导入学期数据，直接显示同一个实际按钮。
            TimetablePage::class.java.getDeclaredMethod("setFabVisible", Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(page, true, false)
            button = field(page, "fab") as View
        }
        Thread.sleep(300L)
        checkButtonDragAndCancel(button)
    }

    @Test fun roundControlsKeepTheirContourInsideAllWindowEdges() {
        lateinit var host: FrameLayout
        lateinit var topRight: DockRefreshButton
        lateinit var bottomLeft: DockRefreshButton
        var clicks = 0
        main {
            host = FrameLayout(activity).apply { clipChildren = false; clipToPadding = false }
            activity.findViewById<ViewGroup>(android.R.id.content).addView(host, FrameLayout.LayoutParams(-1, -1))
            fun corner(gravity: Int): DockRefreshButton {
                val size = dp(60f).toInt()
                val margin = dp(2f).toInt()
                val control = DockRefreshButton(activity, "边缘拖动测试", R.drawable.ic_refresh, floating = false) { clicks++ }
                host.addView(control, FrameLayout.LayoutParams(size, size, gravity).apply {
                    setMargins(margin, margin, margin, margin)
                })
                return control
            }
            topRight = corner(Gravity.TOP or Gravity.RIGHT)
            bottomLeft = corner(Gravity.BOTTOM or Gravity.LEFT)
        }
        Thread.sleep(300L)
        try {
            for ((control, dx, dy) in listOf(Triple(topRight, 26f, -26f), Triple(bottomLeft, -26f, 26f))) {
                val button = control.getChildAt(0)
                val down = SystemClock.uptimeMillis()
                fun send(action: Int, deltaX: Float = 0f, deltaY: Float = 0f) = main {
                    // 从真实控件分发，避免状态栏或导航栏截获测试注入的边角触点。
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        control.width / 2f + dp(deltaX), control.height / 2f + dp(deltaY), 0)
                    try { control.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN)
                Thread.sleep(80L)
                send(MotionEvent.ACTION_MOVE, dx, dy)
                Thread.sleep(130L)
                main {
                    val start = IntArray(2).also(button.rootView::getLocationOnScreen)
                    val edge = IntArray(2).also(button::getLocationOnScreen)
                    assertTrue(button.scaleX > 1.04f && button.scaleY > 1.04f)
                    assertTrue(edge[0] >= start[0] && edge[0] + button.width * button.scaleX <= start[0] + button.rootView.width)
                    assertTrue(edge[1] >= start[1] && edge[1] + button.height * button.scaleY <= start[1] + button.rootView.height)
                }
                send(MotionEvent.ACTION_CANCEL, dx, dy)
                Thread.sleep(950L)
                main { assertResting(button); assertEquals(0, clicks) }
            }
        } finally {
            main { (host.parent as ViewGroup).removeView(host) }
        }
    }

    @Test fun roundDockControlKeepsRespondingAcrossTheWindowWithoutOpeningTheEditor() {
        main { show(BottomPillBar.Tab.AGENDA, today) }
        Thread.sleep(750L)
        lateinit var button: View
        var farX = 0f
        var farY = 0f
        main {
            val page = field(activity, "agendaPage") as AgendaPage
            button = field(page, "addButton") as View
            val origin = IntArray(2).also(button.rootView::getLocationOnScreen)
            farX = origin[0] + button.rootView.width * .08f
            farY = origin[1] + button.rootView.height * .12f
        }
        down(button)
        val travel = (farY - startY) / dp(1f)
        assertTrue("需要有贯穿窗口的拖动距离", travel < -200f)
        moveAndHold(0f, travel * .28f)
        Thread.sleep(200L)
        var nearOffset = 0f
        var nearAspect = 0f
        main {
            nearOffset = button.translationY
            nearAspect = button.scaleY / button.scaleX
            assertTrue("离开按钮后仍应跟手", nearOffset < -dp(8f))
        }
        move(0f, travel)
        Thread.sleep(200L)
        main {
            assertTrue("靠近窗口另一端时仍能继续拉动", button.translationY < nearOffset - dp(1f))
            assertTrue("浮动控件围绕原位置移动", button.translationY >= -dp(14f))
            assertTrue("位移接近上限后仍有清晰的纵向拉伸", button.scaleY / button.scaleX > nearAspect + .15f)
        }
        val across = (farX - startX) / dp(1f)
        fun normalizedOffset() = kotlin.math.hypot(button.translationX / dp(6f), button.translationY / dp(14f))
        move(across * .90f, travel * .90f)
        Thread.sleep(120L)
        var diagonalOffset = 0f
        var diagonalScaleX = 0f
        var diagonalScaleY = 0f
        main {
            diagonalOffset = normalizedOffset()
            diagonalScaleX = button.scaleX
            diagonalScaleY = button.scaleY
        }
        move(across, travel)
        Thread.sleep(120L)
        main {
            assertTrue("接近对角位置时仍保留拖拽行程", normalizedOffset() > diagonalOffset + .01f)
            assertTrue("接近对角位置时轮廓继续变宽", button.scaleX > diagonalScaleX + .002f)
            assertTrue("接近对角位置时轮廓继续变长", button.scaleY > diagonalScaleY + .01f)
        }
        end(MotionEvent.ACTION_UP, across, travel)
        Thread.sleep(850L)
        main {
            assertResting(button)
            assertTrue("拖动松手不会打开日程编辑", dialogs().isEmpty())
        }
        down(button)
        moveAndHold(0f, travel * .28f)
        Thread.sleep(200L)
        main { assertEquals("新的短拖从静止轮廓开始", nearAspect, button.scaleY / button.scaleX, .015f) }
        end(MotionEvent.ACTION_CANCEL, 0f, travel * .28f)
        Thread.sleep(850L)
        down(button)
        end(MotionEvent.ACTION_UP, 0f, 0f)
        Thread.sleep(500L)
        main { assertTrue("拖动结束后仍可点击新增日程", dialogs().isNotEmpty()) }
    }

    @Test fun directionalStretchConservesAreaAndFollowsDirectionChangesInTheSameFrame() {
        lateinit var surface: View
        lateinit var pull: GlassMaterial.AnchoredPull
        main {
            surface = View(activity).apply { layout(0, 0, dp(80f).toInt(), dp(60f).toInt()) }
            pull = GlassMaterial.AnchoredPull(surface, maxStretch = .12f, pressSwell = 0f)
            pull.press()
            pull.pull(dp(120f), 0f)
            assertTrue("受力方向拉长", surface.scaleX > 1.06f)
            assertTrue("横向相应收缩", surface.scaleY < .95f)
            assertEquals("拖拽形变不能把整个液滴越拉越大", 1f, surface.scaleX * surface.scaleY, .001f)
            val before = surface.translationX
            pull.pull(-dp(120f), 0f)
            assertEquals("反向拖动在同一帧到达新的受力位置", -before, surface.translationX, .001f)
            assertEquals(1f, surface.scaleX * surface.scaleY, .001f)
            pull.release()
        }
        Thread.sleep(1500)
        main { assertResting(surface); pull.reset() }
    }

    @Test fun roundDockControlBalancesAxisStretchAndExpandsBothAxesWhenDraggedDiagonally() {
        main { show(BottomPillBar.Tab.AGENDA, today) }
        Thread.sleep(750L)
        lateinit var button: View
        var distance = 0f
        main {
            val page = field(activity, "agendaPage") as AgendaPage
            button = field(page, "addButton") as View
            distance = button.rootView.width * .42f / dp(1f)
        }
        fun dragAspect(dx: Float, dy: Float): Float {
            down(button)
            moveAndHold(dx, dy)
            Thread.sleep(200L)
            var aspect = 0f
            main {
                aspect = if (dx != 0f) button.scaleX / button.scaleY else button.scaleY / button.scaleX
            }
            end(MotionEvent.ACTION_CANCEL, dx, dy)
            Thread.sleep(850L)
            main { assertResting(button) }
            return aspect
        }
        val horizontal = dragAspect(-distance, 0f)
        val vertical = dragAspect(0f, -distance)
        // 圆形控件的另一轴保持按压尺寸，比例直接反映拉伸轴的增幅。
        assertTrue("横竖拖动的受力轴都应拉长至少 8%", minOf(horizontal, vertical) > 1.08f)
        assertEquals("手指走过相同距离时拉伸幅度接近", horizontal, vertical, .055f)

        down(button)
        Thread.sleep(200L)
        var pressScale = 0f
        main { pressScale = button.scaleX }
        moveAndHold(-distance, -distance)
        Thread.sleep(200L)
        main {
            assertTrue("对角拖动时横向轮廓也会伸展", button.scaleX > pressScale * 1.05f)
            assertTrue("对角拖动时纵向轮廓也会伸展", button.scaleY > pressScale * 1.05f)
            assertEquals("四十五度拖动时两轴均衡伸展", button.scaleX, button.scaleY, .025f)
            assertFlat(button)
        }
        end(MotionEvent.ACTION_CANCEL, -distance, -distance)
        Thread.sleep(850L)
        main { assertResting(button) }
    }

    @Test fun roundDockControlKeepsItsHeightWhenTheFingerMovesSideways() {
        main { show(BottomPillBar.Tab.AGENDA, today) }
        Thread.sleep(750L)
        lateinit var button: View
        main { button = field(field(activity, "agendaPage") as AgendaPage, "addButton") as View }
        down(button)
        Thread.sleep(200L)
        moveAndHold(-90f, -160f)
        var diagonalWidth = 0f
        var diagonalHeight = 0f
        main {
            diagonalWidth = button.scaleX
            diagonalHeight = button.scaleY
        }
        listOf(-60f, -30f, 0f).forEach { dx ->
            moveAndHold(dx, -160f)
            main { assertEquals("手指等高横移时，液滴保持高度", diagonalHeight, button.scaleY, .005f) }
        }
        main { assertTrue("横向拉力减小时，液滴变窄", button.scaleX < diagonalWidth - .035f) }
        moveAndHold(0f, -205f)
        main { assertTrue("继续向上拉时，液滴继续变高", button.scaleY > diagonalHeight + .01f) }

        moveAndHold(-90f, -160f)
        moveAndHold(-90f, -50f)
        main { assertEquals("手指等宽竖移时，液滴保持宽度", diagonalWidth, button.scaleX, .005f) }
        end(MotionEvent.ACTION_CANCEL, -90f, -50f)
        Thread.sleep(850L)
        main { assertResting(button) }
    }

    @Test fun roundDockControlCarriesFlickMomentumIntoItsRebound() {
        lateinit var surface: View
        lateinit var pull: GlassMaterial.AnchoredPull
        main {
            surface = View(activity).apply { layout(0, 0, dp(420f).toInt(), dp(900f).toInt()) }
            pull = GlassMaterial.dockActionPull(surface)
        }

        fun release(pauseMs: Long = 0L, cancelled: Boolean = false): Triple<Float, Float, Float> {
            var releaseY = 0f
            var releaseAspect = 0f
            val at = SystemClock.uptimeMillis()
            main {
                pull.press(at - 64L)
                listOf(-120f, -146f, -178f).forEachIndexed { index, dy ->
                    pull.pullFromAnchor(0f, dp(dy), surface.width / 2f, surface.width, at - 48L + index * 16L)
                }
                releaseY = surface.translationY
                releaseAspect = surface.scaleY / surface.scaleX
                pull.release(at + pauseMs, cancelled)
                assertEquals("松手时位置连续", releaseY, surface.translationY, .001f)
            }
            var coast = 0f
            var overshoot = 0f
            var extraStretch = 0f
            repeat(24) {
                Thread.sleep(16L)
                main {
                    coast = maxOf(coast, releaseY - surface.translationY)
                    overshoot = maxOf(overshoot, surface.translationY)
                    extraStretch = maxOf(extraStretch, surface.scaleY / surface.scaleX - releaseAspect)
                }
            }
            Thread.sleep(550L)
            main { assertResting(surface) }
            return Triple(coast, overshoot, extraStretch)
        }

        val (coast, overshoot, extraStretch) = release()
        assertTrue("快甩松手后沿原方向多走一段", coast > dp(1.8f))
        assertTrue("回位越过原点后再收稳", overshoot > dp(2.4f))
        assertTrue("快甩松手后纵向仍会伸展一小段", extraStretch > .012f)
        assertTrue("停住再放手不会继续向外滑", release(pauseMs = 200L).first < dp(.2f))
        assertTrue("系统取消不会注入松手惯性", release(cancelled = true).first < dp(.2f))
    }

    @Test fun opticalResponseDecaysAfterReleaseAndResetsWhenDetached() {
        var speed = 0f
        lateinit var energy: GlassMaterial.MotionEnergy
        main {
            energy = GlassMaterial.MotionEnergy { speed = it }
            energy.setSpeed(2600f)
        }
        Thread.sleep(250)
        var before = 0f
        main {
            assertTrue(speed > 1600f)
            before = speed
            energy.release()
            assertEquals("松手不能把折射强度瞬间切为零", before, speed, .01f)
        }
        Thread.sleep(100)
        main { assertTrue("折射强度应逐渐减弱", speed > 0f && speed < before) }
        Thread.sleep(1500)
        main {
            assertEquals(0f, speed, 2f)
            energy.setSpeed(2000f)
            energy.reset()
            assertEquals(0f, speed, 0f)
        }
    }

    private fun checkButtonDragAndCancel(button: View) {
        main {
            assertTrue(button.isShown)
            assertClearGlass(button)
            val holder = button.parent as ViewGroup
            assertFalse(holder.clipChildren)
            assertFalse(holder.clipToPadding)
            assertFalse(holder.clipToOutline)
        }
        down(button)
        move(-54f, -72f)
        Thread.sleep(350L)
        main {
            assertTrue(button.translationX in -dp(6f)..-dp(1f))
            assertTrue(button.translationY in -dp(14f)..-dp(9f))
            assertFlat(button)
            assertClearGlass(button)
        }
        end(MotionEvent.ACTION_CANCEL, -54f, -72f)
        Thread.sleep(1_400L)
        main { assertResting(button); assertClearGlass(button) }
    }

    private fun assertClearGlass(button: View) {
        val renderer = field(button, "glass")!!
        val config = field(renderer, "config") as com.qmdeve.liquidglass.Config
        assertEquals(0f, config.BLUR_RADIUS, 0f)
        assertTrue(config.REFRACTION_HEIGHT > 0f)
        assertTrue(config.DISPERSION > 0f)
    }

    private fun assertFlat(view: View) {
        assertEquals(0f, view.rotation, 0f)
        assertEquals(0f, view.rotationX, 0f)
        assertEquals(0f, view.rotationY, 0f)
        val values = FloatArray(9)
        view.matrix.getValues(values)
        assertEquals(0f, values[Matrix.MSKEW_X], 0.0001f)
        assertEquals(0f, values[Matrix.MSKEW_Y], 0.0001f)
        assertEquals(0f, values[Matrix.MPERSP_0], 0.0001f)
        assertEquals(0f, values[Matrix.MPERSP_1], 0.0001f)
    }

    private fun assertResting(view: View) {
        assertEquals(0f, view.translationX, 0.2f)
        assertEquals(0f, view.translationY, 0.2f)
        assertEquals(1f, view.scaleX, 0.002f)
        assertEquals(1f, view.scaleY, 0.002f)
        assertFlat(view)
    }

    private fun down(view: View, fractionX: Float = 0.5f) {
        main {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            startX = location[0] + view.width * fractionX
            startY = location[1] + view.height * 0.5f
        }
        downAt = SystemClock.uptimeMillis()
        event(MotionEvent.ACTION_DOWN, 0f, 0f)
    }

    private fun move(dxDp: Float, dyDp: Float) = event(MotionEvent.ACTION_MOVE, dxDp, dyDp)

    private fun moveAndHold(dxDp: Float, dyDp: Float) {
        // 用一次短距离移动到达采样点，避免系统合并重复位置并沿前段速度外推。
        move(dxDp, dyDp + .5f)
        Thread.sleep(40L)
        move(dxDp, dyDp)
        Thread.sleep(40L)
    }
    private fun end(action: Int, dxDp: Float, dyDp: Float) = event(action, dxDp, dyDp)

    private fun event(action: Int, dxDp: Float, dyDp: Float) {
        MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action,
            startX + dp(dxDp), startY + dp(dyDp), 0).also {
            it.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(it)
            it.recycle()
        }
    }

    private fun show(tab: BottomPillBar.Tab, date: LocalDate? = null) {
        MainActivity::class.java.getDeclaredMethod("show", BottomPillBar.Tab::class.java, LocalDate::class.java)
            .apply { isAccessible = true }.invoke(activity, tab, date)
    }

    private fun dialogs(): List<Dialog> {
        @Suppress("UNCHECKED_CAST")
        val references = GlassDialog::class.java.getDeclaredField("openDialogs").apply { isAccessible = true }
            .get(null) as List<WeakReference<Dialog>>
        return references.mapNotNull { it.get()?.takeIf { dialog -> dialog.isShowing } }
    }

    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun dp(value: Float) = value * context.resources.displayMetrics.density
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
