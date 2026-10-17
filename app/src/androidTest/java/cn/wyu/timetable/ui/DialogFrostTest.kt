package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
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
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** 用真实 GPU 截图检查边缘扩散，单纯的透明渐变无法通过此检查。 */
@RunWith(AndroidJUnit4::class)
class DialogFrostTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private var dialog: Dialog? = null
    private val saved = mutableMapOf<String, String>()

    @Before fun setUp() {
        main {
            listOf("examCheckedDate", "scheduleCheckedDate").forEach {
                saved[it] = AppCore.prefs.getString(it)
                AppCore.prefs.putString(it, LocalDate.now(ZoneId.of("Asia/Shanghai")).toString())
            }
        }
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }

    @After fun tearDown() = main {
        dialog?.dismiss()
        activity.finish()
        saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
    }

    @Test fun bothEdgesBecomeProgressivelyBlurredAndFollowScrollingWhileActionsStayClearAndClickable() {
        lateinit var column: DialogFrostedColumn
        lateinit var scroll: ScrollView
        lateinit var confirm: TextView
        var clicked = false
        main {
            val pattern = object : View(activity) {
                private val paint = Paint()
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), Glass.dp(context, 1600))
                }
                override fun onDraw(canvas: Canvas) {
                    val bar = Glass.dp(context, 24)
                    val band = Glass.dp(context, 80)
                    for (row in 0..height / band) for (col in 0..width / bar) {
                        paint.color = if ((col + row) % 2 == 0) Color.WHITE else Color.BLACK
                        canvas.drawRect((col * bar).toFloat(), (row * band).toFloat(),
                            ((col + 1) * bar).toFloat(), ((row + 1) * band).toFloat(), paint)
                    }
                }
            }
            dialog = GlassDialog.show(activity, "渐变遮罩", content = pattern, positive = "确定", onPositive = { clicked = true })
            val views = descendants(dialog!!.window!!.decorView)
            column = views.filterIsInstance<DialogFrostedColumn>().single()
            scroll = views.filterIsInstance<ScrollView>().single()
            confirm = views.filterIsInstance<TextView>().single { it.text == "确定" }
        }
        Thread.sleep(500)
        main { scroll.scrollTo(0, Glass.dp(context, 300)) }
        Thread.sleep(350)
        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
        val position = IntArray(2)
        var top = 0
        var bottom = 0
        var width = 0
        var height = 0
        main {
            column.getLocationOnScreen(position)
            top = scroll.top; bottom = scroll.bottom; width = column.width; height = column.height
        }
        val nearTop = position[1] + top - Glass.dp(context, 2)
        val farTop = position[1] + Glass.dp(context, 8)
        val nearBottom = position[1] + bottom + Glass.dp(context, 2)
        val farBottom = position[1] + height - Glass.dp(context, 8)
        fun softness(y: Int, left: Float, right: Float): Float {
            val pixels = (position[0] + (width * left).toInt() until position[0] + (width * right).toInt())
                .map { Color.red(bitmap.getPixel(it, y)) }
            val low = pixels.min(); val high = pixels.max()
            assertTrue("条纹应透过遮罩显示", high - low > 12)
            return pixels.count { it > low + (high - low) * .15f && it < high - (high - low) * .15f }.toFloat() / pixels.size
        }
        val topNear = softness(nearTop, .57f, .9f)
        val topFar = softness(farTop, .57f, .9f)
        val bottomNear = softness(nearBottom, .1f, .38f)
        val bottomFar = softness(farBottom, .1f, .38f)
        assertTrue("顶部远处应比靠近正文处更模糊: $topNear → $topFar", topFar > topNear + .2f)
        assertTrue("底部远处应比靠近正文处更模糊: $bottomNear → $bottomFar", bottomFar > bottomNear + .2f)
        val clear = softness(position[1] + top + Glass.dp(context, 16), .57f, .9f)
        assertTrue("正文仍应清晰: $clear", clear < .1f)
        File(context.getExternalFilesDir(null), "dialog-frost-stripes.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        main { scroll.scrollBy(0, Glass.dp(context, 80)) }
        Thread.sleep(250)
        val moved = instrumentation.uiAutomation.takeScreenshot()!!
        val difference = (position[0] + (width * .57f).toInt() until position[0] + (width * .9f).toInt())
            .map { abs(Color.red(bitmap.getPixel(it, nearTop)) - Color.red(moved.getPixel(it, nearTop))) }.average()
        assertTrue("遮罩内的内容要随正文滚动: $difference", difference > 25)
        bitmap.recycle(); moved.recycle()
        main {
            val row = confirm.parent as ViewGroup
            assertEquals(Glass.dp(context, 10), confirm.top)
            assertEquals(Glass.dp(context, 10), row.height - confirm.bottom)
            assertEquals(1f, confirm.alpha, 0f)
            assertTrue(confirm.performClick())
            assertTrue(clicked)
        }
    }

    private fun descendants(root: View): List<View> = listOf(root) + if (root is ViewGroup)
        (0 until root.childCount).flatMap { descendants(root.getChildAt(it)) } else emptyList()
    private fun main(work: () -> Unit) = instrumentation.runOnMainSync(work)
}
