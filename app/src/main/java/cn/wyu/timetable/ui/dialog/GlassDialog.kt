package cn.wyu.timetable.ui.dialog

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.doOnPreDraw
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.AppScrollView
import cn.wyu.timetable.ui.DockRefreshButton
import cn.wyu.timetable.ui.Glass
import cn.wyu.timetable.ui.GlassFieldFrame
import cn.wyu.timetable.ui.GlassMaterial
import cn.wyu.timetable.ui.Widgets
import cn.wyu.timetable.ui.WrappingRow
import cn.wyu.timetable.ui.setAppTextSize
import com.qmdeve.liquidglass.widget.LiquidGlassView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** 内容自适应的液态玻璃弹窗，长内容限制高度并滚动。 */
object GlassDialog {

    private val openDialogs = mutableListOf<java.lang.ref.WeakReference<Dialog>>()

    private val layers = mutableListOf<ManagedDialog>()
    private val idleWaiters = java.util.WeakHashMap<Activity, MutableList<() -> Unit>>()

    internal interface BackTarget {
        fun startBack(direction: Int)
        fun progressBack(progress: Float)
        fun cancelBack()
        fun commitBack()
    }

    /** 生命周期不依赖可被调用方覆盖的 OnDismissListener。 */
    private class ManagedDialog(activity: Activity) : AlertDialog(
        MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_WyuTimetable_GlassDialog).context,
        R.style.ThemeOverlay_WyuTimetable_GlassDialog
    ),
        BackTarget {
        var parent: ManagedDialog? = null
        var closing = false
        var finished = false
        var requestClose: () -> Unit = { dismiss() }
        var cover: (Boolean) -> Unit = {}
        var motion: DialogOriginMotion? = null
        var backdrop: BackdropTransition? = null
        var scene: DialogPanelLayout? = null
        var acceptsTextInput = false
        var agendaSampling = false
        private val completions = mutableListOf<() -> Unit>()

        private fun canNavigateBack() = !closing && top(ownerActivity) === this

        override fun startBack(direction: Int) {
            if (canNavigateBack() && motion?.beginBack(direction) == true) backdrop?.beginBackPreview()
        }

        override fun progressBack(progress: Float) {
            if (canNavigateBack()) motion?.updateBack(progress)
        }

        override fun cancelBack() {
            if (!canNavigateBack() || motion?.isTrackingBack != true) return
            backdrop?.cancelBackPreview()
            motion?.cancelBack()
        }

        override fun commitBack() {
            if (canNavigateBack()) requestClose()
        }

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val nativePanel = requireNotNull(findViewById<View>(androidx.appcompat.R.id.parentPanel))
            val host = nativePanel.parent as ViewGroup
            host.removeView(nativePanel)
            host.addView(requireNotNull(scene), ViewGroup.LayoutParams(-1, -1))
            window?.apply {
                if (acceptsTextInput) clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    if (acceptsTextInput) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN else 0)
            }
            onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
                override fun handleOnBackStarted(backEvent: BackEventCompat) {
                    val direction = when (backEvent.swipeEdge) {
                        BackEventCompat.EDGE_LEFT -> 1
                        BackEventCompat.EDGE_RIGHT -> -1
                        else -> 0
                    }
                    startBack(direction)
                }

                override fun handleOnBackProgressed(backEvent: BackEventCompat) = progressBack(backEvent.progress)
                override fun handleOnBackCancelled() = cancelBack()
                override fun handleOnBackPressed() = commitBack()
            })
        }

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
            motion?.cancel()
            scene?.retire()
            super.dismiss()
            finish()
        }

        fun finish() {
            if (finished) return
            finished = true
            closing = true
            layers.filter { it.parent === this }.asReversed().toList().forEach { it.dismiss() }
            motion?.cancel()
            scene?.retire()
            backdrop?.release()
            scene = null
            parent = null
            requestClose = {}
            cover = {}
            motion = null
            backdrop = null
            layers.remove(this)
            ownerActivity?.let(::clearInactiveBackdrop)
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

    internal fun backTarget(activity: Activity): BackTarget? = top(activity)

    internal fun clearInactiveBackdrop(activity: Activity) {
        // 包括正在建立及正在退场的窗口，防止切页或子层关闭时清掉仍在使用的背景。
        if (layers.none { it.ownerActivity === activity && !it.finished }) {
            DialogBackdrop.clear(activity.window.decorView)
        }
    }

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

    private fun containsTextEditor(view: View): Boolean =
        view.onCheckIsTextEditor() || view is ViewGroup && (0 until view.childCount).any {
            containsTextEditor(view.getChildAt(it))
        }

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
        maxHeightRatio: Float = MAX_HEIGHT_RATIO,
        dismissOnPositive: Boolean = true,
        positiveColor: Int? = null,
        dismissOnNeutral: Boolean = true,
        onDismissed: (() -> Unit)? = null,
        fixedHeight: Boolean = false,
        origin: DialogOrigin? = DialogOrigin.current,
        footerAction: View? = null
    ): Dialog {
        val context = activity
        origin?.prepare()
        // 防误触只拦截点空白，系统返回始终能退出当前层。
        val allowOutsideDismiss = dismissOnOutside && negative != "取消"
        val dialog = ManagedDialog(activity)
        dialog.setOwnerActivity(activity)
        if (activity.isFinishing || activity.isDestroyed) return dialog
        val previous = top(activity)
        val sourceLayer = layers.lastOrNull { it.window?.decorView?.windowToken === origin?.windowToken() }
            ?: previous
        dialog.parent = generateSequence(sourceLayer) { it.parent }.firstOrNull { !it.closing && !it.finished }
        val agendaSource = origin?.agendaContentSource()
        dialog.agendaSampling = agendaSource != null || dialog.parent?.agendaSampling == true
        val backdrop = BackdropTransition(dialog,
            dialog.parent?.scene ?: activity.window.decorView, previous != null && dialog.parent == null)
        dialog.backdrop = backdrop
        val glass: ViewGroup = if (Glass.canGlass()) {
            LiquidGlassView(context).apply {
                GlassMaterial.applyDialog(this, context, cornerDp = 28)
                // 面板材质保持圆角，按钮的动态轮廓由窗口而非面板裁切。
                setClipChildrenToShape(false)
    // 实时玻璃已提供表面，避免叠加不透明遮罩。
                background = null
            }
        } else {
            FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                setBackgroundResource(R.drawable.glass_scrim)
            }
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
        val actionSource = if (dialog.agendaSampling) column else glass
        column.addView(TextView(context).apply {
            text = title
            setAppTextSize(17f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        })
        val messageView = message?.let {
            TextView(context).apply {
                text = message
                setAppTextSize(14f)
                setPadding(0, if (content != null) Glass.dp(context, 10) else 0, 0, 0)
                setTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
            }
        }
        // 有独立正文时，版本信息等说明保持固定；纯提示文字自身作为可滚动正文。
        if (content != null && messageView != null) column.addView(messageView)
        var scroller: ScrollView? = null
        val contentView = if (content is EditText) GlassFieldFrame(content) else content ?: messageView
        if (contentView != null) {
            val view = AppScrollView(context, reserveScrollbarSpace = true).apply {
                // 所有正文共用原生滚动与边缘回弹，短内容不再关闭手势。
                overScrollMode = View.OVER_SCROLL_ALWAYS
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
                setPadding(Glass.dp(context, 12), Glass.dp(context, 8),
                    Glass.dp(context, 12), Glass.dp(context, 34))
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
        }

        val originMotion = DialogOriginMotion(glass, origin, backdrop::follow)
        dialog.motion = originMotion
        fun closePanel() {
            if (!dialog.isShowing || dialog.finished) return
            val child = layers.lastOrNull { it.parent === dialog && !it.finished }
            if (child != null) {
                child.afterDismiss { closePanel() }
                child.requestClose()
                return
            }
            backdrop.beginExit()
            if (!originMotion.exit { dialog.dismiss() }) dialog.dismiss()
        }

        fun closeDialog() {
            if (dialog.closing || !dialog.isShowing) return
            dialog.closing = true
            closePanel()
        }
        dialog.requestClose = ::closeDialog

        val buttons = WrappingRow(context, gapDp = 8, alignment = Gravity.END, fillWidth = false).apply {
            // 圆形操作需要给偏移和拉伸留空间，完整轮廓留在面板圆角内。
            val end = if (footerAction != null) 4 else 0
            val bottom = if (footerAction != null) 22 else 10
            setPaddingRelative(0, Glass.dp(context, 10), Glass.dp(context, end), Glass.dp(context, bottom))
            clipChildren = false
            clipToPadding = false
        }
        fun action(label: String, primary: Boolean, onClick: (() -> Unit)?, colorOverride: Int? = null, closeOnClick: Boolean = true) {
            val actionColor = colorOverride ?: if (primary) R.color.accent else R.color.on_surface_muted
            val button = TextView(context).apply {
                text = label
                setAppTextSize(15f)
                gravity = Gravity.CENTER
                minHeight = Glass.dp(context, 44)
                setTypeface(typeface, if (primary) Typeface.BOLD else Typeface.NORMAL)
                setPadding(Glass.dp(context, 18), Glass.dp(context, 8), Glass.dp(context, 18), Glass.dp(context, 8))
                setTextColor(ContextCompat.getColor(context, actionColor))
                setOnClickListener {
                    if (dialog.closing || !dialog.isShowing || top(activity) !== dialog) return@setOnClickListener
                    if (primary) performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    if (closeOnClick) closeDialog()
                    DialogOrigin.withOrigin(if (closeOnClick) origin else DialogOrigin(this)) { onClick?.invoke() }
                }
            }
            buttons.addView(button)
            GlassActionFrame.wrap(button, textColor = actionColor, prominent = primary && colorOverride == null)?.let { frame ->
                frame.bindDialogSurface(actionSource)
            }
        }
        neutral?.let { action(it, false, onNeutral, neutralColor, closeOnClick = dismissOnNeutral) }
        negative?.let { action(it, false, onNegative) }
        positive?.let { action(it, true, onPositive, colorOverride = positiveColor, closeOnClick = dismissOnPositive) }
        if (footerAction != null) {
            buttons.addView(FrameLayout(context).apply {
                clipChildren = false
                clipToPadding = false
                addView(footerAction)
            })
            (footerAction as? DockRefreshButton)?.bindDialogSurface(column)
        }
        if (contentView is GlassFieldFrame) contentView.bindDialogSurface(actionSource)
        else if (contentView is ViewGroup) Widgets.glassButtons(contentView, dialogSurface = actionSource)
        column.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply {
            if (contentView == null) topMargin = Glass.dp(context, 16)
        })

        glass.addView(column, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    // 窗口铺满屏幕，保证采样坐标与 Activity 对齐。

        val outer = DialogPanelLayout(context, glass, column, contentView, scroller,
            maxHeightRatio, fixedHeight) {
            !dialog.closing && !originMotion.isTrackingBack && top(activity) === dialog
        }.apply {
            setOnClickListener { if (allowOutsideDismiss) closeDialog() }
        }
        dialog.scene = outer
    // 弹窗内部点击不向下传递。
        glass.isClickable = true

        dialog.setTitle(title)
        dialog.acceptsTextInput = contentView?.let(::containsTextEditor) == true
        dialog.window?.decorView?.setTag(R.id.glass_dialog_dismiss, Runnable { closeDialog() })
        dialog.setCanceledOnTouchOutside(false)
        onDismissed?.let(dialog::afterDismiss)
        var covered = false
        val accessibility = column.importantForAccessibility
        fun sampleActions(group: ViewGroup, enabled: Boolean) {
            for (index in 0 until group.childCount) {
                when (val child = group.getChildAt(index)) {
                    is GlassActionFrame -> child.setSamplingEnabled(enabled)
                    is GlassFieldFrame -> child.setSamplingEnabled(enabled)
                    is DockRefreshButton -> child.setSamplingEnabled(enabled)
                    is ViewGroup -> sampleActions(child, enabled)
                }
            }
        }
        dialog.cover = { value ->
            if (covered != value) {
                covered = value
                if (value && originMotion.isTrackingBack) {
                    backdrop.cancelBackPreview()
                    originMotion.cancelBack()
                }
                backdrop.setCovered(value)
                (glass as? LiquidGlassView)?.setSamplingEnabled(!value)
                sampleActions(column, !value)
                column.importantForAccessibility = if (value) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else accessibility
            }
        }
        outer.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) { dialog.finish() }
        })
        dialog.window?.apply {
            setWindowAnimations(0)
            setBackgroundDrawableResource(android.R.color.transparent)
            WindowCompat.setDecorFitsSystemWindows(this, false)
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
            // 背景由对应下层 View 单独控制，避免最上层窗口的系统模糊覆盖祖先层。
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            setDimAmount(0f)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                attributes = attributes.apply { setBlurBehindRadius(0) }
                setBackgroundBlurRadius(0)
            }
        }
        glass.alpha = 0f
        // 在采样前确定首帧变换，避免先采到居中画面、随后才缩到来源位置。
        outer.doOnPreDraw {
            if (!dialog.closing && dialog.isShowing) {
                if (!originMotion.enter()) {
                    glass.alpha = 1f
                    backdrop.follow(1f)
                }
            }
        }
        // 子层采样实际父窗口，避免收回按钮时折射成原始页面上的透明洞。
        val parentScene = dialog.parent?.scene
        if (parentScene != null) Glass.bind(glass, parentScene)
        else if (agendaSource != null) Glass.bind(glass, agendaSource)
        else Glass.bindToScene(glass)
        try { dialog.show() } catch (error: Throwable) {
            dialog.finish()
            throw error
        }
        dialog.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        layers.add(dialog)
        openDialogs.add(java.lang.ref.WeakReference(dialog))
        updateLayers()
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

