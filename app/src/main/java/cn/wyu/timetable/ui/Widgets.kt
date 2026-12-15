package cn.wyu.timetable.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import cn.wyu.timetable.R
import cn.wyu.timetable.ui.dialog.GlassActionFrame

/** 统一设置常规控件的圆角和颜色。 */
object Widgets {

    fun applyTo(root: ViewGroup) {
        if (root is LinearLayout) {
            root.clipChildren = false
            root.clipToPadding = false
        }
        for (i in 0 until root.childCount) {
            when (val child = root.getChildAt(i)) {
                // CheckBox 继承 Button，需要优先匹配。
                is CheckBox -> styleCheck(child)
                is GlassSwitch -> styleSwitch(child)
                is GlassSeekBar -> styleSlider(child)
                is SeekBar -> styleSlider(child)
                is Button -> styleButton(child)
                is EditText -> styleField(child)
                is ViewGroup -> applyTo(child)
                else -> Unit
            }
        }
    }

    fun styleField(field: EditText) {
        val context = field.context
        field.background = if (field.parent is GlassFieldFrame) null
            else (ContextCompat.getDrawable(context, R.drawable.glass_field) as GradientDrawable).mutate()
        field.backgroundTintList = null
        androidx.core.view.ViewCompat.setBackgroundTintList(field, null)
        (field.background as? GradientDrawable)?.let { styleFieldOutline(it, Glass.dp(context, 1),
            context.getColor(R.color.field_outline), context.getColor(R.color.field_focus_outline)) }
        field.setPadding(
            Glass.dp(context, 14), Glass.dp(context, 11),
            Glass.dp(context, 14), Glass.dp(context, 11)
        )
        field.setTextColor(ContextCompat.getColor(context, R.color.on_surface))
        field.setHintTextColor(ContextCompat.getColor(context, R.color.on_surface_muted))
        styleFieldSelection(field, context.getColor(R.color.accent))
        field.setAppTextSize(15f)
    }

    internal fun rethemeField(field: EditText, text: Int, hint: Int, accent: Int) {
        field.setTextColor(text)
        field.setHintTextColor(hint)
        styleFieldSelection(field, accent)
    }

    private fun styleFieldSelection(field: EditText, accent: Int) {
        field.highlightColor = ColorUtils.setAlphaComponent(accent, 66)
        if (Build.VERSION.SDK_INT >= 29) field.textCursorDrawable?.mutate()?.setTint(accent)
    }

