package cn.wyu.timetable.ui

import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout

internal enum class MoreTab(val label: String) { AGENDA("日程"), EXAMS("考试"), FITNESS("体测"), CREDITS("学分") }

/** 直接复用主导航控件；只缩小尺寸，触摸范围仍为 48dp。 */
internal class MoreTabDock(context: Context) : FrameLayout(context) {
    var onTab: ((MoreTab) -> Unit)? = null
    private val surface = BottomPillBar(context, BottomPillBar.Appearance(
        labels = MoreTab.entries.map { it.label }, tabWidthDp = 60, dockHeightDp = 36,
        capsuleHeightDp = 40, elevationDp = 8, textSp = 14, fitWidth = true, accessibilityPrefix = "更多",
        horizontalReleaseDamping = .70f, horizontalReleaseMomentum = .40f
    ))
    private val bead = surface.capsule
    // 与底栏相同：液滴采样底座所在的独立图层，文字不进入液滴采样，避免递归与重复高亮。
    private val dockScene = GlassSceneLayout(context, clipFrameToBounds = false).apply { clipChildren = false; clipToPadding = false }

    init {
        clipChildren = false; clipToPadding = false
        addView(dockScene, LayoutParams(-1, -1))
        dockScene.addView(surface, LayoutParams(-1, Glass.dp(context, 36), Gravity.TOP).apply {
            topMargin = Glass.dp(context, 6)
        })
        surface.attachTopOverlays(this, Glass.dp(context, 6), Glass.dp(context, 48))
        surface.onIndex = { index -> onTab?.invoke(MoreTab.entries[index]) }
    }

    fun bind(source: ViewGroup) = surface.bindContent(source, dockScene)
    fun select(tab: MoreTab, animate: Boolean = true) = surface.selectIndex(tab.ordinal, animate)
    fun originFor(tab: MoreTab) = surface.originForIndex(tab.ordinal)
    fun retheme(fraction: Float, fromNight: Boolean, toNight: Boolean) = surface.retheme(fraction, fromNight, toNight)

    // 与底部相同，液滴溢出底座的部分也能按压、拖动；统一使用原始触摸坐标。
    override fun dispatchTouchEvent(event: MotionEvent): Boolean = surface.dispatchTouchEvent(event)
}
