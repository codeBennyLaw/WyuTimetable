package cn.wyu.timetable.ui

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.MainActivity
import com.qmdeve.liquidglass.Config
import com.qmdeve.liquidglass.LiquidGlass
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** 对照真实屏幕底图，检查玻璃缩放与跨窗口采样不会错位。 */
@RunWith(AndroidJUnit4::class)
class GlassSamplingAlignmentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var root: FrameLayout
    private lateinit var source: FrameLayout
    private var dialog: Dialog? = null
    private val density get() = activity.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)

    @Before fun setUp() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            root = FrameLayout(activity)
            source = FrameLayout(activity).apply {
                addView(object : View(activity) {
                    private val paint = Paint()
                    override fun onDraw(canvas: Canvas) {
                        val cell = dp(17)
                        val colors = intArrayOf(Color.rgb(30, 130, 170), Color.rgb(235, 195, 80), Color.rgb(220, 240, 245))
                        for (y in 0..height / cell) for (x in 0..width / cell) {
                            paint.color = colors[(x + 2 * y) % colors.size]
                            canvas.drawRect((x * cell).toFloat(), (y * cell).toFloat(),
                                ((x + 1) * cell).toFloat(), ((y + 1) * cell).toFloat(), paint)
                        }
                    }
                }, ViewGroup.LayoutParams(-1, -1))
            }
            root.addView(source, FrameLayout.LayoutParams(-1, -1))
            activity.setContentView(root)
        }
        Thread.sleep(250)
    }

    @After fun tearDown() = main {
        dialog?.dismiss()
        activity.finish()
    }

    private fun lens() = LiquidGlass(activity, Config().apply {
        CHROMA_MULTIPLIER = 1f
        SURFACE_ALPHA = 1f
        CORNER_RADIUS_PX = dp(8).toFloat()
    }).apply { init(source) }

    @Test fun scaledGlassAndAncestorsKeepSourcePixelsAlignedOnBothSides() {
        lateinit var glass: LiquidGlass
        main {
            source.scaleX = 1.04f
            source.translationX = dp(3).toFloat()
            val holder = FrameLayout(activity).apply {
                scaleX = 1.05f
                scaleY = 1.03f
                scrollTo(dp(5), dp(3))
            }
            root.addView(holder, FrameLayout.LayoutParams(dp(250), dp(150)).apply {
                leftMargin = dp(60); topMargin = dp(230)
            })
            glass = lens().apply { scaleX = 1.18f; scaleY = 1.12f }
            holder.addView(glass, FrameLayout.LayoutParams(dp(175), dp(100)).apply {
                leftMargin = dp(28); topMargin = dp(15)
            })
        }
        for (direction in listOf(-1, 1)) {
            main { glass.translationX = dp(32).toFloat() * direction; glass.translationY = dp(7).toFloat() }
            assertAligned(glass)
        }
    }

    @Test fun scaledDialogGlassKeepsActivityPixelsAlignedAcrossWindowOrigins() {
        lateinit var glass: LiquidGlass
        main {
            val holder = FrameLayout(activity)
            glass = lens().apply { scaleX = 1.16f; scaleY = 1.09f }
            holder.addView(glass, FrameLayout.LayoutParams(dp(170), dp(100), Gravity.CENTER))
            dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar).apply {
                setContentView(holder)
                window!!.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                window!!.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                show()
                window!!.setLayout(dp(250), dp(170))
            }
        }
        for (direction in listOf(-1, 1)) {
            main { glass.translationX = dp(15).toFloat() * direction }
            assertAligned(glass)
        }
    }

    private fun assertAligned(glass: LiquidGlass) {
        main { glass.visibility = View.INVISIBLE }
        Thread.sleep(150)
        val before = instrumentation.uiAutomation.takeScreenshot()!!
        lateinit var bounds: RectF
        main {
            glass.visibility = View.VISIBLE
            glass.invalidate()
            val transform = Matrix()
            glass.transformMatrixToGlobal(transform)
            bounds = RectF(0f, 0f, glass.width.toFloat(), glass.height.toFloat())
            transform.mapRect(bounds)
        }
        Thread.sleep(200)
        main {
            assertTrue(glass.isHardwareAccelerated)
            assertNotNull("需要实际运行原生玻璃着色器", LiquidGlass::class.java.getDeclaredField("impl")
                .apply { isAccessible = true }.get(glass))
        }
        val after = instrumentation.uiAutomation.takeScreenshot()!!
        var checked = 0
        var mismatches = 0
        try {
            for (row in 2..8) for (column in 2..8) {
                val x = (bounds.left + bounds.width() * column / 10f).toInt()
                val y = (bounds.top + bounds.height() * row / 10f).toInt()
                val expected = before.getPixel(x, y)
                // 避开底图色块边缘，避免两次纹理过滤的抗锯齿差异。
                if ((-2..2).any { dx -> (-2..2).any { dy -> difference(expected, before.getPixel(x + dx, y + dy)) > 5 } }) continue
                checked++
                if (difference(expected, after.getPixel(x, y)) > 12) mismatches++
            }
            assertTrue("底图对照点不足：$checked", checked >= 15)
            assertTrue("缩放后的玻璃采样偏离底图：$mismatches/$checked", mismatches <= 2)
        } finally {
            before.recycle(); after.recycle()
        }
    }

    private fun difference(a: Int, b: Int) = maxOf(abs(Color.red(a) - Color.red(b)),
        abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)))
}
