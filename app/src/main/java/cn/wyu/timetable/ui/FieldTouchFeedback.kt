package cn.wyu.timetable.ui

import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 只观察手势，原生编辑器负责光标、选区和放大镜。 */
internal class FieldTouchFeedback private constructor(private val field: EditText, private val material: View,
    dockAction: Boolean) :
    View.OnTouchListener, View.OnAttachStateChangeListener {
    private val glow = TouchGlow(material, cornerDp = null)
    private val editorToMaterial = Matrix()
    private val touchPoint = FloatArray(2)
    private val pull = if (dockAction) GlassMaterial.dockActionPull(material) else
        GlassMaterial.AnchoredPull(material, maxStretch = .025f, pressSwell = .026f, damping = .58f, maxDragDp = 5f)
    private val motion = if (dockAction && material is LiquidGlassView) {
        GlassMaterial.MotionEnergy { GlassMaterial.applyInteractiveMotion(material, GlassMaterial.Tier.BASE, field.context, it) }
    } else null
    private var pressing = false
    private var downX = 0f
    private var downY = 0f
    private var grabX = 0f

    init {
        material.overlay.add(glow)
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
                motion?.beginTouch(event)
                pull.press(event.eventTime)
                positionGlow(event)
                glow.show(touchPoint[0], touchPoint[1])
            }
            MotionEvent.ACTION_MOVE -> if (pressing) {
                pull.pullFromAnchor(event.rawX - downX, event.rawY - downY, grabX, field.width, event.eventTime)
                positionGlow(event)
                glow.move(touchPoint[0], touchPoint[1])
                motion?.trackTouch(event, field.resources.displayMetrics.density)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (pressing) {
                pressing = false
                pull.release(event.eventTime, cancelled = event.actionMasked != MotionEvent.ACTION_UP)
                glow.hide()
                motion?.release()
            }
        }
        return false
    }

    private fun positionGlow(event: MotionEvent) {
        // 输入坐标留给系统选字，光效使用移动后的玻璃坐标。
        material.matrix.invert(editorToMaterial)
        touchPoint[0] = event.x + field.left - material.left
        touchPoint[1] = event.y + field.top - material.top
        editorToMaterial.mapPoints(touchPoint)
    }

    private fun reset() {
        pressing = false
        pull.reset()
        glow.reset()
        motion?.reset()
    }

    override fun onViewAttachedToWindow(view: View) { material.overlay.add(glow) }

    override fun onViewDetachedFromWindow(view: View) {
        reset()
        material.overlay.remove(glow)
    }

    companion object {
        fun install(field: EditText, material: View, dockAction: Boolean) { FieldTouchFeedback(field, material, dockAction) }
    }
}
