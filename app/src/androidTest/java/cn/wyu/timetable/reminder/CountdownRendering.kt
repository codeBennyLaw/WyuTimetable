package cn.wyu.timetable.reminder

import android.app.Notification
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import java.io.File

/** 渲染系统提供的模板，检查正文数字实际可见，而非仅检查 Chronometer extras。 */
internal fun assertNativeCountdownVisible(notification: Notification, label: String, artifact: String? = null,
    expanded: Boolean = false) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    val body = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    val clock = Regex("^${Regex.escape(label)} \\d{2,}:\\d{2}:\\d{2}").find(body)
    assertNotNull("正文应直接显示数字倒计时：$body", clock)
    instrumentation.runOnMainSync {
        for (scale in listOf(1f, 1.3f)) {
            val config = Configuration(context.resources.configuration).apply { fontScale = scale }
            val themed = context.createConfigurationContext(config)
            val builder = Notification.Builder.recoverBuilder(themed, notification)
            val remote = if (expanded) builder.createBigContentView()!! else builder.createContentView()
            val root = remote.apply(themed, FrameLayout(themed))
            val density = themed.resources.displayMetrics.density
            root.measure(View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((600 * density).toInt(), View.MeasureSpec.AT_MOST))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup)
                (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
            val allText = descendants(root).filterIsInstance<TextView>()
            val texts = allText.filter { text ->
                var ancestor: View? = text
                var visible = true
                while (ancestor != null) {
                    visible = visible && ancestor.visibility == View.VISIBLE && ancestor.alpha > 0f
                    ancestor = ancestor.parent as? View
                }
                visible && text.text.toString() == body
            }
            assertTrue("系统模板应显示正文数字，fontScale=$scale, expanded=$expanded, text=${allText.map { it.text.toString() to it.visibility }}",
                texts.isNotEmpty())
            assertTrue("数字不能被省略，fontScale=$scale", texts.any { text ->
                val layout = text.layout
                layout != null && layout.lineCount > 0 &&
                    (layout.getEllipsisCount(0) == 0 || layout.getEllipsisStart(0) > clock!!.range.last)
            })
            if (artifact != null) {
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                File(context.getExternalFilesDir(null), "$artifact-$scale.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
        }
    }
}
