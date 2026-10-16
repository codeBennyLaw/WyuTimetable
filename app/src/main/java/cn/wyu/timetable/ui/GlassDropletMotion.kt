package cn.wyu.timetable.ui

import android.view.MotionEvent
import android.view.View
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 液滴沿数值轨道移动，触摸只叠加少量平移、鼓起和光感。 */
internal class GlassDropletMotion(
    private val view: View,
    private val glass: LiquidGlassView?,
    cornerDp: Int
) {
    private val density = view.resources.displayMetrics.density
    private val pull = GlassMaterial.AnchoredPull(
        view, maxStretch = 0.055f, pressSwell = 0.12f,
        damping = 0.62f, maxDragDp = 2.5f
    )
    private val glow = TouchGlow(view, cornerDp)
    private val location = IntArray(2)
    private var pressing = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0L
    private var motionAt = 0L

    fun attach() { view.overlay.add(glow) }

    fun onTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressing = true
                downX = event.rawX
                downY = event.rawY
                lastX = event.rawX
                lastY = event.rawY
                lastTime = event.eventTime
                motionAt = 0L
                pull.press()
                moveGlow(event, show = true)
            }
            MotionEvent.ACTION_MOVE -> if (pressing) {
                // 主位移由控件数值决定，避免额外跟手偏移放大读数误差。
                pull.pull((event.rawX - downX) * 0.12f, (event.rawY - downY) * 0.60f)
                moveGlow(event)
                val elapsed = (event.eventTime - lastTime).coerceAtLeast(1L)
                val speed = kotlin.math.hypot(event.rawX - lastX, event.rawY - lastY) *
                    1000f / elapsed / density
                if (event.eventTime - motionAt >= 48L) {
                    updateOptics(speed)
                    motionAt = event.eventTime
                }
                lastX = event.rawX
                lastY = event.rawY
                lastTime = event.eventTime
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> release()
        }
    }

    fun reset() {
        pressing = false
        pull.reset()
        glow.reset()
        view.overlay.remove(glow)
        updateOptics()
    }

    private fun release() {
        pressing = false
        pull.release()
        glow.hide()
        updateOptics()
    }

    private fun updateOptics(speedDp: Float = 0f) {
        val boost = (speedDp / 2600f).coerceIn(0f, 1f)
        glass?.setDispersion(0.30f + boost * 0.18f)
        glass?.setRefractionOffset((4f + boost * 2f) * density)
    }

    private fun moveGlow(event: MotionEvent, show: Boolean = false) {
        view.getLocationOnScreen(location)
        val x = (event.rawX - location[0]) / view.scaleX
        val y = (event.rawY - location[1]) / view.scaleY
        if (show) glow.show(x, y) else glow.move(x, y)
    }
}