/** 背景暗度跟随窗口，手势预览期间保持模糊强度。 */
    private class BackdropTransition(private val dialog: ManagedDialog, target: View,
        inherited: Boolean) {
        private val effect = DialogBackdrop.acquire(target)
        private var entranceFloor = if (inherited) 1f else 0f
        private var fraction = entranceFloor
        private var entering = true
        private var covered = false
        private var blur = entranceFloor
        private var previewBlur: Float? = null
        private var restoringPreview = false
        private var exitBlur: Pair<Float, Float>? = null
        init { effect.follow(entranceFloor) }

        fun follow(value: Float) {
            if (dialog.isShowing) apply(value.coerceIn(0f, 1f))
        }

        fun beginBackPreview() {
            entering = false
            previewBlur = blur
            restoringPreview = false
        }

        fun cancelBackPreview() {
            restoringPreview = true
        }

        fun beginExit() {
            entering = false
            if (previewBlur != null) exitBlur = fraction to blur
            previewBlur = null
            restoringPreview = false
        }

        fun setCovered(covered: Boolean) {
            // 子层可能在父层首次绘制或入场完成前出现。此时父层必须先拥有
            // 完整遮罩，不能在子层退出后暴露尚未建立遮罩的父窗口。
            if (covered) entranceFloor = 1f
            this.covered = covered
            if (dialog.isShowing) apply(fraction)
        }

        fun release() { effect.release() }

        private fun apply(value: Float) {
            fraction = value
            val dim = if (covered) 1f else if (entering) maxOf(entranceFloor, value) else value
            blur = if (covered) 1f else exitBlur?.let { (fromFraction, fromBlur) ->
                if (fromFraction > 0f) fromBlur * (dim / fromFraction).coerceIn(0f, 1f) else 0f
            } ?: maxOf(dim, previewBlur ?: 0f)
            effect.follow(dim, blur)
            if (value >= 1f) {
                entering = false
                // 系统在手势开始时也会发 0 进度；仅撤回完成后恢复常态。
                if (restoringPreview) {
                    previewBlur = null
                    restoringPreview = false
                }
            }
        }
    }

