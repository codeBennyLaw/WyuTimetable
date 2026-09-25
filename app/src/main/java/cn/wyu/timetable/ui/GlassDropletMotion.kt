package cn.wyu.timetable.ui

import android.view.MotionEvent
import android.view.View
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 统一处理液滴按压、拉伸和回弹。 */
internal class GlassDropletMotion(
    private val view: View,
    private val glass: LiquidGlassView?
) {
    private val density = view.resources.displayMetrics.density
    private val pull = GlassMaterial.AnchoredPull(
        view, maxStretch = 0.45f, pressSwell = 0.24f,
        damping = 0.22f, kickVelocity = 0.90f
    )
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0L

    fun onTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastX = event.rawX
                lastY = event.rawY
                lastTime = event.eventTime
                pull.press()
            }
            MotionEvent.ACTION_MOVE -> {
                pull.pull(event.rawX - downX, event.rawY - downY)
                val elapsed = (event.eventTime - lastTime).coerceAtLeast(1L)
                val speed = kotlin.math.hypot(event.rawX - lastX, event.rawY - lastY) *
                    1000f / elapsed / density
                glass?.setDispersion((0.30f + speed / 6000f).coerceAtMost(0.48f))
                lastX = event.rawX
                lastY = event.rawY
                lastTime = event.eventTime
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release()
        }
    }

    fun reset() {
        pull.reset()
        glass?.setDispersion(0.30f)
    }

    private fun release() {
        pull.release()
        glass?.setDispersion(0.30f)
    }
}
