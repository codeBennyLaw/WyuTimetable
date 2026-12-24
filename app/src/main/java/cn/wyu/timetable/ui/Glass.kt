package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 液态玻璃工厂；低版本自动降级为半透明圆角面板。 */
object Glass {

    private var sceneRef: java.lang.ref.WeakReference<ViewGroup>? = null

    /** 设置玻璃采样的页面容器。 */
    fun setScene(target: ViewGroup) {
        sceneRef = java.lang.ref.WeakReference(target)
    }

    fun scene(): ViewGroup? = sceneRef?.get()

    fun canGlass(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    /** Clip outer animation containers as well as the glass surface itself. */
    fun clipToRoundedSurface(view: View, radiusDp: Int) {
        val radius = dp(view.context, radiusDp).toFloat()
        view.clipToOutline = true
        view.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(host: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, host.width, host.height, radius)
            }
        }
        view.invalidateOutline()
    }

    fun surface(context: Context, cornerDp: Int = 28): ViewGroup =
        create(context) { view ->
            GlassMaterial.apply(view, GlassMaterial.Tier.BASE, context, cornerDp = cornerDp)
        }

    /** 底部通知共用下载浮窗材质，各自指定圆角尺寸。 */
    fun notice(context: Context, cornerDp: Int = 24): ViewGroup = create(context) { view ->
        GlassMaterial.applyNotice(view, context, cornerDp)
    }.apply {
        if (this !is LiquidGlassView) background = GradientDrawable().apply {
            cornerRadius = dp(context, cornerDp).toFloat()
        }
    }

    internal fun rethemeNotice(surface: ViewGroup, backgroundColor: Int, outlineColor: Int, night: Float) {
        if (surface is LiquidGlassView) {
            GlassMaterial.rethemeDockDroplet(surface, night)
            surface.setSampleBackgroundColor(backgroundColor)
        } else (surface.background as GradientDrawable).apply {
            setColor(backgroundColor)
            setStroke(dp(surface.context, 1), outlineColor)
        }
    }

    fun circle(context: Context, sizeDp: Int): ViewGroup =
        create(context) { view ->
            GlassMaterial.apply(view, GlassMaterial.Tier.ACCENT, context, cornerDp = sizeDp / 2)
            view.foreground = edge(context, sizeDp / 2)
            view.liftAsGlass(sizeDp / 2f, 8, context.resources.displayMetrics.density)
        }

    /** 操作按钮沿用 Dock 的基础材质。 */
    fun dockButton(context: Context, cornerDp: Int = 30): ViewGroup = create(context) { view ->
        GlassMaterial.applyDockButton(view, context, cornerDp)
        view.isFocusable = true
        view.accessibilityDelegate = object : android.view.View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: android.view.View,
                info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
            }
        }
    }

    /** 创建控件用液滴。 */
    fun droplet(context: Context, widthDp: Int, heightDp: Int = widthDp): ViewGroup {
        val droplet = create(context) { view ->
            GlassMaterial.applyControlDroplet(view, context, heightDp)
            view.elevation = 0f
        }
        GlassMaterial.updateControlContrast(droplet, GlassMaterial.controlNightFraction(context))
        return droplet
    }

    /** 创建柔和反光边缘。 */
    fun edge(context: Context, radiusDp: Int, specular: Boolean = true): GlassEdge {
        val density = context.resources.displayMetrics.density
        return GlassEdge(radiusDp * density, density, isNight(context), specular)
    }

    fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** 绑定玻璃采样内容。 */
    fun bind(surface: ViewGroup, target: ViewGroup) {
        (surface as? LiquidGlassView)?.bind(target)
    }

    /** 绑定到应用页面背景。 */
    fun bindToScene(surface: ViewGroup) {
        scene()?.let { bind(surface, it) }
    }

    private fun create(context: Context, configure: (LiquidGlassView) -> Unit): ViewGroup {
        if (!canGlass()) return fallback(context)
        return LiquidGlassView(context).also(configure)
    }

    private fun fallback(context: Context): ViewGroup =
        FrameLayout(context).apply { setBackgroundResource(R.drawable.glass_fallback) }
}

