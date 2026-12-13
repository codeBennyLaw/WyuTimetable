package cn.wyu.timetable.ui

import android.view.MotionEvent
import android.view.View
import android.widget.EditText

/** 只观察手势，原生编辑器负责光标、选区和放大镜。 */
internal class FieldTouchFeedback private constructor(private val field: EditText, material: View) :
    View.OnTouchListener, View.OnAttachStateChangeListener {
    private val glow = TouchGlow(field, cornerDp = null)
    private val pull = GlassMaterial.AnchoredPull(material,
        maxStretch = .025f, pressSwell = .026f, damping = .58f, maxDragDp = 5f)
    private var pressing = false
    private var downX = 0f
    private var downY = 0f
    private var grabX = 0f

    init {
        field.overlay.add(glow)
        field.setOnTouchListener(this)
        field.addOnAttachStateChangeListener(this)
    }

    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (!field.isEnabled) {
            reset()
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressing = true
                downX = event.rawX
                downY = event.rawY
                grabX = event.x
                pull.press(event.eventTime)
                glow.show(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> if (pressing) {
                pull.pullFromAnchor(event.rawX - downX, event.rawY - downY, grabX, field.width, event.eventTime)
                glow.move(event.x, event.y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (pressing) {
                pressing = false
                pull.release(event.eventTime, cancelled = event.actionMasked != MotionEvent.ACTION_UP)
                glow.hide()
            }
        }
        return false
    }

    private fun reset() {
        pressing = false
        pull.reset()
        glow.reset()
    }

    override fun onViewAttachedToWindow(view: View) { field.overlay.add(glow) }

    override fun onViewDetachedFromWindow(view: View) {
        reset()
        field.overlay.remove(glow)
    }

    companion object {
        fun install(field: EditText, material: View) { FieldTouchFeedback(field, material) }
    }
}
