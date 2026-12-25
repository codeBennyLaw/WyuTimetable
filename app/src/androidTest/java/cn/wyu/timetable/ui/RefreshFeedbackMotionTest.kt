package cn.wyu.timetable.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.MainActivity
import cn.wyu.timetable.TimetableApplication
import cn.wyu.timetable.data.PrefsRepository
import cn.wyu.timetable.sync.RefreshCancellation
import cn.wyu.timetable.ui.academic.DataValueText
import cn.wyu.timetable.ui.feedback.FeedbackMark
import cn.wyu.timetable.ui.feedback.FeedbackMessage
import cn.wyu.timetable.ui.feedback.RefreshFeedback
import cn.wyu.timetable.ui.timetable.TimetablePage
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 在独立模拟器注入触摸并检查真实窗口像素，不访问教务或修改业务记录。 */
@RunWith(AndroidJUnit4::class)
class RefreshFeedbackMotionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val saved = mutableMapOf<String, String>()
    private lateinit var activity: MainActivity
    private lateinit var feedback: RefreshFeedback
    private lateinit var body: ViewGroup
    private var downAt = 0L
    private var touchX = 0f
    private var touchY = 0f

    @Before fun setup() {
        main {
            for (key in listOf("examCheckedDate", "scheduleCheckedDate", "themeMode")) saved[key] = AppCore.prefs.getString(key)
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString()
            AppCore.prefs.putString("examCheckedDate", today); AppCore.prefs.putString("scheduleCheckedDate", today)
            AppCore.prefs.putString("themeMode", "light")
            TimetableApplication.applyTheme(AppCore.prefs.themeMode)
        }
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main {
            val page = field(activity, "timetablePage") as TimetablePage
            feedback = refreshFeedbackOf(page)
            // 旧实现没有整体条体，用外层作为对照，仍通过真实像素暴露裁切问题。
            body = feedback.javaClass.declaredFields.firstOrNull { it.name == "body" }?.let {
                it.isAccessible = true; it.get(feedback) as ViewGroup
            } ?: feedback
            feedback.show("正在同步教务", true)
        }
        await { activity.hasWindowFocus() && feedback.isShown && feedback.height > 0 && !feedback.isLayoutRequested && appearanceSettled() }
    }

    @After fun cleanup() {
        if (downAt != 0L) touch(MotionEvent.ACTION_CANCEL, touchX, touchY)
        main {
            activity.finish()
            saved.forEach { (key, value) -> AppCore.prefs.putString(key, value) }
            TimetableApplication.applyTheme(AppCore.prefs.themeMode)
        }
    }

    @Test fun singleLineNoticesKeepTheCompactHeightWhenActionsChange() {
        val action = field(feedback, "action") as TextView
        val label = field(feedback, "label") as DataValueText
        val progress = FeedbackMessage("正在更新课表", true, FeedbackMark.PROGRESS, null)
        val result = FeedbackMessage("课表已更新", false, FeedbackMark.SUCCESS, null, autoDismissMillis = 0L)
        var viewed = false
        val notices = listOf(
            progress,
            progress.copy(cancelRefresh = RefreshCancellation()),
            result,
            result.copy(action = { viewed = true })
        )
        val preview = InstrumentationRegistry.getArguments().getString("preview") == "true"
        for (percent in listOf(100, PrefsRepository.MAX_FONT_PERCENT)) {
            for ((index, notice) in notices.withIndex()) {
                main {
                    feedback.present(notice)
                    for (view in listOf(label, action)) {
                        val size = AppFontScale.textSizePx(activity, requireNotNull(view.appTextSize).size, percent)
                        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
                    }
                }
                await { !feedback.isLayoutRequested && !label.isTransitioning }
                main {
                    assertEquals(1, label.lineCount)
                    assertEquals("单行通知高度应与普通提示一致", dp(46), feedback.height)
                    val hasAction = notice.cancelRefresh != null || notice.action != null
                    assertEquals(hasAction, action.isShown)
                    if (hasAction) {
                        assertEquals(feedback.height, action.height)
                        assertTrue(action.layout.height <= action.height)
                    }
                }
                if (preview) capture("notice-$percent-$index")
            }
        }
        main { action.performClick(); assertTrue(viewed) }
    }

    @Test fun draggingDrawsBeyondAllFourOriginalEdgesEvenDuringAFade() {
        lateinit var marker: View
        main {
            marker = View(activity).apply {
                background = GradientDrawable().apply { setColor(Color.MAGENTA); cornerRadius = dp(20).toFloat() }
            }
            body.addView(marker, ViewGroup.LayoutParams(-1, -1))
            marker.measure(View.MeasureSpec.makeMeasureSpec(body.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(body.height, View.MeasureSpec.EXACTLY))
            marker.layout(0, 0, body.width, body.height)
        }
        await { marker.width > 0 }
        val original = rect(feedback)
        for ((dx, dy) in listOf(-dp(75) to 0, dp(75) to 0, 0 to -dp(48), 0 to dp(48))) {
            press(original)
            touch(MotionEvent.ACTION_MOVE, original.exactCenterX() + dx, original.exactCenterY() + dy)
            SystemClock.sleep(220)
            // 检查按压放大、拖拽和半透明绘制时，条体能越过原布局边界。
            val x = if (dx < 0) original.left - dp(1) else if (dx > 0) original.right + dp(1) else original.centerX()
            val y = if (dy < 0) original.top - dp(1) else if (dy > 0) original.bottom + dp(1) else original.centerY()
            for (alpha in listOf(1f, .5f)) {
                main { feedback.alpha = alpha }
                SystemClock.sleep(80)
                val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
                val color = screenshot.getPixel(x, y)
                val visible = Color.red(color) > 180 && Color.blue(color) > 180 && Color.green(color) < 190
                if (!visible) java.io.File(activity.getExternalFilesDir(null), "411-feedback-clipped-edge.png").outputStream().use {
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                screenshot.recycle()
                assertTrue("方向($dx,$dy)、透明度$alpha 的边缘被截断：${Integer.toHexString(color)}", visible)
            }
            touch(MotionEvent.ACTION_CANCEL, touchX, touchY)
            awaitRest()
            main { feedback.alpha = 1f }
        }
        main { body.removeView(marker) }
    }

    @Test fun glassAndTextMoveTogetherThenReturnAfterReleaseOrCancel() {
        val original = rect(feedback)
        for (end in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL)) {
            press(original)
            await { body.scaleX > 1.005f && body.scaleY > 1.005f }
            touch(MotionEvent.ACTION_MOVE, original.exactCenterX() + dp(60), original.exactCenterY() - dp(35))
            await { body.translationX > dp(1) && body.translationY < -dp(1) }
            main {
                assertSame("文字随条体一起运动", body, (field(feedback, "contentRow") as View).parent)
                assertSame("玻璃随条体一起运动", body, (field(feedback, "material") as View).parent)
                assertEquals("拖动不改变提示的布局锚点", original, rect(feedback))
            }
            capture("411-feedback-drag-${if (end == MotionEvent.ACTION_UP) "release" else "cancel"}")
            touch(end, touchX, touchY)
            awaitRest()
            main { assertTrue(feedback.isShown) }
        }
    }

    @Test fun draggedResultExpiresAndLetsTheNextNoticeAppearBeforeRelease() {
        main { feedback.show("同步完成", false) }
        await { feedback.contentDescription == "同步完成" && appearanceSettled() }
        val bounds = rect(feedback)
        press(bounds)
        touch(MotionEvent.ACTION_MOVE, bounds.exactCenterX() + dp(60), bounds.exactCenterY() - dp(35))
        await { body.translationX > dp(1) && body.translationY < -dp(1) }
        val next = RefreshFeedback(activity, field(activity, "scene") as ViewGroup)
        main { next.show("正在更新体测", true) }
        await { feedback.visibility == View.GONE && next.isShown }
        awaitRest()
        touch(MotionEvent.ACTION_UP, touchX, touchY)
        main { assertTrue("旧手势松手不影响后续提示", next.isShown) }
    }

    @Test fun feedbackLiftsAndUnfoldsAtItsOwnPositionAndContinuesWhenReopened() {
        val preview = InstrumentationRegistry.getArguments().getString("preview") == "true"
        main { (field(feedback, "hide") as Runnable).run() }
        await { feedback.visibility == View.GONE }
        val frames = mutableListOf<Float>()
        val poses = mutableListOf<Pair<Float, Float>>()
        val envelope = field(feedback, "appearance") as View
        val observer = android.view.ViewTreeObserver.OnPreDrawListener {
            if (feedback.visibility == View.VISIBLE) {
                frames += feedback.alpha
                poses += envelope.translationY to envelope.scaleY
                assertEquals("布局锚点不参与收放", 1f, feedback.scaleX, 0f)
                assertEquals("布局锚点不参与收放", 1f, feedback.scaleY, 0f)
            }
            true
        }
        main {
            feedback.viewTreeObserver.addOnPreDrawListener(observer)
            feedback.show("正在更新课表", true)
            assertEquals(0f, feedback.alpha, 0f)
        }
        try {
            await { appearanceSettled() }
            if (preview) SystemClock.sleep(700)
            main {
                assertTrue("入场存在中间透明度", frames.any { it > .05f && it < .95f })
                assertTrue("提示从自身位置上浮舒展", poses.any { (y, scale) -> y > dp(1) && scale in .87f.. .98f })
                feedback.show("阶段二", true, shortMessage = "正在更新课表")
                assertEquals("进度更新不重新入场", 1f, feedback.alpha, 0f)
                assertTrue(appearanceSettled())
                frames.clear()
                (field(feedback, "hide") as Runnable).run()
            }
            await { feedback.alpha in .1f.. .9f }
            main {
                val alpha = feedback.alpha
                val y = envelope.translationY
                val scale = envelope.scaleY
                feedback.show("正在更新课表", true)
                assertEquals("退场反向承接当前透明度", alpha, feedback.alpha, .001f)
                assertEquals("反向不重置位移", y, envelope.translationY, .001f)
                assertEquals("反向不重置形状", scale, envelope.scaleY, .001f)
            }
            await { appearanceSettled() }
            if (preview) SystemClock.sleep(700)
            main { frames.clear(); poses.clear(); (field(feedback, "hide") as Runnable).run() }
            await { feedback.visibility == View.GONE }
            main {
                assertTrue("退场存在中间透明度", frames.any { it > .05f && it < .95f })
                assertTrue("退出时下沉收拢", poses.any { (y, scale) -> y > dp(1) && scale < .97f })
            }
        } finally { main { feedback.viewTreeObserver.removeOnPreDrawListener(observer) } }
    }

    @Test fun disabledSystemAnimationsShowAndHideTheFeedbackImmediately() {
        val resolver = activity.contentResolver
        val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
        val previous = android.provider.Settings.Global.getString(resolver, key)
        fun setScale(value: String?) {
            instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.WRITE_SECURE_SETTINGS")
            try { android.provider.Settings.Global.putString(resolver, key, value) }
            finally { instrumentation.uiAutomation.dropShellPermissionIdentity() }
        }
        try {
            setScale("0")
            await { !android.animation.ValueAnimator.areAnimatorsEnabled() }
            main {
                (field(feedback, "hide") as Runnable).run()
                assertEquals(View.GONE, feedback.visibility)
                feedback.show("正在更新课表", true, updateInPlace = true)
                assertEquals(1f, feedback.alpha, 0f)
                assertTrue(appearanceSettled())
                val indicator = feedbackIndicatorOf(feedback)
                assertTrue(indicator.isSpinning)
                feedback.show("课表已更新", false, updateInPlace = true)
                assertFalse(indicator.isSpinning)
                assertEquals(FeedbackMark.SUCCESS, indicator.mark)
                assertFalse(indicator.isMorphing)
                (field(feedback, "hide") as Runnable).run()
                assertEquals(View.GONE, feedback.visibility)
            }
        } finally {
            setScale(previous)
            await { android.animation.ValueAnimator.areAnimatorsEnabled() == ((previous?.toFloatOrNull() ?: 1f) != 0f) }
        }
    }

    private fun appearanceSettled(): Boolean {
        val envelope = field(feedback, "appearance") as View
        val motion = field(field(feedback, "appearanceMotion")!!, "spring") as? androidx.dynamicanimation.animation.SpringAnimation
        return motion?.isRunning != true && kotlin.math.abs(envelope.translationY) < .1f && kotlin.math.abs(envelope.scaleY - 1f) < .001f
    }

    private fun press(bounds: Rect) {
        downAt = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY())
        SystemClock.sleep(180)
    }
    private fun touch(action: Int, x: Float, y: Float) {
        touchX = x; touchY = y
        val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x, y, 0)
        try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) downAt = 0L
    }
    private fun awaitRest() = await {
        kotlin.math.abs(body.translationX) < .1f && kotlin.math.abs(body.translationY) < .1f &&
            kotlin.math.abs(body.scaleX - 1f) < .001f && kotlin.math.abs(body.scaleY - 1f) < .001f
    }
    private fun rect(view: View): Rect {
        val xy = IntArray(2); view.getLocationOnScreen(xy)
        return Rect(xy[0], xy[1], xy[0] + view.width, xy[1] + view.height)
    }
    private fun capture(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
        java.io.File(activity.getExternalFilesDir(null), "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)
    private fun dp(value: Int) = Glass.dp(activity, value)
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < end) {
            var ready = false; main { ready = check() }; if (ready) return
            SystemClock.sleep(25)
        }
        fail("等待提示交互状态超时")
    }
}
