package cn.wyu.timetable.ui.dialog

import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.Glass
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** 每个窗口只影响紧邻它的下层画面，收回子层不会撤掉祖先窗口的背景效果。 */
internal class DialogBackdrop private constructor(private val host: Host) {
    companion object {
        private val hosts = WeakHashMap<View, Host>()

        fun acquire(target: View): DialogBackdrop {
            val host = hosts.getOrPut(target) { Host(target) }
            return DialogBackdrop(host).also { host.levels.add(it) }
        }

        /** 没有窗口持有背景时，撤销遗留租约；旧回调也不能再把暗层加回来。 */
        fun clear(target: View) {
            val host = hosts.remove(target)
            if (host != null) {
                host.levels.forEach { it.released = true }
                host.levels.clear()
                host.dispose()
            } else {
                if (Build.VERSION.SDK_INT >= 31) Blur.apply(target, 0)
                target.invalidate()
            }
        }
    }

    private var released = false
    private var dim = 0f
    private var blur = 0f

    fun follow(fraction: Float, blurFraction: Float = fraction) {
        if (released) return
        dim = fraction.coerceIn(0f, 1f)
        blur = blurFraction.coerceIn(0f, 1f)
        host.update()
    }

    fun release() {
        if (released) return
        released = true
        host.levels.remove(this)
        if (host.levels.isEmpty()) {
            host.dispose()
            hosts.remove(host.target)
        } else host.update()
    }

    private class Host(val target: View) {
        val levels = mutableSetOf<DialogBackdrop>()
        private val scrim = ColorDrawable(target.context.getColor(R.color.dialog_backdrop_tint)).apply { alpha = 0 }
        private val maxRadius = Glass.dp(target.context, 28)
        private var lastRadius = 0
        private val layout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resize() }

        init {
            resize()
            target.overlay.add(scrim)
            target.addOnLayoutChangeListener(layout)
        }

        private fun resize() { scrim.setBounds(0, 0, target.width, target.height) }

        fun update() {
            // 替换弹窗可能短暂共用同一背景。取较强的一层，交接时不会叠黑或清空。
            val radius = (maxRadius * (levels.maxOfOrNull { it.blur } ?: 0f)).toInt()
            if (radius != lastRadius && Build.VERSION.SDK_INT >= 31) {
                lastRadius = radius
                Blur.apply(target, radius)
            }
            val alpha = (.32f * 255f * (levels.maxOfOrNull { it.dim } ?: 0f)).roundToInt()
            if (scrim.alpha != alpha) scrim.alpha = alpha
        }

        fun dispose() {
            target.overlay.remove(scrim)
            target.removeOnLayoutChangeListener(layout)
            // 最后一层关闭时明确撤销原生效果并刷新宿主，不能依赖最后一帧是否提交了零半径。
            if (Build.VERSION.SDK_INT >= 31) Blur.apply(target, 0)
            lastRadius = 0
            target.invalidate()
        }
    }

    @RequiresApi(31)
    private object Blur {
        fun apply(target: View, radius: Int) {
            target.setRenderEffect(if (radius > 0)
                RenderEffect.createBlurEffect(radius.toFloat(), radius.toFloat(), Shader.TileMode.CLAMP) else null)
        }
    }
}
