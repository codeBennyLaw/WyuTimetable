package cn.wyu.timetable.ui

import kotlin.math.roundToInt

/** 在扣除系统栏、挖孔后的窗口内摆放底栏和右侧按钮，不改变控件尺寸。 */
internal object DockLayout {
    fun calculate(width: Int, height: Int, density: Float, bottomInset: Int,
        dockWidth: Int, dockHeight: Int, actionSize: Int, rtl: Boolean = false): DockPlacement {
        fun dp(value: Int) = (value * density).roundToInt()
        // 随当前窗口宽高比例留边，短屏和窄窗口不会沿用整块物理屏幕的尺寸。
        var edge = (minOf(width, height) * .03f).roundToInt().coerceIn(dp(8), dp(12))
        var gap = dp(8)
        if (width < dockWidth + actionSize + gap + 2 * edge) {
            edge = dp(4)
            gap = dp(4)
            // 三个标签、按钮及边距分别按像素取整，临界窄屏可能多出 1～3px。
            // 先从两侧各让出最多 2px，避免本来能并排的控件因取整被抬到上一行。
            val roundingOverflow = dockWidth + actionSize + gap + 2 * edge - width
            if (roundingOverflow in 1..3) edge = (edge - (roundingOverflow + 1) / 2).coerceAtLeast(0)
        }
        val sharesRow = width >= dockWidth + actionSize + gap + 2 * edge
        val centered = ((width - dockWidth) / 2).coerceAtLeast(0)
        val left = if (sharesRow) minOf(centered, width - edge - actionSize - gap - dockWidth)
            else centered
        val dockBottom = bottomInset + dp(14)
        val actionBottom = if (sharesRow) dockBottom + (dockHeight - actionSize) / 2
            // 极窄分屏确实容不下原尺寸时才分行，避免控件相互覆盖或触摸区域被裁掉。
            else dockBottom + maxOf(dockHeight, dp(BottomPillBar.CAPSULE_HEIGHT_DP)) + gap
        val physicalLeft = if (rtl) width - dockWidth - left else left
        return DockPlacement(physicalLeft, dockBottom, edge, actionBottom, dockWidth, dockHeight, actionSize, gap, sharesRow, rtl)
    }
}

internal data class DockPlacement(
    val dockLeft: Int,
    val dockBottomMargin: Int,
    val actionEndMargin: Int,
    val actionBottomMargin: Int,
    val dockWidth: Int,
    val dockHeight: Int,
    val actionSize: Int,
    val gap: Int,
    val sharesRow: Boolean,
    val rtl: Boolean
) {
    fun contentBottomPadding(actionCount: Int, step: Int, clearance: Int): Int =
        maxOf(dockBottomMargin + dockHeight,
            actionBottomMargin + actionSize + (actionCount - 1).coerceAtLeast(0) * step) + clearance
}
