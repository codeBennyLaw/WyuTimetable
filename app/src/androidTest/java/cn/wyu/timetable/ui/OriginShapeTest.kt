package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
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
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class OriginShapeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private val saved = mutableMapOf<String,String>()
    @Before fun setUp() {
        main { listOf("examCheckedDate", "scheduleCheckedDate").forEach {
            saved[it] = AppCore.prefs.getString(it)
            AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
        } }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }
    @After fun tearDown() = main { activity.finish(); saved.forEach { (k,v) -> AppCore.prefs.putString(k,v) } }

    @Test fun plusUsesItsCircleAtTheEndpointThenReturnsToTheWindowsOwnCorners() {
        val dock = field(activity,"pill") as BottomPillBar
        main { dock.onTab!!(BottomPillBar.Tab.AGENDA) }
        lateinit var button: View
        await { (field(activity,"agendaPage") as? AgendaPage)?.let { button = field(it,"addButton") as View; button.width > 0 } == true }
        main {
            assertEquals(1f, DialogOrigin(button).roundness()!!, .001f)
            val panel = View(activity).apply { layout(0,0,400,600) }
            val viewport = SurfaceViewport(panel,28f,28f).apply { originRoundness = 1f }
            viewport.render(100f,100f,60f,60f,0f)
            val circle = Outline(); panel.outlineProvider.getOutline(panel,circle)
            val bounds = Rect(); assertTrue(circle.getRect(bounds))
            assertEquals("交接首帧是圆形", minOf(bounds.width(),bounds.height()) / 2f,circle.radius,.01f)
            viewport.render(100f,100f,120f,160f,.1f)
            val middle = Outline(); panel.outlineProvider.getOutline(panel,middle)
            assertTrue(middle.radius < circle.radius && middle.radius > 28f)
            viewport.render(100f,100f,220f,300f,.25f)
            val window = Outline(); panel.outlineProvider.getOutline(panel,window)
            assertTrue("舒展前段仍保留入口的饱满轮廓",window.radius * panel.scaleX > 75f)
            viewport.render(200f,300f,400f,600f,1f)
            panel.outlineProvider.getOutline(panel,window)
            assertEquals("完全展开使用窗口自己的圆角",28f,window.radius,.01f)
        }
    }

    @Test fun eachPageUsesTheWholeSettledDropletInsteadOfItsLabelOrTheMovingDroplet() {
        val dock = field(activity,"pill") as BottomPillBar
        await { dock.capsule.width > 0 && dock.width > 0 }
        main {
            val root = activity.window.decorView
            val origins = BottomPillBar.Tab.entries.map { dock.originFor(it)!! }
            val before = origins.map { it.boundsIn(root)!! }
            before.forEachIndexed { i, bounds ->
                assertEquals(dock.capsule.width.toFloat(),bounds.width(),1f)
                assertEquals(dock.capsule.height.toFloat(),bounds.height(),1f)
                assertEquals(1f,origins[i].roundness()!!,0f)
            }
            assertTrue(before[0].centerX() < before[1].centerX() && before[1].centerX() < before[2].centerX())
            dock.select(BottomPillBar.Tab.SETTINGS)
            origins.forEachIndexed { i, origin -> assertEquals("液滴运动不改变静止目标",before[i],origin.boundsIn(root)) }
        }
    }

    @Test fun circleCapsuleCardAndSquareKeepContinuousScreenCornersInBothDirections() = main {
        val steps = listOf(0f, .01f, .03f, .08f, .15f, .25f, .5f, .8f, .95f, .99f, 1f)
        // 圆按钮、底栏液滴、课程卡片、直角入口；同时覆盖弹窗和铺满屏幕的页面。
        for ((width, height, corner) in listOf(Triple(60f, 60f, 30f), Triple(140f, 50f, 25f),
            Triple(70f, 180f, 12f), Triple(160f, 48f, 0f), Triple(480f, 48f, 24f))) {
            for (expandedCorner in listOf(28f, 0f)) {
                val panel = View(activity).apply { layout(0, 0, 400, 600) }
                val sourceRoundness = corner * 2f / minOf(width, height)
                val viewport = SurfaceViewport(panel, 28f, expandedCorner).apply { originRoundness = sourceRoundness }
                val poses = mutableMapOf<Float, Pair<RectF, Float>>()
                for (progress in steps + steps.asReversed()) {
                    val w = width + (400f - width) * progress
                    val h = height + (600f - height) * progress
                    viewport.render(200f, 300f, w, h, progress)
                    val outline = Outline()
                    panel.outlineProvider.getOutline(panel, outline)
                    val radius = outline.radius * panel.scaleX
                    val bounds = panel.surfaceBounds()
                    val side = minOf(bounds.width(), bounds.height())
                    // clipBounds 向外取整；入口比窗口宽时，两个局部像素的舍入也会随比例放大。
                    val rounding = maxOf(1f, 2f * panel.scaleX)
                    assertEquals("可见轮廓宽度必须覆盖入口，而非二次收窄", w, bounds.width(), rounding)
                    assertEquals("可见轮廓高度必须覆盖入口，而非二次收窄", h, bounds.height(), rounding)
                    assertEquals("真实窗口仍整体等比缩放", panel.scaleX, panel.scaleY, .0001f)
                    assertTrue("裁切始终位于实际内容内部", panel.clipBounds!!.let {
                        it.left >= 0 && it.top >= 0 && it.right <= panel.width && it.bottom <= panel.height
                    })
                    assertTrue(radius >= 0f && radius <= side / 2f + 1f)
                    if (progress <= .15f) assertEquals("前段保留入口形状的饱满程度", sourceRoundness,
                        radius * 2f / side, .07f)
                    if (progress >= .85f) assertEquals("末段柔和落到窗口自身圆角", expandedCorner, radius, .05f)
                    poses[progress]?.let { prior ->
                        assertEquals("反向仍是同一轮廓", prior.first, bounds)
                        assertEquals(prior.second, radius, 0f)
                    } ?: run { poses[progress] = bounds to radius }
                }
                viewport.reset()
                assertNull(panel.clipBounds)
                assertEquals(1f, panel.scaleX, 0f)
            }
        }
    }

    @Test fun repeatedPausedPosesDoNotResubmitClipsOrInvalidateOutlines() = main {
        val panel = object : View(activity) {
            var clips = 0
            var outlines = 0
            override fun setClipBounds(bounds: Rect?) { clips++; super.setClipBounds(bounds) }
            override fun invalidateOutline() { outlines++; super.invalidateOutline() }
        }.apply { layout(0, 0, 400, 600) }
        val original = panel.outlineProvider
        val viewport = SurfaceViewport(panel, 28f, 28f).apply { originRoundness = 1f }
        viewport.render(100f, 100f, 120f, 160f, .1f)
        panel.clips = 0
        panel.outlines = 0
        repeat(240) { viewport.render(100f, 100f, 120f, 160f, .1f) }
        assertEquals("相同姿态不再提交裁切区域", 0, panel.clips)
        assertEquals("相同姿态不再重建轮廓", 0, panel.outlines)
        viewport.reset()
        assertSame("完成后恢复原来的轮廓提供器", original, panel.outlineProvider)
        viewport.render(100f, 100f, 120f, 160f, .1f)
        assertNotSame("重开时重新建立动画轮廓", original, panel.outlineProvider)
        assertTrue(panel.clips > 0)
    }
    @Test fun wholeWindowScalesFromEachRealEntryCenter() {
        lateinit var host: FrameLayout
        lateinit var panel: View
        main {
            host = FrameLayout(activity)
            activity.addContentView(host, FrameLayout.LayoutParams(-1, -1))
            panel = View(activity)
            host.addView(panel, FrameLayout.LayoutParams(600, 700).apply { leftMargin = 150; topMargin = 400 })
        }
        await { host.height > 0 && panel.width > 0 }
        try {
            // 输入框入口也可能比日历窗口更宽，此时应从较大的真实比例连续收敛。
            for (entryWidth in listOf(150, 750)) for (right in listOf(false, true)) for (bottom in listOf(false, true)) {
                lateinit var entry: View
                main {
                    entry = View(activity)
                    host.addView(entry, FrameLayout.LayoutParams(entryWidth, 80).apply {
                        leftMargin = if (right) host.width - entryWidth - 30 else 30
                        topMargin = if (bottom) host.height - 150 else 80
                    })
                }
                await { entry.width > 0 }
                main {
                    val source = DialogOrigin(entry)
                    val bounds = source.boundsIn(host)!!
                    val motion = DialogOriginMotion(panel, source)
                    motion.hide(); assertTrue(motion.enter())
                    val initial = panel.surfaceBounds()
                    assertEquals("入口横坐标来自真实控件", bounds.centerX(), initial.centerX(), 1f)
                    assertEquals("入口纵坐标来自真实控件", bounds.centerY(), initial.centerY(), 1f)
                    assertEquals("初始可见宽度与真实入口一致", bounds.width(), initial.width(), 2f)
                    assertEquals("初始可见高度与真实入口一致", bounds.height(), initial.height(), 2f)
                    assertTrue("真实窗口随入口缩放，不能只展开裁切边界", kotlin.math.abs(panel.scaleX - 1f) > .02f)
                    val scale = panel.scaleX
                    motion.doFrame(System.nanoTime() + 16_666_667L)
                    assertTrue("宽、高、正文的真实比例同步趋近目标", kotlin.math.abs(panel.scaleX - 1f) < kotlin.math.abs(scale - 1f))
                    assertEquals(panel.scaleX, panel.scaleY, .0001f)
                    motion.cancel(); motion.showImmediately()
                    host.removeView(entry)
                }
            }
        } finally { main { (host.parent as ViewGroup).removeView(host) } }
    }

    @Test fun liquidWindowKeepsItsCurrentContourWhenTheGestureReverses() {
        val host = FrameLayout(activity)
        val entry = View(activity)
        val panel = DialogFlatSurface(activity)
        val tint = DialogSurfaceTint(Color.BLUE, 28f, 1f)
        main {
            activity.addContentView(host, FrameLayout.LayoutParams(-1, -1))
            host.addView(entry, FrameLayout.LayoutParams(48, 48).apply { leftMargin = 20; topMargin = 90 })
            panel.background = tint
            host.addView(panel, FrameLayout.LayoutParams(240, 320, android.view.Gravity.CENTER))
        }
        await { entry.isShown && entry.width > 0 && panel.width > 0 }
        try {
            main {
                val origin = DialogOrigin(entry)
                val motion = DialogOriginMotion(panel, origin, dialogContour = DialogLiquidContour(panel, tint))
                motion.showImmediately()
                val expanded = panel.surfaceBounds()
                val source = origin.boundsIn(host)!!
                fun clipAt(gesture: Float): Rect {
                    motion.updateBack(gesture)
                    val bounds = panel.surfaceBounds()
                    val travel = .8f * gesture
                    assertEquals(expanded.centerX() + (source.centerX() - expanded.centerX()) * travel, bounds.centerX(), 1f)
                    assertEquals(expanded.centerY() + (source.centerY() - expanded.centerY()) * travel, bounds.centerY(), 1f)
                    assertEquals(panel.scaleX, panel.scaleY, .0001f)
                    assertFalse(panel.clipToOutline)
                    return Rect(panel.clipBounds!!)
                }
                motion.beginBack()
                val recoil = clipAt(.05f)
                assertNotEquals(recoil, clipAt(.45f))
                assertEquals(recoil, clipAt(.05f))
                motion.cancelBack()
                assertEquals(recoil, panel.clipBounds)
                motion.showImmediately()
                assertNull(panel.clipBounds)
                assertEquals(1f, panel.scaleX, 0f)
                assertEquals(1f, panel.scaleY, 0f)
            }
        } finally { main { (host.parent as ViewGroup).removeView(host) } }
    }

    @Test fun dropletConnectionDrawsAcrossTheGapAndClearsAfterDetaching() = main {
        val panel = DialogFlatSurface(activity)
        val tint = DialogSurfaceTint(Color.BLUE, 36f, 1f)
        panel.background = tint
        panel.layout(0, 0, 320, 300)
        val contour = DialogLiquidContour(panel, tint)
        val body = Rect(20, 60, 300, 300)
        val droplet = RectF(134f, 326f, 186f, 378f)
        val frame = Bitmap.createBitmap(320, 368, Bitmap.Config.ARGB_8888)
        fun frameAt(progress: Float, source: RectF?) {
            frame.eraseColor(Color.TRANSPARENT)
            contour.apply(body, 36f, progress, source, 160f, 150f, 1f)
            panel.draw(Canvas(frame))
        }
        try {
            frameAt(.42f, droplet)
            for (y in 284..331) assertTrue("连接在 y=$y 连续", Color.alpha(frame.getPixel(160, y)) > 100)
            assertEquals("保留按钮中心", 0, Color.alpha(frame.getPixel(160, 352)))
            assertEquals("连接中段收窄", 0, Color.alpha(frame.getPixel(176, 317)))
            frameAt(.79f, droplet)
            assertEquals("脱离后恢复间隙", 0, Color.alpha(frame.getPixel(160, 348)))
            frameAt(.42f, droplet)
            assertTrue("回融使用同一条连接", Color.alpha(frame.getPixel(160, 317)) > 100)
            frameAt(.42f, null)
            assertEquals("普通入口没有液滴连接", 0, Color.alpha(frame.getPixel(160, 317)))
        } finally { frame.recycle() }
    }

    @Test fun dropletOpensAlongItsTravelBeforeSpreadingAcrossTheScreen() {
        val host = FrameLayout(activity)
        val button = View(activity)
        val panel = View(activity)
        main {
            activity.addContentView(host, FrameLayout.LayoutParams(-1, -1))
            host.addView(button, FrameLayout.LayoutParams(48, 48, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = 80 })
            host.addView(panel, FrameLayout.LayoutParams(240, 320, android.view.Gravity.CENTER))
        }
        await { button.isShown && button.width > 0 && panel.width > 0 }
        try {
            main {
                fun sample(): RectF {
                    val motion = DialogOriginMotion(panel, DialogOrigin(button))
                    motion.showImmediately()
                    motion.beginBack()
                    motion.updateBack(.78f)
                    return panel.surfaceBounds().also { motion.showImmediately() }
                }
                val ordinary = sample()
                button.setTag(R.id.glass_droplet_origin, true)
                val droplet = sample()
                assertEquals(ordinary.centerX(), droplet.centerX(), 1f)
                assertEquals(ordinary.centerY(), droplet.centerY(), 1f)
                assertTrue("液滴先沿纵向拉长", droplet.height() > ordinary.height() * 1.12f)
                assertTrue("横向展开稍后跟上", droplet.width() < ordinary.width() * .80f)
            }
        } finally { main { (host.parent as ViewGroup).removeView(host) } }
    }

    private fun field(value:Any,name:String)=value.javaClass.getDeclaredField(name).apply { isAccessible=true }.get(value)
    private fun main(action:()->Unit)=instrumentation.runOnMainSync(action)
    private fun await(condition:()->Boolean) { val end=SystemClock.uptimeMillis()+8000; while(SystemClock.uptimeMillis()<end) {
        var done=false;main{done=condition()};if(done)return;Thread.sleep(20)
    };fail("等待轮廓布局超时") }
}
