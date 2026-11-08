package cn.wyu.timetable.ui

import android.content.Intent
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
            val viewport = SurfaceViewport(panel,28f,28f).apply { originCornerRadius = 30f }
            viewport.render(100f,100f,60f,60f,0f)
            val circle = Outline(); panel.outlineProvider.getOutline(panel,circle)
            val bounds = Rect(); assertTrue(circle.getRect(bounds))
            assertEquals("交接首帧是圆形", minOf(bounds.width(),bounds.height()) / 2f,circle.radius,.01f)
            viewport.render(100f,100f,120f,160f,.1f)
            val middle = Outline(); panel.outlineProvider.getOutline(panel,middle)
            assertTrue(middle.radius < circle.radius && middle.radius > 28f)
            viewport.render(100f,100f,220f,300f,.25f)
            val window = Outline(); panel.outlineProvider.getOutline(panel,window)
            assertEquals("中间帧按屏幕上的圆角连续衔接",29.6875f,window.radius * panel.scaleX,.01f)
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
    private fun field(value:Any,name:String)=value.javaClass.getDeclaredField(name).apply { isAccessible=true }.get(value)
    private fun main(action:()->Unit)=instrumentation.runOnMainSync(action)
    private fun await(condition:()->Boolean) { val end=SystemClock.uptimeMillis()+8000; while(SystemClock.uptimeMillis()<end) {
        var done=false;main{done=condition()};if(done)return;Thread.sleep(20)
    };fail("等待轮廓布局超时") }
}