/** 以玻璃行显示单选列表。 */
    fun showList(
        activity: Activity,
        title: String,
        items: List<String>,
        origin: DialogOrigin? = DialogOrigin.current,
        cancelLabel: String? = "取消",
        selectedIndex: Int? = null,
        onPick: (Int) -> Unit
    ): Dialog {
        val context = activity
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var dialog: Dialog? = null
        var picked = false
        val light = GlassMaterial.controlNightFraction(context) < .5f
        items.forEachIndexed { index, label ->
            column.addView(TextView(context).apply {
                text = label
                setAppTextSize(15f)
                setPadding(Glass.dp(context, 14), Glass.dp(context, 12), Glass.dp(context, 14), Glass.dp(context, 12))
                isSelected = index == selectedIndex
                val highlight = light && isSelected
                setTextColor(ContextCompat.getColor(context, if (highlight) R.color.dialog_selection_text else R.color.on_surface))
                background = ContextCompat.getDrawable(context, if (highlight) R.drawable.selected_dialog_row else R.drawable.glass_row)
                setOnDialogClickListener {
                    if (picked) return@setOnDialogClickListener
                    picked = true
                    setTextColor(ContextCompat.getColor(context, R.color.accent))
                    // 下一步不再依赖即将消失的列表行；等本层回到入口再从同一入口衔接。
                    val next = { DialogOrigin.withOrigin(origin) { onPick(index) } }
                    dialog?.let { dismissThen(it, next) } ?: next()
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = Glass.dp(context, 2)
            })
        }
        dialog = show(activity, title, content = column, negative = cancelLabel, origin = origin)
        return dialog
    }
}
