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

    private const val MAX_WIDTH_RATIO = 0.92f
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
        val metrics = context.resources.displayMetrics
        val maxWidth = (metrics.widthPixels * MAX_WIDTH_RATIO).toInt()
        val maxHeight = (metrics.heightPixels * maxHeightRatio).toInt()
        val minWidth = Glass.dp(context, 248)

        val dialog = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar)
        openDialogs.removeAll { it.get()?.isShowing != true }
        val nested = openDialogs.any { it.get()?.ownerActivity === activity }
        dialog.setOwnerActivity(activity)
        val backdrop = BackdropTransition(dialog, Glass.dp(context, 28), nested)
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
        var closing = false
        fun closeDialog() {
            if (closing || !dialog.isShowing) return
            closing = true
            val returned = originMotion?.exit { runCatching { dialog.dismiss() } } == true
            if (!returned) {
                backdrop.animateTo(0f, 190L)
                originMotion?.cancel()
                dismissAnimated(dialog, glass)
            }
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
                    if (closing || !dialog.isShowing) return@setOnClickListener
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

        var initialBodyHeight: Int? = null
        var initialWidth: Int? = null
        fun adapt() {
            // 先按自然高度测量，长日志不能在此时耗尽底部按钮的测量空间。
            // 宽度只在打开时确定；后续以确定宽度测量，避免布局回调中重新按文字宽度
            // 测量月历等权重子项，留下与实际布局不一致的临时尺寸。
            val width = initialWidth ?: run {
                column.measure(
                    View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                column.measuredWidth.coerceIn(minWidth.coerceAtMost(maxWidth), maxWidth).also { initialWidth = it }
            }
            scroller?.let { view ->
                column.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                // 标题、消息、按钮及间距保持完整，滚动正文只使用剩余高度。
                val chromeHeight = column.measuredHeight - view.measuredHeight
                val contentHeight = (contentView?.measuredHeight ?: 0) + view.paddingTop + view.paddingBottom
                val availableHeight = (maxHeight - chromeHeight).coerceAtLeast(0)
                // 面板已限制总高度，正文直接使用扣除标题、按钮后的可用空间。
                // 再按屏幕比例单独限高，会把本来放得下的固定信息挤成滚动。
                val contentLimit = availableHeight
                // 会展开错误、标签或密码栏的正文，打开时就留出实际可滚动的距离。
                // 只在首次测量确定高度，后续内容增长不会把弹窗从静态突然切换成滚动。
                val desired = if (scrollFromStart) {
                    val initial = initialBodyHeight ?: minOf(contentLimit,
                        (contentHeight - Glass.dp(context, 48)).coerceAtLeast(Glass.dp(context, 96)))
                        .also { initialBodyHeight = it }
                    minOf(initial, contentLimit)
                } else if (fixedHeight) availableHeight else minOf(contentHeight, contentLimit)
                if (view.layoutParams.height != desired) {
                    view.layoutParams = view.layoutParams.apply { height = desired }
                }
            }
            column.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST)
            )
            val height = column.measuredHeight.coerceAtMost(maxHeight)
            val params = glass.layoutParams as? FrameLayout.LayoutParams ?: return
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
                glass.layoutParams = params
            }
        }

        val outer = FrameLayout(context).apply {
            setOnClickListener { if (allowOutsideDismiss) closeDialog() }
        }
    // 弹窗内部点击不向下传递。
        glass.isClickable = true
        outer.addView(glass, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER))

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(outer)
        dialog.window?.decorView?.setTag(R.id.glass_dialog_dismiss, Runnable { closeDialog() })
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(allowBackDismiss)
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode != KeyEvent.KEYCODE_BACK) false
            else {
                if (allowBackDismiss && event.action == KeyEvent.ACTION_UP && !event.isCanceled) closeDialog()
                true
            }
        }
        dialog.setOnDismissListener {
            openDialogs.removeAll { it.get() == null || it.get() === dialog }
            onDismissed?.invoke()
        }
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
            setDimAmount(if (nested) 0.32f else 0f)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
    // 首层从零过渡；叠层在挂载前保留模糊，避免背景短暂恢复清晰。
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes.apply { setBlurBehindRadius(if (nested) Glass.dp(context, 28) else 0) }
                setBackgroundBlurRadius(0)
            }
        }
        dialog.show()
        if (Build.VERSION.SDK_INT >= 33) {
            // 手势返回走新的系统回调，不能只依赖 KEYCODE_BACK。
            val callback = if (Build.VERSION.SDK_INT >= 34) object : android.window.OnBackAnimationCallback {
                override fun onBackStarted(event: android.window.BackEvent) {
                    if (allowBackDismiss && !closing) originMotion?.beginBack()
                }
                override fun onBackProgressed(event: android.window.BackEvent) {
                    if (allowBackDismiss && !closing) originMotion?.updateBack(event.progress)
                }
                override fun onBackCancelled() {
                    if (!closing) originMotion?.cancelBack()
                }
                override fun onBackInvoked() { if (allowBackDismiss) closeDialog() }
            } else android.window.OnBackInvokedCallback {
                if (allowBackDismiss) closeDialog()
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
        openDialogs.add(java.lang.ref.WeakReference(dialog))
        dialog.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )
    // 挂载后绑定，确保渲染器取得正确坐标。
        Glass.bindToScene(glass)
        glass.invalidate()
        adapt()
        contentView?.post { if (dialog.isShowing) adapt() }
        contentView?.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                contentView.post { if (dialog.isShowing) adapt() }
            }
        }
    // 弹窗放大进入，背景保持不动。
        glass.alpha = 0f
        glass.doOnPreDraw {
            if (!closing && dialog.isShowing) {
                if (originMotion?.enter() != true) {
                    backdrop.animateTo(1f, 200L)
                    column.alpha = 1f
                    glass.scaleX = 0.93f
                    glass.scaleY = 0.93f
                    glass.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(300L)
                        .setInterpolator(android.view.animation.DecelerateInterpolator(1.4f))
                        .start()
                }
            }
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
        val decor = dialog.window?.decorView
        if (!dialog.isShowing || decor == null || !decor.isAttachedToWindow) {
            dismiss(dialog)
            action()
            return
        }
        decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                view.removeOnAttachStateChangeListener(this)
                dialog.ownerActivity?.window?.decorView?.post(action)
            }
        })
        dismiss(dialog)
    }

