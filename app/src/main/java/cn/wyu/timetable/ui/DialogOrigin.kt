package cn.wyu.timetable.ui

import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import cn.wyu.timetable.R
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
    private var explicitCornerRadius: Float? = null
    // 一个入口会在展开、返回预览、取消和收起时多次读取；复用主线程坐标计算的工作区。
    private val outline = Outline()
    private val outlineRect = Rect()
    private val visible = Rect()
    private val visibleOnScreen = RectF()
    private val rootToScreen = Matrix()
    private val toScreen = Matrix()
    private val parentToScreen = Matrix()
    private val toParent = Matrix()
    private val location = IntArray(2)
    private val point = FloatArray(2)

    internal fun withRoundness(value: Float) = apply { explicitRoundness = value.coerceIn(0f, 1f) }

    /** 自绘卡片没有独立的 View 轮廓；使用绘制时相同的局部圆角。 */
    internal fun withCornerRadius(value: Float) = apply { explicitCornerRadius = value.coerceAtLeast(0f) }

    internal fun roundness(): Float? {
        explicitRoundness?.let { return it }
        val view = source.get() ?: return null
        explicitCornerRadius?.let { radius ->
            val bounds = localBounds?.invoke() ?: return null
            val side = minOf(bounds.width(), bounds.height())
            return if (side > 0f) (radius * 2f / side).coerceIn(0f, 1f) else null
        }
        outline.setEmpty()
        view.outlineProvider?.getOutline(view, outline)
        if (!outline.getRect(outlineRect) || minOf(outlineRect.width(), outlineRect.height()) <= 0) return null
        return (outline.radius * 2f / minOf(outlineRect.width(), outlineRect.height())).coerceIn(0f, 1f)
    }

    internal fun prepare() {
        source.get()?.let { view ->
            AnchoredTouch.handoff(view)
            view.isPressed = false
            view.jumpDrawablesToCurrentState()
        }
    }

    internal fun windowToken(): android.os.IBinder? = source.get()?.windowToken

    internal fun isDroplet(): Boolean = source.get()?.getTag(R.id.glass_droplet_origin) == true

    internal fun agendaContentSource(): android.view.ViewGroup? = generateSequence(source.get()) { it.parent as? View }
        .filterIsInstance<AgendaPage>().firstOrNull()?.dialogContentSource()

    internal fun boundsIn(parent: View): RectF? = RectF().takeIf { boundsIn(parent, it) }

    /** 动画持有自己的输出区域，避免反复解析入口时创建临时矩阵和数组。 */
    internal fun boundsIn(parent: View, bounds: RectF): Boolean {
        val view = source.get() ?: return false
        if (!view.isAttachedToWindow || !view.isShown || !parent.isAttachedToWindow) return false
        // 不使用带有控件自身 scrollX/Y 的局部内容坐标，单行文字滚动也不改变入口外框。
        if (!view.getGlobalVisibleRect(visible)) return false
        visibleOnScreen.set(visible)
        screenMatrix(view.rootView, rootToScreen)
        rootToScreen.mapRect(visibleOnScreen)
        if (localBounds == null) bounds.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
        else bounds.set(localBounds.invoke() ?: return false)
        screenMatrix(view, toScreen)
        toScreen.mapRect(bounds)
        if (!bounds.intersect(visibleOnScreen) || bounds.width() < 1f || bounds.height() < 1f) return false
        screenMatrix(parent, parentToScreen)
        if (!parentToScreen.invert(toParent)) return false
        toParent.mapRect(bounds)
        return true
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
            view.getLocationOnScreen(location)
            matrix.set(view.matrix)
            point.fill(0f)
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
