package cn.wyu.timetable.ui

import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import java.lang.ref.WeakReference

/** 在打开和关闭时分别读取来源位置，兼容滚动、分页位移和窗口边距。 */
class DialogOrigin(view: View, private val localBounds: (() -> RectF?)? = null) {
    companion object {
        /** 只在当前操作的调用栈内传递；异步入口需要显式保存，避免串到后来的操作。 */
        internal var current: DialogOrigin? = null
            private set

        internal fun <T> withOrigin(origin: DialogOrigin?, action: () -> T): T {
            val previous = current
            current = origin
            return try { action() } finally { current = previous }
        }
    }
    private val source = WeakReference(view)
    private var explicitRoundness: Float? = null

    internal fun withRoundness(value: Float) = apply { explicitRoundness = value.coerceIn(0f, 1f) }

    internal fun roundness(): Float? {
        explicitRoundness?.let { return it }
        val view = source.get() ?: return null
        val outline = Outline()
        view.outlineProvider?.getOutline(view, outline)
        val rect = Rect()
        if (!outline.getRect(rect) || minOf(rect.width(), rect.height()) <= 0) return null
        return (outline.radius * 2f / minOf(rect.width(), rect.height())).coerceIn(0f, 1f)
    }

    internal fun prepare() {
        source.get()?.let { view ->
            AnchoredTouch.handoff(view)
            view.isPressed = false
            view.jumpDrawablesToCurrentState()
        }
    }

    internal fun windowToken(): android.os.IBinder? = source.get()?.windowToken

    internal fun boundsIn(parent: View): RectF? {
        val view = source.get() ?: return null
        if (!view.isAttachedToWindow || !view.isShown || !parent.isAttachedToWindow) return null
        val visible = Rect()
        // 不使用带有控件自身 scrollX/Y 的局部内容坐标，单行文字滚动也不改变入口外框。
        if (!view.getGlobalVisibleRect(visible)) return null
        val visibleOnScreen = RectF(visible)
        val rootToScreen = Matrix()
        screenMatrix(view.rootView, rootToScreen)
        rootToScreen.mapRect(visibleOnScreen)
        val bounds = if (localBounds == null) RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
            else localBounds.invoke()?.let(::RectF) ?: return null
        val toScreen = Matrix()
        screenMatrix(view, toScreen)
        toScreen.mapRect(bounds)
        if (!bounds.intersect(visibleOnScreen) || bounds.width() < 1f || bounds.height() < 1f) return null
        val parentToScreen = Matrix()
        screenMatrix(parent, parentToScreen)
        val toParent = Matrix()
        if (!parentToScreen.invert(toParent)) return null
        toParent.mapRect(bounds)
        return bounds
    }

    /** 不调用 Android 10 才公开的坐标 API，Android 8–9 也可沿卡片展开。 */
    private fun screenMatrix(view: View, matrix: Matrix) {
        val parent = view.parent as? View
        if (parent != null) {
            screenMatrix(parent, matrix)
            matrix.preTranslate(-parent.scrollX.toFloat(), -parent.scrollY.toFloat())
            matrix.preTranslate(view.left.toFloat(), view.top.toFloat())
            matrix.preConcat(view.matrix)
        } else {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            matrix.set(view.matrix)
            val point = floatArrayOf(0f, 0f)
            matrix.mapPoints(point)
            matrix.postTranslate(location[0] - point[0], location[1] - point[1])
        }
    }
}

/** 点击、键盘和无障碍激活共用实际控件的位置，不接管原生触摸分发。 */
internal fun View.setOnDialogClickListener(action: (View) -> Unit) {
    setOnClickListener { clicked ->
        if (GlassDialog.canInteract(clicked)) DialogOrigin.withOrigin(DialogOrigin(clicked)) { action(clicked) }
    }
}

internal fun View.setOnDialogLongClickListener(action: (View) -> Boolean) {
    setOnLongClickListener { clicked ->
        GlassDialog.canInteract(clicked) && DialogOrigin.withOrigin(DialogOrigin(clicked)) { action(clicked) }
    }
}
