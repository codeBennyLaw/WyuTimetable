package cn.wyu.timetable.ui

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot
import android.widget.EditText
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 只观察手势，原生编辑器负责光标、选区和放大镜。 */
internal class FieldTouchFeedback private constructor(private val field: EditText, host: GlassFieldFrame,
    private val material: View) :
    View.OnTouchListener, View.OnAttachStateChangeListener {
    private val glow = TouchGlow(material, cornerDp = null)
    private val pull = GlassMaterial.dockPull(host, reflectionView = material, raiseThrough = host,
        onFrame = host::moveWithGlass)
    private val motion = if (material is LiquidGlassView) {
        GlassMaterial.MotionEnergy { GlassMaterial.applyInteractiveMotion(material, GlassMaterial.Tier.BASE, field.context, it) }
    } else null
    private var pressing = false
    private var downX = 0f
    private var downY = 0f
    private var held = false
    private val slop = ViewConfiguration.get(field.context).scaledTouchSlop
    private val hold = Runnable {
        if (pressing) {
            held = true
            field.parent?.requestDisallowInterceptTouchEvent(true)
        }
    }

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
                held = false
                downX = event.rawX
                downY = event.rawY
                motion?.beginTouch(event)
                pull.press(event.eventTime)
                glow.show(event.x, event.y)
                field.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (pressing) {
                if (!held && hypot(event.rawX - downX, event.rawY - downY) > slop) field.removeCallbacks(hold)
                if (held) field.parent?.requestDisallowInterceptTouchEvent(true)
                // 原生编辑器和光圈使用同一局部坐标，拖拽距离从窗口坐标计算。
                glow.move(event.x, event.y)
                pull.pull(event.rawX - downX, event.rawY - downY, event.eventTime)
                motion?.trackTouch(event, field.resources.displayMetrics.density)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (pressing) {
                pressing = false
                field.removeCallbacks(hold)
                held = false
                field.parent?.requestDisallowInterceptTouchEvent(false)
                pull.release(event.eventTime, cancelled = event.actionMasked != MotionEvent.ACTION_UP)
                glow.hide()
                motion?.release()
            }
        }
        return false
    }

    private fun reset() {
        pressing = false
        field.removeCallbacks(hold)
        held = false
        field.parent?.requestDisallowInterceptTouchEvent(false)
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
        fun install(field: EditText, host: GlassFieldFrame, material: View) { FieldTouchFeedback(field, host, material) }
    }
}