/** 背景暗度和模糊半径同步过渡；窗口被外部关闭后不再更新。 */
    private class BackdropTransition(private val dialog: Dialog, private val maxBlurRadius: Int,
        private val nested: Boolean) {
        private var fraction = if (nested) 1f else 0f
        private var animator: ValueAnimator? = null
        private var lastBlurRadius = if (nested) maxBlurRadius else 0
        private var lastDim = if (nested) .32f else 0f

        fun follow(value: Float) {
            animator?.cancel()
            animator = null
            if (dialog.isShowing) apply(if (nested) 1f else value.coerceIn(0f, 1f))
        }

        fun animateTo(target: Float, duration: Long) {
            animator?.cancel()
            if (nested) { apply(1f); return }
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

        private fun apply(value: Float) {
            fraction = value
            dialog.window?.apply {
                val dim = (0.32f * value * 255f).toInt() / 255f
                if (dim != lastDim) {
                    lastDim = dim
                    setDimAmount(dim)
                }
                if (Build.VERSION.SDK_INT >= 31) {
                    val radius = (maxBlurRadius * value).toInt()
                    if (radius != lastBlurRadius) {
                        attributes = attributes.apply { setBlurBehindRadius(radius) }
                        lastBlurRadius = radius
                    }
                }
            }
        }
    }

/** 淡出面板后关闭，避免突兀消失。 */
    private fun dismissAnimated(dialog: Dialog, panel: View) {
        if (!dialog.isShowing) return
        panel.animate().alpha(0f).scaleX(panel.scaleX * 0.96f).scaleY(panel.scaleY * 0.96f)
            .setDuration(190L)
            .withEndAction { runCatching { dialog.dismiss() } }
            .start()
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
                    // 选项打开后续弹窗时，沿用该选项的实际位置。
                    onPick(index)
                    dialog?.let(::dismiss)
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