    private fun styleFieldOutline(background: GradientDrawable, width: Int, normal: Int, focused: Int) {
        background.setStroke(width, ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focused, normal)))
    }

    /** 常规按钮共用点击高度、圆角和跟手反馈。 */
    fun styleButton(button: Button) {
        if (button is CompoundButton) return
        if (button.parent is GlassActionFrame) return
        val context = button.context
        button.background = ContextCompat.getDrawable(context, R.drawable.glass_button)
        button.backgroundTintList = null
        androidx.core.view.ViewCompat.setBackgroundTintList(button, null)
        button.setTextColor(ContextCompat.getColor(context, R.color.accent))
        button.setAppTextSize(13f)
        button.isAllCaps = false
        button.stateListAnimator = null
        button.elevation = 0f
        button.minWidth = 0
        button.minimumWidth = 0
        button.minHeight = 0
        button.minimumHeight = 0
        button.setPadding(
            Glass.dp(context, 10), Glass.dp(context, 6),
            Glass.dp(context, 10), Glass.dp(context, 6)
        )
        AnchoredTouch.install(button, cornerDp = 24)
    }

    internal fun glassButtons(root: ViewGroup, dialogSurface: ViewGroup? = null) {
        for (i in 0 until root.childCount) {
            when (val child = root.getChildAt(i)) {
                is GlassActionFrame -> dialogSurface?.let(child::bindDialogSurface)
                is GlassFieldFrame -> dialogSurface?.let(child::bindDialogSurface)
                is EditText -> GlassFieldFrame.wrap(child).also { frame -> dialogSurface?.let(frame::bindDialogSurface) }
                is android.widget.TimePicker, is android.widget.DatePicker -> Unit
                // 开关内部保留原生 Switch 接收输入，不能递归包装成操作按钮。
                is GlassSwitch -> Unit
                is CompoundButton -> Unit
                is Button -> GlassActionFrame.wrap(child)?.let { frame ->
                    dialogSurface?.let(frame::bindDialogSurface)
                }
                is ViewGroup -> glassButtons(child, dialogSurface)
            }
        }
    }

    fun styleCheck(box: CheckBox) {
        val accent = ContextCompat.getColor(box.context, R.color.accent)
        box.buttonTintList = ColorStateList.valueOf(accent)
        box.setTextColor(ContextCompat.getColor(box.context, R.color.on_surface))
        box.setAppTextSize(15f)
    }

    fun styleSlider(slider: SeekBar) {
        val accent = ContextCompat.getColor(slider.context, R.color.accent)
        val track = ContextCompat.getColor(slider.context, R.color.grid_line)
        slider.progressTintList = ColorStateList.valueOf(accent)
        slider.thumbTintList = ColorStateList.valueOf(accent)
        slider.progressBackgroundTintList = ColorStateList.valueOf(track)
    }

    fun styleSlider(slider: GlassSeekBar) {
        slider.setGlassColors(
            ContextCompat.getColor(slider.context, R.color.accent),
            ContextCompat.getColor(slider.context, R.color.control_track)
        )
    }

    fun styleSwitch(toggle: GlassSwitch) {
        toggle.setGlassColors(
            ContextCompat.getColor(toggle.context, R.color.accent),
            ContextCompat.getColor(toggle.context, R.color.control_track),
            ContextCompat.getColor(toggle.context, R.color.on_surface)
        )
    }

    /** 原位更新控件颜色，不改变焦点。 */
    fun retheme(root: ViewGroup, palette: ThemePalette, fraction: Float, startNight: Boolean, endNight: Boolean) {
        fun color(id: Int) = palette.color(id, fraction, startNight, endNight)
        val night = (if (startNight) 1f - fraction else 0f) + (if (endNight) fraction else 0f)
        for (i in 0 until root.childCount) {
            when (val child = root.getChildAt(i)) {
                is CheckBox -> {
                    child.buttonTintList = ColorStateList.valueOf(color(R.color.accent))
                    child.setTextColor(color(R.color.on_surface))
                }
                is GlassSwitch -> child.setGlassColors(
                    color(R.color.accent), color(R.color.control_track), color(R.color.on_surface), night
                )
                is GlassSeekBar -> child.setGlassColors(color(R.color.accent), color(R.color.control_track), night)
                is SeekBar -> {
                    val accent = ColorStateList.valueOf(color(R.color.accent))
                    child.progressTintList = accent
                    child.thumbTintList = accent
                    child.progressBackgroundTintList = ColorStateList.valueOf(color(R.color.grid_line))
                }
                is GlassActionFrame -> child.retheme(fraction, startNight, endNight)
                is GlassFieldFrame -> child.retheme(palette, fraction, startNight, endNight)
                is Button -> {
                    val background = child.background as? GradientDrawable ?: GradientDrawable().also {
                        it.cornerRadius = root.resources.getDimension(R.dimen.glass_button_radius)
                        child.background = it
                    }
                    background.setColor(color(R.color.button_fill))
                    child.setTextColor(color(R.color.accent))
                }
                is EditText -> {
                    val background = child.background as? GradientDrawable ?: GradientDrawable().also {
                        it.cornerRadius = root.resources.getDimension(R.dimen.glass_field_radius)
                        child.background = it
                    }
                    background.setColor(color(R.color.field_fill))
                    styleFieldOutline(background, Glass.dp(root.context, 1),
                        color(R.color.field_outline), color(R.color.field_focus_outline))
                    child.setTextColor(color(R.color.on_surface))
                    child.setHintTextColor(color(R.color.on_surface_muted))
                    styleFieldSelection(child, color(R.color.accent))
                }
                is ViewGroup -> retheme(child, palette, fraction, startNight, endNight)
            }
        }
    }

    /** 设置单个独立控件。 */
    fun applyOne(view: View) {
        when (view) {
            is CheckBox -> styleCheck(view)
            is GlassSwitch -> styleSwitch(view)
            is GlassSeekBar -> styleSlider(view)
            is SeekBar -> styleSlider(view)
            is Button -> styleButton(view)
            is EditText -> styleField(view)
            else -> Unit
        }
    }

    fun accent(context: Context): Int = ContextCompat.getColor(context, R.color.accent)
}
