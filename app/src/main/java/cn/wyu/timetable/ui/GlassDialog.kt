package cn.wyu.timetable.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnPreDraw
import cn.wyu.timetable.R
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** 内容自适应的液态玻璃弹窗，长内容限制高度并滚动。 */
object GlassDialog {

    private val openDialogs = mutableListOf<java.lang.ref.WeakReference<Dialog>>()

    private val layers = mutableListOf<ManagedDialog>()
    private val idleWaiters = java.util.WeakHashMap<Activity, MutableList<() -> Unit>>()

    /** 生命周期不依赖可被调用方覆盖的 OnDismissListener。 */
    private class ManagedDialog(activity: Activity) : Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar) {
        var parent: ManagedDialog? = null
        var closing = false
        var finished = false
        var requestClose: () -> Unit = { dismiss() }
        var cover: (Boolean) -> Unit = {}
        var cancelMotion: () -> Unit = {}
        var scene: DialogPanelLayout? = null
        private val completions = mutableListOf<() -> Unit>()

        fun afterDismiss(action: () -> Unit) {
            if (finished) ownerActivity?.window?.decorView?.post(action) else completions += action
        }

        override fun dismiss() {
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                ownerActivity?.runOnUiThread { dismiss() }
                return
            }
            if (finished) return
            closing = true
            // Activity 销毁、调用方直接 dismiss 时，同步清理后代，不能留下孤立窗口。
            layers.filter { it.parent === this }.asReversed().toList().forEach { it.dismiss() }
            cancelMotion()
            super.dismiss()
            finish()
        }

        fun finish() {
            if (finished) return
            finished = true
            closing = true
            layers.filter { it.parent === this }.asReversed().toList().forEach { it.dismiss() }
            cancelMotion()
            scene = null
            layers.remove(this)
            openDialogs.removeAll { it.get() == null || it.get() === this }
            updateLayers()
            val callbacks = completions.toList()
            completions.clear()
            callbacks.forEach { ownerActivity?.window?.decorView?.post(it) }
        }
    }

    private fun top(activity: Activity?): ManagedDialog? = layers.lastOrNull {
        it.ownerActivity === activity && !it.finished && it.isShowing
    }

    private fun updateLayers() {
        layers.toList().forEach { layer -> layer.cover(top(layer.ownerActivity) !== layer) }
        idleWaiters.keys.toList().filter { top(it) == null }.forEach { activity ->
            idleWaiters.remove(activity)?.forEach { activity.window.decorView.post(it) }
        }
    }

    internal fun hasOpenDialogs(activity: Activity): Boolean = top(activity) != null

    internal fun whenIdle(activity: Activity, action: () -> Unit) {
        if (top(activity) == null) activity.window.decorView.post(action)
        else idleWaiters.getOrPut(activity) { mutableListOf() }.add(action)
    }

    internal fun canInteract(view: View): Boolean {
        val layer = layers.lastOrNull { it.window?.decorView?.windowToken === view.windowToken }
            ?: return true
        return !layer.closing && !layer.finished && top(layer.ownerActivity) === layer
    }

    internal fun onDismissed(dialog: Dialog, action: () -> Unit) {
        if (dialog is ManagedDialog) dialog.afterDismiss(action)
        else dialog.setOnDismissListener { action() }
    }

    internal fun dismissAll(activity: Activity) {
        idleWaiters.remove(activity)
        layers.filter { it.ownerActivity === activity }.asReversed().toList().forEach { it.dismiss() }
    }

    private const val MAX_HEIGHT_RATIO = 0.62f

    fun show(
        activity: Activity,
        title: String,
        message: CharSequence? = null,
        content: View? = null,
        positive: String? = null,
        onPositive: (() -> Unit)? = null,
        negative: String? = "取消",
        onNegative: (() -> Unit)? = null,
        dismissOnOutside: Boolean = true,
        neutral: String? = null,
        onNeutral: (() -> Unit)? = null,
        neutralColor: Int? = null,
        scrollContent: Boolean = true,
        maxHeightRatio: Float = MAX_HEIGHT_RATIO,
        dismissOnPositive: Boolean = true,
        dismissOnBack: Boolean = true,
        positiveColor: Int? = null,
        dismissOnNeutral: Boolean = true,
        onDismissed: (() -> Unit)? = null,
        fixedHeight: Boolean = false,
        scrollFromStart: Boolean = false,
        origin: DialogOrigin? = DialogOrigin.current
    ): Dialog {
        val context = activity
        // 有明确“取消”入口时，外部点击和返回键不应丢弃用户正在确认的内容。
        val allowOutsideDismiss = dismissOnOutside && negative != "取消"
        val allowBackDismiss = dismissOnBack && negative != "取消"
        val dialog = ManagedDialog(activity)
        dialog.setOwnerActivity(activity)
        if (activity.isFinishing || activity.isDestroyed) return dialog
        val previous = top(activity)
        val sourceLayer = layers.lastOrNull { it.window?.decorView?.windowToken === origin?.windowToken() }
            ?: previous
        dialog.parent = generateSequence(sourceLayer) { it.parent }.firstOrNull { !it.closing && !it.finished }
        val backdrop = BackdropTransition(dialog, Glass.dp(context, 28), previous != null)
        val glass: ViewGroup = if (Glass.canGlass()) {
            LiquidGlassView(context).apply {
                GlassMaterial.applyDialog(this, context, cornerDp = 28)
    // 实时玻璃已提供表面，避免叠加不透明遮罩。
                background = null
            }
        } else {
            FrameLayout(context).apply { setBackgroundResource(R.drawable.glass_scrim) }
        }

        val column = DialogFrostedColumn(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(Glass.dp(context, 20), Glass.dp(context, 18), Glass.dp(context, 20), 0)
            background = GradientDrawable().apply {
    // 保持面板透明，让玻璃折射和窗口模糊可见。
                setColor(ContextCompat.getColor(context, R.color.dialog_surface))
                cornerRadius = Glass.dp(context, 28).toFloat()
            }
        }
        column.addView(TextView(context).apply {
            text = title
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        })
        val messageView = message?.let {
            TextView(context).apply {
                text = message
                textSize = 14f
                setPadding(0, if (content != null) Glass.dp(context, 10) else 0, 0, 0)
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            }
        }
        // 有独立正文时，版本信息等说明保持固定；纯提示文字自身作为可滚动正文。
        if (content != null && messageView != null) column.addView(messageView)
        var scroller: ScrollView? = null
        val contentView = content ?: messageView
        if (contentView != null && scrollContent) {
            val view = object : AppScrollView(context, reserveScrollbarSpace = true) {
                override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
                    super.onLayout(changed, left, top, right, bottom)
                    // 以最终布局判断，测量阶段的换行和填满视口可能改变实际滚动范围。
                    overScrollMode = if (canScrollVertically(-1) || canScrollVertically(1))
                        OVER_SCROLL_IF_CONTENT_SCROLLS else OVER_SCROLL_NEVER
                }
            }.apply {
                // 固定高度弹窗筛选后可能只剩少量内容，将多余空间均分到正文两侧。
                addView(FrameLayout(context).apply {
                    // 正文按钮的按压放大、横向跟手可以进入视口内的留白。
                    // 最外层仍按面板圆角裁切，避免中间容器切掉按钮的两端。
                    clipChildren = false
                    clipToPadding = false
                    addView(contentView, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
                })
                isFillViewport = true
                // 完整滚动画面交给共用容器：正文和模糊延伸区共享系统的边缘拉伸。
                clipChildren = false
                clipToPadding = false
                clipToOutline = false
                // 保留 16dp 模糊过渡，只再留 2dp，让首末项靠近清晰区边界。
                setPadding(Glass.dp(context, 12), Glass.dp(context, 18),
                    Glass.dp(context, 12), Glass.dp(context, 18))
            }
            scroller = view
            column.follow(view)
            column.addView(view, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                // 只抵消横向留白，滚动视口不与底部操作区重叠。
                marginStart = -Glass.dp(context, 12)
                marginEnd = -Glass.dp(context, 12)
                // 与按钮区顶部的 10dp 对齐，使短正文的前后间距相等。
                topMargin = Glass.dp(context, 10)
            })
        } else if (contentView != null) {
            column.follow(contentView)
            column.addView(contentView, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Glass.dp(context, 16)
                // 加上按钮区自身的 10dp，正文到按钮的间距也为 16dp。
                bottomMargin = Glass.dp(context, 6)
            })
        }

        val originMotion = origin?.let { DialogOriginMotion(glass, column, it, backdrop::follow) }
        var panelAnimator: ValueAnimator? = null
        fun closePanel() {
            if (!dialog.isShowing || dialog.finished) return
            val child = layers.lastOrNull { it.parent === dialog && !it.finished }
            if (child != null) {
                child.afterDismiss { closePanel() }
                child.requestClose()
                return
            }
            backdrop.beginExit()
            val returned = originMotion?.exit { dialog.dismiss() } == true
            if (!returned) {
                backdrop.animateTo(0f, 190L)
                originMotion?.cancel()
                panelAnimator?.cancel()
                panelAnimator = animatePanel(glass, 0f, glass.scaleX * .96f, glass.scaleY * .96f, 190L) {
                    dialog.dismiss()
                }
            }
        }
        fun closeDialog() {
            if (dialog.closing || !dialog.isShowing) return
            dialog.closing = true
            closePanel()
        }
        dialog.requestClose = ::closeDialog
        dialog.cancelMotion = {
            originMotion?.cancel()
            panelAnimator?.cancel()
            panelAnimator = null
            backdrop.cancel()
        }

        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            // 上下留白统一由操作区管理，按钮在底部遮罩内保持垂直居中。
            setPadding(0, Glass.dp(context, 10), 0, Glass.dp(context, 10))
            clipChildren = false
            clipToPadding = false
        }
        fun action(label: String, primary: Boolean, onClick: (() -> Unit)?, colorOverride: Int? = null, closeOnClick: Boolean = true) {
            buttons.addView(TextView(context).apply {
                text = label
                textSize = 15f
                gravity = Gravity.CENTER
                minHeight = Glass.dp(context, 40)
                setTypeface(typeface, if (primary) Typeface.BOLD else Typeface.NORMAL)
                setPadding(Glass.dp(context, 18), Glass.dp(context, 8), Glass.dp(context, 18), Glass.dp(context, 8))
                setTextColor(ContextCompat.getColor(context, colorOverride ?: if (primary) R.color.accent else R.color.on_surface_muted))
                background = ContextCompat.getDrawable(context, R.drawable.glass_button)
                setOnClickListener {
                    if (dialog.closing || !dialog.isShowing || top(activity) !== dialog) return@setOnClickListener
                    if (primary) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    if (closeOnClick) closeDialog()
                    DialogOrigin.withOrigin(DialogOrigin(this)) { onClick?.invoke() }
                }
                AnchoredTouch.install(this, cornerDp = 24)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = Glass.dp(context, 8)
            })
        }
        neutral?.let { action(it, false, onNeutral, neutralColor, closeOnClick = dismissOnNeutral) }
        negative?.let { action(it, false, onNegative) }
        positive?.let { action(it, true, onPositive, colorOverride = positiveColor, closeOnClick = dismissOnPositive) }
        column.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply {
            if (contentView == null) topMargin = Glass.dp(context, 16)
        })
        column.setActions(buttons)

        glass.addView(column, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    // 窗口铺满屏幕，保证采样坐标与 Activity 对齐。

        val outer = DialogPanelLayout(context, glass, column, contentView, scroller,
            maxHeightRatio, fixedHeight, scrollFromStart) {
            !dialog.closing && top(activity) === dialog
        }.apply {
            setOnClickListener { if (allowOutsideDismiss) closeDialog() }
        }
        dialog.scene = outer
    // 弹窗内部点击不向下传递。
        glass.isClickable = true

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(outer)
        dialog.window?.decorView?.setTag(R.id.glass_dialog_dismiss, Runnable { closeDialog() })
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(allowBackDismiss)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_BACK) false
            else {
                if (allowBackDismiss && top(activity) === dialog && event.action == KeyEvent.ACTION_UP && !event.isCanceled) closeDialog()
                true
            }
        }
        onDismissed?.let(dialog::afterDismiss)
        var covered = false
        val accessibility = column.importantForAccessibility
        dialog.cover = { value ->
            if (covered != value) {
                covered = value
                backdrop.setCovered(value)
                (glass as? LiquidGlassView)?.setSamplingEnabled(!value)
                column.importantForAccessibility = if (value) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else accessibility
            }
        }
        outer.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) { dialog.finish() }
        })
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) {
                isStatusBarContrastEnforced = false
                isNavigationBarContrastEnforced = false
            }
            val controller = androidx.core.view.WindowInsetsControllerCompat(this, decorView)
            val night = GlassMaterial.controlNightFraction(context) >= .5f
            controller.isAppearanceLightStatusBars = !night
            controller.isAppearanceLightNavigationBars = !night
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (previous != null) backdrop.dimAmount else 0f)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
    // 各层保留相同模糊，不能让最上层窗口以零半径覆盖父层模糊。
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes.apply { setBlurBehindRadius(if (previous != null) backdrop.blurRadius else 0) }
                setBackgroundBlurRadius(0)
            }
        }
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        glass.alpha = 0f
        // 在采样前确定首帧变换，避免先采到居中画面、随后才缩到来源位置。
        outer.doOnPreDraw {
            if (!dialog.closing && dialog.isShowing) {
                if (originMotion?.enter() != true) {
                    backdrop.animateTo(1f, 200L)
                    column.alpha = 1f
                    glass.scaleX = .93f
                    glass.scaleY = .93f
                    panelAnimator = animatePanel(glass, 1f, 1f, 1f, 300L)
                }
            }
        }
        // 子层采样实际父窗口，避免收回按钮时折射成原始页面上的透明洞。
        val parentScene = dialog.parent?.scene
        if (parentScene != null) Glass.bind(glass, parentScene) else Glass.bindToScene(glass)
        dialog.show()
        layers.add(dialog)
        openDialogs.add(java.lang.ref.WeakReference(dialog))
        updateLayers()
        if (Build.VERSION.SDK_INT >= 33) {
            // 手势返回走新的系统回调，不能只依赖 KEYCODE_BACK。
            val callback = if (Build.VERSION.SDK_INT >= 34) object : android.window.OnBackAnimationCallback {
                override fun onBackStarted(event: android.window.BackEvent) {
                    if (allowBackDismiss && !dialog.closing && top(activity) === dialog) originMotion?.beginBack()
                }
                override fun onBackProgressed(event: android.window.BackEvent) {
                    if (allowBackDismiss && !dialog.closing && top(activity) === dialog) originMotion?.updateBack(event.progress)
                }
                override fun onBackCancelled() {
                    if (!dialog.closing && top(activity) === dialog) originMotion?.cancelBack()
                }
                override fun onBackInvoked() { if (allowBackDismiss && top(activity) === dialog) closeDialog() }
            } else android.window.OnBackInvokedCallback {
                if (allowBackDismiss && top(activity) === dialog) closeDialog()
            }
            dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            glass.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) = Unit
                override fun onViewDetachedFromWindow(view: View) {
                    dialog.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
                }
            })
        }
        return dialog
    }

    /** 表单通过校验后，沿用操作按钮的退出和背景过渡。 */
    fun dismiss(dialog: Dialog) {
        val close = dialog.window?.decorView?.getTag(R.id.glass_dialog_dismiss) as? Runnable
        if (close == null) dialog.dismiss() else close.run()
    }

    /** 等实际退场结束再衔接下一步，不用固定延迟猜测弹簧的耗时。 */
    internal fun dismissThen(dialog: Dialog, action: () -> Unit) {
        if (dialog is ManagedDialog) {
            dialog.afterDismiss(action)
            dismiss(dialog)
        } else {
            dialog.setOnDismissListener { action() }
            dismiss(dialog)
        }
    }

