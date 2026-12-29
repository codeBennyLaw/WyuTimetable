package cn.wyu.timetable.ui

import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.view.doOnLayout

/** 「本周」和「今天」共用进出场与玻璃回弹。 */
internal class DockReturnButtonMotion(private val holder: View, private val pull: GlassMaterial.AnchoredPull) {
    var shown = false
        private set

    fun setVisible(visible: Boolean, animate: Boolean) {
        val wasVisible = holder.visibility == View.VISIBLE
        if (visible && animate && shown && wasVisible) return
        if (!visible && !shown && !wasVisible) return
        shown = visible
        holder.animate().cancel()
        if (!animate) {
            holder.visibility = if (visible) View.VISIBLE else View.GONE
            resetPose()
        } else if (visible) {
            show(fromHidden = !wasVisible)
        } else {
            hide()
        }
    }

    /** 页面离开前清除按钮的跟手和进出场状态，避免恢复页面时带入旧的绘制位移。 */
    fun resetForHostPause() {
        holder.animate().cancel()
        holder.visibility = if (shown) View.VISIBLE else View.GONE
        resetPose()
    }

    private fun show(fromHidden: Boolean) {
        holder.visibility = View.VISIBLE
        // 收起途中反向时延续当前姿态，完全隐藏后才使用初始尺寸。
        if (fromHidden) {
            holder.alpha = 0f
            holder.scaleX = .76f
            holder.scaleY = .76f
            holder.translationY = Glass.dp(holder.context, 12).toFloat()
        }
        // 从 GONE 首次显示时，玻璃按钮还没有屏幕坐标，完成布局后再测量拖动边界。
        holder.doOnLayout {
            if (shown && holder.visibility == View.VISIBLE) {
                pull.press()
                pull.pull(0f, -Glass.dp(holder.context, 14).toFloat())
            }
        }
        holder.animate().alpha(1f).scaleX(1.10f).scaleY(1.10f).translationY(0f)
            .setDuration(250L).setInterpolator(OvershootInterpolator(1.35f))
            .withEndAction {
                holder.animate().scaleX(1f).scaleY(1f).setDuration(110L)
                    .setInterpolator(AccelerateDecelerateInterpolator())
                    .withEndAction { pull.release() }.start()
            }.start()
    }

    private fun hide() {
        // 收起时保持锚点不变。向下拖动玻璃和容器会让底部轮廓超出页面裁剪区，留下被截断的残影。
        pull.reset()
        holder.animate().alpha(0f).scaleX(.72f).scaleY(.72f).translationY(0f)
            .setDuration(190L).setInterpolator(AccelerateDecelerateInterpolator())
            .withEndAction {
                holder.visibility = View.GONE
                resetPose()
            }.start()
    }

    private fun resetPose() {
        holder.alpha = 1f
        holder.scaleX = 1f
        holder.scaleY = 1f
        holder.translationX = 0f
        holder.translationY = 0f
        pull.reset()
    }
}
