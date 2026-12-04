package cn.wyu.timetable.ui.dialog

import android.graphics.Canvas
import android.graphics.Matrix
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView

/** 从当前弹窗表面画到目标按钮之前，不把按钮自身或后面的兄弟节点纳入采样。 */
internal object DialogButtonScene {
    fun drawBelow(canvas: Canvas, surface: ViewGroup, button: View, transform: Matrix, step: Matrix): Boolean {
        transform.reset()
        var current = button
        while (current !== surface) {
            val parent = current.parent as? ViewGroup ?: return false
            step.set(current.matrix)
            step.postTranslate((current.left - parent.scrollX).toFloat(), (current.top - parent.scrollY).toFloat())
            transform.postConcat(step)
            current = parent
        }
        if (!transform.invert(step)) return false
        val save = canvas.save()
        try { canvas.concat(step); drawPrefix(canvas, surface, button) }
        finally { canvas.restoreToCount(save) }
        return true
    }

    private fun drawPrefix(canvas: Canvas, group: ViewGroup, target: View) {
        var branch = target
        while (branch.parent !== group) branch = branch.parent as? View ?: return
        group.background?.let { background ->
            val save = canvas.save()
            canvas.translate(group.scrollX.toFloat(), group.scrollY.toFloat())
            background.setBounds(0, 0, group.width, group.height)
            background.draw(canvas)
            canvas.restoreToCount(save)
        }
        val save = canvas.save()
        if (group.clipChildren || group is ScrollView)
            canvas.clipRect(group.scrollX, group.scrollY, group.scrollX + group.width, group.scrollY + group.height)
        if (group.clipToPadding) canvas.clipRect(group.scrollX + group.paddingLeft, group.scrollY + group.paddingTop,
            group.scrollX + group.width - group.paddingRight, group.scrollY + group.height - group.paddingBottom)
        try {
            val drawnBody = (group as? DialogFrostedColumn)?.drawSamplingUnderlay(canvas, target)
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child === target) break
                if (child !== drawnBody && child.visibility == View.VISIBLE && child.alpha > 0f) {
                    val childSave = canvas.save()
                    canvas.translate(child.left.toFloat(), child.top.toFloat())
                    canvas.concat(child.matrix)
                    canvas.translate(-child.scrollX.toFloat(), -child.scrollY.toFloat())
                    try {
                        if (child === branch) drawPrefix(canvas, child as ViewGroup, target)
                        else {
                            val fade = if (child.alpha < 1f) canvas.saveLayerAlpha(null, (child.alpha * 255).toInt()) else -1
                            try { child.draw(canvas) } finally { if (fade >= 0) canvas.restoreToCount(fade) }
                        }
                    } finally { canvas.restoreToCount(childSave) }
                }
                if (child === branch) break
            }
        } finally { canvas.restoreToCount(save) }
    }
}