/** 背景暗度和模糊半径同步过渡；窗口被外部关闭后不再更新。 */
    private class BackdropTransition(private val dialog: ManagedDialog, maxBlurRadius: Int,
        inherited: Boolean) {
        // 所有叠层保留相同暗度和模糊；合成器可能只采用最上层窗口的值。
        // 不在不同窗口之间撤销/迁移遮罩，避免窗口合成先后顺序造成空白帧。
        val dimAmount = .32f
        val blurRadius = maxBlurRadius
        private var entranceFloor = if (inherited) 1f else 0f
        private var fraction = entranceFloor
        private var entering = true
        private var animator: ValueAnimator? = null
        private var lastBlurRadius = if (inherited) blurRadius else 0
        private var lastDim = if (inherited) dimAmount else 0f

        fun follow(value: Float) {
            animator?.cancel()
            animator = null
            if (dialog.isShowing) apply(value.coerceIn(0f, 1f))
        }

        fun animateTo(target: Float, duration: Long) {
            animator?.cancel()
            if (!dialog.isShowing) return
            if (!ValueAnimator.areAnimatorsEnabled()) {
                apply(target)
                return
            }
            animator = ValueAnimator.ofFloat(fraction, target).apply {
                this.duration = duration
                addUpdateListener { animation ->
                    if (!dialog.isShowing) {
                        animation.cancel()
                    } else {
                        apply(animation.animatedValue as Float)
                    }
                }
                start()
            }
        }

        fun beginExit() { entering = false }

        fun setCovered(covered: Boolean) {
            // 子层可能在父层首次绘制或入场完成前出现。此时父层必须先拥有
            // 完整遮罩，不能在子层退出后暴露尚未建立遮罩的父窗口。
            if (covered) entranceFloor = 1f
            if (dialog.isShowing) apply(fraction)
        }

        fun cancel() { animator?.cancel(); animator = null }

        private fun apply(value: Float) {
            fraction = value
            val effective = when {
                dialog.parent?.isShowing == true -> 1f
                entering -> maxOf(entranceFloor, value)
                else -> value
            }
            dialog.window?.apply {
                val params = attributes
                var changed = false
                val dim = (dimAmount * effective * 255f).toInt() / 255f
                if (dim != lastDim) {
                    lastDim = dim
                    params.dimAmount = dim
                    changed = true
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    val radius = (blurRadius * effective).toInt()
                    if (radius != lastBlurRadius) {
                        params.setBlurBehindRadius(radius)
                        lastBlurRadius = radius
                        changed = true
                    }
                }
                // 暗度和模糊同帧只向窗口管理器提交一次。
                if (changed) attributes = params
            }
        }
    }

    /** 显式提交每帧属性，避免跨窗口采样输入框时普通入场停留在半透明状态。 */
    private fun animatePanel(panel: View, alpha: Float, scaleX: Float, scaleY: Float,
        duration: Long, onEnd: () -> Unit = {}): ValueAnimator? {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            panel.alpha = alpha; panel.scaleX = scaleX; panel.scaleY = scaleY
            onEnd()
            return null
        }
        val fromAlpha = panel.alpha
        val fromX = panel.scaleX
        val fromY = panel.scaleY
        return ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = android.view.animation.DecelerateInterpolator(1.4f)
            addUpdateListener {
                val progress = it.animatedValue as Float
                panel.alpha = fromAlpha + (alpha - fromAlpha) * progress
                panel.scaleX = fromX + (scaleX - fromX) * progress
                panel.scaleY = fromY + (scaleY - fromY) * progress
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!cancelled) onEnd() }
            })
            start()
        }
    }

/** 以玻璃行显示单选列表。 */
    fun showList(
        activity: Activity,
        title: String,
        items: List<String>,
        origin: DialogOrigin? = DialogOrigin.current,
        onPick: (Int) -> Unit
    ): Dialog {
        val context = activity
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var dialog: Dialog? = null
        var picked = false
        items.forEachIndexed { index, label ->
            column.addView(TextView(context).apply {
                text = label
                textSize = 15f
                setPadding(Glass.dp(context, 14), Glass.dp(context, 12), Glass.dp(context, 14), Glass.dp(context, 12))
                setTextColor(ContextCompat.getColor(context, R.color.on_surface))
                background = ContextCompat.getDrawable(context, R.drawable.glass_row)
                setOnDialogClickListener {
                    if (picked) return@setOnDialogClickListener
                    picked = true
                    // 先标记当前列表退出，后续窗口属于替换流程，不挂在即将关闭的父层下。
                    dialog?.let(::dismiss)
                    onPick(index)
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Glass.dp(context, 2)
            })
        }
        dialog = show(activity, title, content = column, negative = "取消", origin = origin)
        return dialog
    }
}
