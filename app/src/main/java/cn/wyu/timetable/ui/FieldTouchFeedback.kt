package cn.wyu.timetable.ui

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.EditText
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.hypot

/** 仅观察输入手势；光标、选字、输入法和父容器滚动仍由系统处理。 */
internal class FieldTouchFeedback private constructor(private val field: EditText) :
    View.OnTouchListener, View.OnAttachStateChangeListener {
    private val glow = TouchGlow(field, cornerDp = 20)
    private val pull = GlassMaterial.AnchoredPull(field,
        maxStretch = .015f, pressSwell = .015f, damping = .72f, maxDragDp = 2f)
    private val slop = ViewConfiguration.get(field.context).scaledTouchSlop
    private var pressing = false
    private var held = false
    private var downX = 0f
    private var downY = 0f
    private var grabX = 0f
    private val hold = Runnable {
        if (pressing && field.isEnabled && field.isAttachedToWindow) {
            held = true
            pull.press()
        }
    }

    init {
        field.overlay.add(glow)
        field.setOnTouchListener(this)
        field.addOnAttachStateChangeListener(this)
    }

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (!field.isEnabled) {
            finish(reset = true)
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressing = true
                held = false
                downX = event.rawX
                downY = event.rawY
                grabX = event.x
                glow.show(event.x, event.y)
                field.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (pressing) {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                glow.move(event.x, event.y)
                if (held) pull.pullFromAnchor(dx, dy, grabX, field.width)
                else if (hypot(dx, dy) > slop) field.removeCallbacks(hold)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> finish()
        }
        // 不占用触摸，也不改长按监听或拦截父容器；保留 EditText 原生编辑交互。
        return false
    }

    private fun finish(reset: Boolean = false) {
        pressing = false
        held = false
        field.removeCallbacks(hold)
        if (reset) { pull.reset(); glow.reset() }
        else { pull.release(); glow.hide() }
    }

    override fun onViewAttachedToWindow(view: View) { field.overlay.add(glow) }

    override fun onViewDetachedFromWindow(view: View) {
        finish(reset = true)
        field.overlay.remove(glow)
    }

    companion object {
        private val installed = WeakHashMap<EditText, WeakReference<FieldTouchFeedback>>()

        fun install(field: EditText) {
            if (installed[field]?.get() != null) return
            installed[field] = WeakReference(FieldTouchFeedback(field))
        }
    }
}
